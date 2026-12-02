package com.example.desporto24.service;

import com.example.desporto24.enumeration.CommunityRole;
import com.example.desporto24.model.Profile;
import com.example.desporto24.model.community.Community;
import com.example.desporto24.model.community.CommunityPlayer;
import com.example.desporto24.model.community.CommunityPlayerRename;
import com.example.desporto24.model.community.CommunityHistoricalPlayerLink;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.community.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.text.Normalizer;
import java.time.Instant;
import java.util.*;

/**
 * Names in a community table (the Excel names). Owner/Admin can always correct any name. A player can change
 * only the name linked to their own account, and only while the admins allow it. Points and history stay
 * attached to the same table player: only the name shown changes. Every change is recorded.
 */
@Service
@RequiredArgsConstructor
public class CommunityPlayerNameService {
    public static final int MAX_LENGTH = 40;

    public record Settings(boolean playersCanRename, boolean canManage, List<MyName> mine) {}
    public record MyName(Long playerId, String name, boolean canRename, Long linkId) {}
    public record Change(Long id, Long playerId, String oldName, String newName, String changedBy,
                         boolean byAdmin, Instant changedAt) {}

    private final ProfileRepository profiles;
    private final CommunityMemberRepository members;
    private final CommunityRepository communities;
    private final CommunityPlayerRepository players;
    private final CommunityHistoricalPlayerLinkRepository links;
    private final CommunityPlayerRenameRepository renames;
    private final CommunityRoundEntryRepository entries;

    @Transactional(readOnly = true)
    public Settings settings(Long communityId, String username) {
        Profile actor = actor(username);
        CommunityRole role = role(communityId, actor);
        Community community = community(communityId);
        boolean manage = isAdmin(role);
        boolean allowed = community.isPlayersCanRename();
        Map<Long, Long> linkIds = new HashMap<>();
        links.findByCommunityIdAndProfileIdAndStatus(communityId, actor.getId(), "ACCEPTED")
                .forEach(l -> linkIds.put(l.getPlayer().getId(), l.getId()));
        List<MyName> mine = ownedPlayers(communityId, actor).stream()
                .map(p -> new MyName(p.getId(), p.getDisplayName(), manage || allowed, linkIds.get(p.getId()))).toList();
        return new Settings(allowed, manage, mine);
    }

    @Transactional
    public Settings update(Long communityId, String username, boolean enabled) {
        Profile actor = actor(username);
        if (!isAdmin(role(communityId, actor)))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Só Owner/Admin pode mudar esta opção");
        Community community = community(communityId);
        community.setPlayersCanRename(enabled);
        communities.save(community);
        return settings(communityId, username);
    }

    @Transactional
    public MyName rename(Long communityId, Long playerId, String username, String requested) {
        Profile actor = actor(username);
        boolean admin = isAdmin(role(communityId, actor));
        CommunityPlayer player = players.findByIdForUpdate(playerId)
                .filter(p -> p.getCommunity().getId().equals(communityId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Jogador não encontrado"));
        if (!admin) {
            boolean own = ownedPlayers(communityId, actor).stream().anyMatch(p -> p.getId().equals(playerId));
            if (!own)
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Só podes mudar o teu próprio nome");
            if (!community(communityId).isPlayersCanRename())
                throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "Os administradores desta comunidade não permitem mudar nomes");
        }
        String name = clean(requested);
        String oldName = player.getDisplayName();
        if (name.equals(oldName)) return new MyName(player.getId(), oldName, true, null);
        String key = accentless(name);
        boolean taken = players.findByCommunityIdOrderByDisplayNameAsc(communityId).stream()
                .anyMatch(p -> !p.getId().equals(playerId) && accentless(p.getDisplayName()).equals(key));
        if (taken)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Já existe um jogador com esse nome nesta tabela");
        // Keep the row's own normalization convention so existing lookups keep finding it.
        boolean plain = player.getNormalizedName().equals(oldName.trim().toLowerCase(Locale.ROOT));
        String normalized = plain ? name.toLowerCase(Locale.ROOT) : key;
        players.findByCommunityIdAndNormalizedName(communityId, normalized)
                .filter(p -> !p.getId().equals(playerId))
                .ifPresent(p -> { throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Já existe um jogador com esse nome nesta tabela"); });
        player.setDisplayName(name);
        player.setNormalizedName(normalized);
        players.save(player);
        CommunityPlayerRename change = new CommunityPlayerRename();
        change.setCommunityId(communityId);
        change.setCommunityPlayerId(playerId);
        change.setOldName(oldName);
        change.setNewName(name);
        change.setChangedBy(actor.getUsername());
        change.setByAdmin(admin);
        change.setChangedAt(Instant.now());
        renames.save(change);
        return new MyName(player.getId(), name, true, null);
    }

    /**
     * "O meu nome nesta comunidade": a member without a table name (no Excel, no history yet) chooses how
     * they appear in this community's games, teams and table. It becomes their own table player, linked to
     * their account exactly like a claimed Excel name. A member who already has one renames it instead.
     */
    @Transactional
    public MyName setMine(Long communityId, String username, String requested) {
        Profile actor = actor(username);
        role(communityId, actor); // members only
        String name = clean(requested);
        List<CommunityPlayer> owned = ownedPlayers(communityId, actor);
        if (!owned.isEmpty()) return rename(communityId, owned.get(0).getId(), username, name);
        Community community = community(communityId);
        String key = accentless(name);
        boolean taken = players.findByCommunityIdOrderByDisplayNameAsc(communityId).stream()
                .anyMatch(p -> accentless(p.getDisplayName()).equals(key)
                        && (p.getProfile() == null || !p.getProfile().getId().equals(actor.getId())));
        if (taken)
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Já existe um jogador com esse nome nesta comunidade. Se és tu, associa esse nome ao teu perfil.");
        // An account may already have an empty table row (created for it, no games yet): reuse it.
        CommunityPlayer player = players.findByCommunityIdAndProfileId(communityId, actor.getId()).orElse(null);
        Instant now = Instant.now();
        if (player == null) {
            player = new CommunityPlayer();
            player.setCommunity(community);
            player.setProfile(actor);
            player.setCreatedAt(now);
        }
        player.setDisplayName(name);
        player.setNormalizedName(name.toLowerCase(Locale.ROOT));
        player = players.save(player);
        CommunityHistoricalPlayerLink link = links.findByCommunityIdAndPlayerId(communityId, player.getId())
                .orElseGet(CommunityHistoricalPlayerLink::new);
        link.setCommunity(community);
        link.setPlayer(player);
        link.setProfile(actor);
        link.setStatus("ACCEPTED");
        link.setProposedByUsername(actor.getUsername());
        if (link.getCreatedAt() == null) link.setCreatedAt(now);
        link.setConfirmedAt(now);
        link = links.save(link);
        return new MyName(player.getId(), name, true, link.getId());
    }

    @Transactional(readOnly = true)
    public List<MyName> all(Long communityId, String username) {
        if (!isAdmin(role(communityId, actor(username))))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Só Owner/Admin pode corrigir nomes");
        return players.findByCommunityIdOrderByDisplayNameAsc(communityId).stream()
                .map(p -> new MyName(p.getId(), p.getDisplayName(), true, null)).toList();
    }

    @Transactional(readOnly = true)
    public List<Change> changes(Long communityId, String username) {
        if (!isAdmin(role(communityId, actor(username))))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Só Owner/Admin pode ver as alterações");
        return renames.findTop50ByCommunityIdOrderByChangedAtDesc(communityId).stream()
                .map(c -> new Change(c.getId(), c.getCommunityPlayerId(), c.getOldName(), c.getNewName(),
                        c.getChangedBy(), c.isByAdmin(), c.getChangedAt())).toList();
    }

    /** Table players that are this account's: created for it, or a historical name it claimed. */
    private List<CommunityPlayer> ownedPlayers(Long communityId, Profile actor) {
        Map<Long, CommunityPlayer> owned = new LinkedHashMap<>();
        // An account's own table row only counts once it has games in the table (no empty leftovers).
        players.findByCommunityIdAndProfileId(communityId, actor.getId())
                .filter(p -> entries == null || entries.existsByCommunityPlayerId(p.getId()))
                .ifPresent(p -> owned.put(p.getId(), p));
        links.findByCommunityIdAndProfileIdAndStatus(communityId, actor.getId(), "ACCEPTED")
                .forEach(l -> owned.putIfAbsent(l.getPlayer().getId(), l.getPlayer()));
        return new ArrayList<>(owned.values());
    }

    static String clean(String value) {
        String name = value == null ? "" : value.strip().replaceAll("\\s+", " ");
        if (name.isEmpty()) throw new IllegalArgumentException("Escreve um nome");
        if (name.length() > MAX_LENGTH)
            throw new IllegalArgumentException("O nome pode ter até " + MAX_LENGTH + " caracteres");
        if (name.codePoints().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Nome inválido");
        return name;
    }

    static String accentless(String value) {
        return Normalizer.normalize(value.trim(), Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    private Profile actor(String username) {
        return profiles.findUserByUsernameIgnoreCase(username)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Conta não encontrada"));
    }

    private CommunityRole role(Long communityId, Profile actor) {
        return members.findByCommunityIdAndProfileId(communityId, actor.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Não pertences a esta comunidade"))
                .getRole();
    }

    private Community community(Long communityId) {
        return communities.findById(communityId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Comunidade não encontrada"));
    }

    private static boolean isAdmin(CommunityRole role) {
        return role == CommunityRole.OWNER || role == CommunityRole.ADMIN;
    }
}
