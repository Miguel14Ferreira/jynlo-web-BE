package com.example.desporto24.service;

import com.example.desporto24.enumeration.CommunityRole;
import com.example.desporto24.model.Profile;
import com.example.desporto24.model.community.CommunityPlayerBlock;
import com.example.desporto24.model.session.SessionGuestRequest;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.community.CommunityMemberRepository;
import com.example.desporto24.repository.community.CommunityPlayerBlockRepository;
import com.example.desporto24.repository.session.SessionGuestRequestRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.text.Normalizer;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

/** Admins stop a player who missed a game from joining this community's games (for a while or until lifted). */
@Service
@RequiredArgsConstructor
public class CommunityPlayerBlockService {
    private final CommunityPlayerBlockRepository blocks;
    private final CommunityMemberRepository members;
    private final ProfileRepository profiles;
    private final SessionGuestRequestRepository guests;

    /** player: "username" of an account, or "guest:<id>" of someone who confirmed through the WhatsApp link. */
    public record BlockRequest(String player, Integer days) {}
    public record BlockView(Long id, String name, String username, Instant until) {}

    @Transactional
    public BlockView block(Long communityId, String actorUsername, BlockRequest request) {
        requireAdmin(communityId, actorUsername);
        if (request == null || request.player() == null || request.player().isBlank())
            throw new IllegalArgumentException("Indica o jogador");
        Integer days = request.days();
        if (days != null && (days < 1 || days > 366)) throw new IllegalArgumentException("Escolhe entre 1 e 366 dias");
        CommunityPlayerBlock block = new CommunityPlayerBlock();
        block.setCommunityId(communityId);
        String key = request.player().trim();
        if (key.startsWith("guest:")) {
            long guestId;
            try { guestId = Long.parseLong(key.substring(6)); }
            catch (NumberFormatException e) { throw new IllegalArgumentException("Jogador inválido"); }
            SessionGuestRequest guest = guests.findById(guestId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Jogador não encontrado"));
            var community = guest.getSession() == null ? null : TeamBalancingSportPolicy.rankingCommunity(guest.getSession());
            if (community == null || !communityId.equals(community.getId()))
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Jogador não encontrado nesta comunidade");
            block.setDisplayName(guest.getDisplayName());
            block.setNormalizedName(normalized(guest.getDisplayName()));
            if (guest.getCommunityPlayer() != null) block.setCommunityPlayerId(guest.getCommunityPlayer().getId());
        } else {
            Profile target = profiles.findUserByUsernameIgnoreCase(key)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Jogador não encontrado"));
            if (target.getUsername().equalsIgnoreCase(actorUsername))
                throw new IllegalArgumentException("Não te podes bloquear a ti próprio");
            block.setProfileId(target.getId());
            block.setDisplayName("@" + target.getUsername());
        }
        Instant now = Instant.now();
        block.setBlockedUntil(days == null ? null : now.plus(Duration.ofDays(days)));
        block.setCreatedBy(actorUsername);
        block.setCreatedAt(now);
        return view(blocks.save(block));
    }

    @Transactional(readOnly = true)
    public List<BlockView> list(Long communityId, String actorUsername) {
        requireAdmin(communityId, actorUsername);
        Instant now = Instant.now();
        return blocks.findByCommunityIdOrderByCreatedAtDesc(communityId).stream()
                .filter(b -> b.activeAt(now)).map(this::view).toList();
    }

    @Transactional
    public void lift(Long communityId, Long blockId, String actorUsername) {
        requireAdmin(communityId, actorUsername);
        CommunityPlayerBlock block = blocks.findById(blockId)
                .filter(b -> communityId.equals(b.getCommunityId()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Bloqueio não encontrado"));
        blocks.delete(block);
    }

    /** Enforcement for accounts joining a game of this community. */
    @Transactional(readOnly = true)
    public void requireAccountAllowed(Long communityId, Long profileId) {
        if (communityId == null || profileId == null) return;
        Instant now = Instant.now();
        if (blocks.findByCommunityIdAndProfileId(communityId, profileId).stream().anyMatch(b -> b.activeAt(now)))
            throw new AccessDeniedException("A administração desta comunidade não aceita, por agora, a tua inscrição nos jogos");
    }

    /** Enforcement for the WhatsApp link: the picked table name or a typed name that matches a blocked one. */
    @Transactional(readOnly = true)
    public void requireGuestAllowed(Long communityId, Long communityPlayerId, String typedName) {
        if (communityId == null) return;
        Instant now = Instant.now();
        boolean blocked = (communityPlayerId != null && blocks.findByCommunityIdAndCommunityPlayerId(communityId, communityPlayerId)
                .stream().anyMatch(b -> b.activeAt(now)))
                || (typedName != null && !typedName.isBlank() && blocks.findByCommunityIdAndNormalizedName(communityId, normalized(typedName))
                .stream().anyMatch(b -> b.activeAt(now)));
        if (blocked)
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "A administração desta comunidade não aceita, por agora, esta inscrição");
    }

    private BlockView view(CommunityPlayerBlock b) {
        String username = b.getProfileId() == null ? null
                : profiles.findById(b.getProfileId()).map(Profile::getUsername).orElse(null);
        return new BlockView(b.getId(), b.getDisplayName(), username, b.getBlockedUntil());
    }

    private void requireAdmin(Long communityId, String username) {
        Profile actor = profiles.findUserByUsernameIgnoreCase(username)
                .orElseThrow(() -> new AccessDeniedException("Utilizador desconhecido"));
        var membership = members.findByCommunityIdAndProfileId(communityId, actor.getId())
                .orElseThrow(() -> new AccessDeniedException("Não pertences a esta comunidade"));
        if (membership.getRole() != CommunityRole.OWNER && membership.getRole() != CommunityRole.ADMIN)
            throw new AccessDeniedException("Só a administração pode bloquear inscrições");
    }

    static String normalized(String value) {
        return Normalizer.normalize(value.strip(), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }
}
