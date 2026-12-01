package com.example.desporto24.service;

import com.example.desporto24.enumeration.CommunityRole;
import com.example.desporto24.enumeration.TournamentEntryType;
import com.example.desporto24.enumeration.TournamentStatus;
import com.example.desporto24.model.Profile;
import com.example.desporto24.model.community.CommunityTournament;
import com.example.desporto24.model.community.CommunityTournamentTeam;
import com.example.desporto24.model.community.CommunityTournamentTeamPlayer;
import com.example.desporto24.model.community.CommunityTournamentTeamInvite;
import com.example.desporto24.model.dto.community.CommunityTournamentTeamResponse;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.community.CommunityMemberRepository;
import com.example.desporto24.repository.community.CommunityTournamentRepository;
import com.example.desporto24.repository.community.CommunityTournamentTeamRepository;
import com.example.desporto24.repository.community.CommunityTournamentTeamPlayerRepository;
import com.example.desporto24.repository.community.CommunityTournamentTeamInviteRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/** Draft team roster administration; it never creates individual tournament enrollments. */
@Service
@RequiredArgsConstructor
@Transactional
public class CommunityTournamentTeamService {
    private static final int MAX_TEAMS = 32;
    private static final int MAX_PLAYERS_PER_TEAM = 30;

    private final ProfileRepository profileRepository;
    private final CommunityMemberRepository memberRepository;
    private final CommunityTournamentRepository tournamentRepository;
    private final CommunityTournamentTeamRepository teamRepository;
    private final CommunityTournamentTeamPlayerRepository playerRepository;
    private final CommunityTournamentTeamInviteRepository inviteRepository;
    private final CommunityTournamentSuspensionService suspensionService;
    private final SportsTeamService globalTeams;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private TeamInvitationNotificationService teamNotifications;

    public CommunityTournamentTeamResponse createTeam(
            Long communityId, Long tournamentId, String username, String name) {
        Profile actor = actor(username);
        requireManager(communityId, actor);
        CommunityTournament tournament = lockedTeamTournament(communityId, tournamentId);
        requireDraft(tournament);

        if (name == null || name.trim().isEmpty() || name.trim().length() > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Nome de equipa inválido");
        }
        String cleaned = name.trim().replaceAll("\\s+", " ");
        String normalized = cleaned.toLowerCase(Locale.ROOT);
        if (teamRepository.countByTournamentId(tournamentId) >= MAX_TEAMS) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "Esta versão suporta até 32 equipas");
        }
        if (teamRepository.existsByTournamentIdAndNormalizedName(tournamentId, normalized)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Esta equipa já existe no torneio");
        }
        var team = teamRepository.save(CommunityTournamentTeam.builder()
                .tournament(tournament).name(cleaned).normalizedName(normalized)
                .createdAt(Instant.now()).build());
        return toResponse(team, tournament.getPlayersPerTeam(), List.of());
    }

    public record TeamPromotionStatus(Long globalTeamId, boolean canPromote, boolean archived) {}

    @Transactional(readOnly = true)
    public TeamPromotionStatus promotionStatus(
            Long communityId, Long tournamentId, Long teamId, String username) {
        Profile actor = actor(username);
        requireMember(communityId, actor);
        CommunityTournament tournament = tournamentRepository.findById(tournamentId).orElseThrow(this::notFound);
        verifyScopeAndType(communityId, tournament);
        CommunityTournamentTeam selected = team(tournamentId, teamId);
        Long globalId = selected.getGlobalTeam() == null ? null : selected.getGlobalTeam().getId();
        boolean captain = selected.getAdminProfile() != null
                && Objects.equals(selected.getAdminProfile().getId(), actor.getId());
        boolean archived = tournament.getStatus() == TournamentStatus.COMPLETED;
        return new TeamPromotionStatus(globalId, captain && globalId == null && !archived, archived);
    }

    /**
     * Optional promotion by the accepted team captain. The competition roster,
     * results and invitation history remain in the tournament; no player is
     * silently enrolled into the new permanent team.
     */
    public SportsTeamService.TeamView promoteToPermanentTeam(
            Long communityId, Long tournamentId, Long teamId, String username) {
        Profile actor = actor(username);
        requireMember(communityId, actor);
        CommunityTournament tournament = lockedTeamTournament(communityId, tournamentId);
        CommunityTournamentTeam selected = team(tournamentId, teamId);
        if (selected.getAdminProfile() == null
                || !Objects.equals(selected.getAdminProfile().getId(), actor.getId())) {
            throw new AccessDeniedException("Apenas o capitão confirmado pode tornar a equipa permanente");
        }
        if (selected.getGlobalTeam() != null) {
            if (!Objects.equals(selected.getGlobalTeam().getOwner().getId(), actor.getId()))
                throw new AccessDeniedException("Esta equipa permanente pertence a outro responsável");
            return globalTeams.get(selected.getGlobalTeam().getId());
        }
        if (tournament.getStatus() == TournamentStatus.COMPLETED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "O torneio terminou; a equipa temporária ficou arquivada");
        }
        SportsTeamService.TeamView permanent = globalTeams.create(
                new SportsTeamService.CreateTeam(selected.getName(), tournament.getSport(), null,
                        "Equipa criada a partir do torneio " + tournament.getName()), username);
        selected.setGlobalTeam(globalTeams.entity(permanent.id()));
        teamRepository.saveAndFlush(selected);
        return permanent;
    }

    /** Invite a specific community member without altering the confirmed roster. */
    public CommunityTournamentTeamResponse invitePlayer(Long communityId, Long tournamentId,
            Long teamId, String username, Long profileId) {
        Profile inviter = actor(username);
        CommunityTournament tournament = lockedTeamTournament(communityId, tournamentId);
        requireDraft(tournament);
        CommunityTournamentTeam selected = team(tournamentId, teamId);
        requireTeamManager(communityId, inviter, selected);
        if (profileId == null || profileId <= 0
                || !memberRepository.existsByCommunityIdAndProfileId(communityId, profileId))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "O convidado tem de pertencer à comunidade");
        suspensionService.requireEligible(communityId, profileId);
        if (playerRepository.existsByTournamentIdAndProfileId(tournamentId, profileId))
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "O jogador já pertence a uma equipa desta competição");
        Profile recipient = profileRepository.findById(profileId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Jogador não encontrado"));
        if (inviteRepository.findByTeamIdAndProfileId(teamId, profileId).isEmpty()) {
            inviteRepository.saveAndFlush(CommunityTournamentTeamInvite.builder()
                    .tournament(tournament).team(selected).profile(recipient)
                    .invitedAt(Instant.now()).build());
            if (teamNotifications != null)
                teamNotifications.memberInvitation(recipient, inviter, communityId, selected.getName(),
                        TeamInvitationNotificationService.CompetitionTarget.tournament(tournamentId, teamId));
        }
        return toResponse(selected, tournament.getPlayersPerTeam(),
                playerRepository.findByTournamentIdOrderByTeamIdAscIdAsc(tournamentId).stream()
                        .filter(p -> p.getTeam().getId().equals(teamId)).toList());
    }

    @Transactional(readOnly = true)
    public boolean hasInvitation(Long communityId, Long tournamentId, Long teamId, String username) {
        Profile current = actor(username);
        requireMember(communityId, current);
        CommunityTournament tournament = tournamentRepository.findById(tournamentId)
                .orElseThrow(this::notFound);
        verifyScopeAndType(communityId, tournament);
        team(tournamentId, teamId);
        return inviteRepository.findByTeamIdAndProfileId(teamId, current.getId()).isPresent();
    }

    public record PendingTeamInvitation(Long profileId, String username,
                                        String displayName, Instant invitedAt) {}

    @Transactional(readOnly = true)
    public List<PendingTeamInvitation> pendingInvitations(Long communityId, Long tournamentId,
                                                           Long teamId, String username) {
        Profile current = actor(username);
        var tournament = tournamentRepository.findById(tournamentId).orElseThrow(this::notFound);
        verifyScopeAndType(communityId, tournament);
        var selected = team(tournamentId, teamId);
        requireTeamManager(communityId, current, selected);
        return inviteRepository.findByTeamIdOrderByInvitedAtAscIdAsc(teamId).stream().map(invite -> {
            var profile = invite.getProfile();
            return new PendingTeamInvitation(profile.getId(), profile.getUsername(),
                    profile.getFullName() == null || profile.getFullName().isBlank()
                            ? profile.getUsername() : profile.getFullName(), invite.getInvitedAt());
        }).toList();
    }

    public void revokeInvitation(Long communityId, Long tournamentId, Long teamId,
                                 Long profileId, String username) {
        Profile current = actor(username);
        var tournament = lockedTeamTournament(communityId, tournamentId);
        requireDraft(tournament);
        var selected = team(tournamentId, teamId);
        requireTeamManager(communityId, current, selected);
        if (profileId == null || profileId <= 0)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Jogador inválido");
        var invite = inviteRepository.findByTeamIdAndProfileId(teamId, profileId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "O convite já não está pendente"));
        inviteRepository.delete(invite);
    }

    public void declineInvitation(Long communityId, Long tournamentId, Long teamId, String username) {
        Profile current = actor(username);
        requireMember(communityId, current);
        lockedTeamTournament(communityId, tournamentId);
        team(tournamentId, teamId);
        var invite = inviteRepository.findByTeamIdAndProfileId(teamId, current.getId())
                .orElseThrow(() -> new AccessDeniedException("Não tens convite pendente"));
        inviteRepository.delete(invite);
    }

    public CommunityTournamentTeamResponse assignPlayer(Long communityId, Long tournamentId,
            Long teamId, String username, Long profileId) {
        Profile actor = actor(username);
        CommunityTournament tournament = lockedTeamTournament(communityId, tournamentId);
        requireDraft(tournament);
        CommunityTournamentTeam team = team(tournamentId, teamId);
        requireTeamManager(communityId, actor, team);
        if (profileId == null || profileId <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Jogador inválido");
        }
        if (!memberRepository.existsByCommunityIdAndProfileId(communityId, profileId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Só podes incluir membros atuais desta comunidade");
        }
        suspensionService.requireEligible(communityId, profileId);
        if (playerRepository.existsByTournamentIdAndProfileId(tournamentId, profileId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "O jogador já pertence a uma equipa desta competição");
        }
        if (playerRepository.countByTeamId(teamId) >= capacity(tournament)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "A equipa já atingiu o número definido de jogadores");
        }
        var player = profileRepository.findById(profileId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Jogador não encontrado"));
        playerRepository.save(CommunityTournamentTeamPlayer.builder()
                .tournament(tournament).team(team).profile(player).assignedAt(Instant.now()).build());
        return toResponse(team, tournament.getPlayersPerTeam(),
                playerRepository.findByTournamentIdOrderByTeamIdAscIdAsc(tournamentId).stream()
                        .filter(p -> p.getTeam().getId().equals(teamId)).toList());
    }

    /**
     * An invite link offers a place to the authenticated community member who opens it.
     * No roster assignment is performed merely by opening the link.
     * All capacity/uniqueness checks run under the tournament row lock.
     */
    public CommunityTournamentTeamResponse joinInvitedTeam(
            Long communityId, Long tournamentId, Long teamId, String username) {
        Profile player = actor(username);
        requireMember(communityId, player);
        CommunityTournament tournament = lockedTeamTournament(communityId, tournamentId);
        requireDraft(tournament);
        CommunityTournamentTeam target = team(tournamentId, teamId);
        suspensionService.requireEligible(communityId, player.getId());
        // The member explicitly accepts here. They may arrive through a shared team
        // invitation link; a personal invitation is cleared after successful acceptance.
        var pendingInvitation = inviteRepository.findByTeamIdAndProfileId(teamId, player.getId());

        var existing = playerRepository.findByTournamentIdAndProfileId(tournamentId, player.getId());
        if (existing.isPresent()) {
            if (!existing.get().getTeam().getId().equals(teamId)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Já pertences a outra equipa nesta competição");
            }
            // Explicit acceptance by a previously pre-registered member also
            // qualifies as the first accepted membership if no admin exists.
            if (target.getAdminProfile() == null) {
                target.setAdminProfile(player);
                target.setPendingAdminProfile(null);
                teamRepository.saveAndFlush(target);
                if (teamNotifications != null)
                    teamNotifications.assigned(player, communityId, target.getName(),
                            TeamInvitationNotificationService.CompetitionTarget.tournament(tournamentId, teamId));
            }
            pendingInvitation.ifPresent(inviteRepository::delete);
            return toResponse(target, tournament.getPlayersPerTeam(),
                    playerRepository.findByTournamentIdOrderByTeamIdAscIdAsc(tournamentId)
                        .stream().filter(entry -> entry.getTeam().getId().equals(teamId)).toList());
        }

        if (playerRepository.countByTeamId(teamId) >= capacity(tournament)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A equipa já está completa");
        }
        playerRepository.save(CommunityTournamentTeamPlayer.builder()
                .tournament(tournament).team(target).profile(player)
                .assignedAt(Instant.now()).build());
        // The tournament row lock serializes simultaneous acceptances:
        // only the first confirmed member receives administrator privileges.
        if (target.getAdminProfile() == null) {
            target.setAdminProfile(player);
            target.setPendingAdminProfile(null);
            teamRepository.saveAndFlush(target);
            if (teamNotifications != null)
                teamNotifications.assigned(player, communityId, target.getName(),
                            TeamInvitationNotificationService.CompetitionTarget.tournament(tournamentId, teamId));
        }
        pendingInvitation.ifPresent(inviteRepository::delete);
        return toResponse(target, tournament.getPlayersPerTeam(),
                playerRepository.findByTournamentIdOrderByTeamIdAscIdAsc(tournamentId)
                        .stream().filter(entry -> entry.getTeam().getId().equals(teamId)).toList());
    }

    public void removePlayer(Long communityId, Long tournamentId, Long teamId,
            String username, Long profileId) {
        Profile actor = actor(username);
        requireDraft(lockedTeamTournament(communityId, tournamentId));
        CommunityTournamentTeam managed = team(tournamentId, teamId);
        requireTeamManager(communityId, actor, managed);
        if (managed.getAdminProfile() != null
                && Objects.equals(managed.getAdminProfile().getId(), profileId))
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Transfere primeiro a administração para outro membro");
        playerRepository.findByTeamIdAndProfileId(teamId, profileId)
                .ifPresent(playerRepository::delete);
        if (managed.getPendingAdminProfile() != null
                && Objects.equals(managed.getPendingAdminProfile().getId(), profileId)) {
            managed.setPendingAdminProfile(null);
            teamRepository.saveAndFlush(managed);
        }
    }

    /** A player leaves a team they joined (only while the tournament is being prepared). */
    public void leaveTeam(Long communityId, Long tournamentId, Long teamId, String username) {
        Profile actor = actor(username);
        // Being on the roster is what matters: players can join through an invitation link without being members.
        requireDraft(lockedTeamTournament(communityId, tournamentId));
        CommunityTournamentTeam managed = team(tournamentId, teamId);
        var entry = playerRepository.findByTeamIdAndProfileId(teamId, actor.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Não fazes parte desta equipa"));
        boolean admin = managed.getAdminProfile() != null
                && Objects.equals(managed.getAdminProfile().getId(), actor.getId());
        if (admin && playerRepository.countByTeamId(teamId) > 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "És o administrador da equipa: passa primeiro a administração a outro jogador");
        playerRepository.delete(entry);
        if (managed.getPendingAdminProfile() != null
                && Objects.equals(managed.getPendingAdminProfile().getId(), actor.getId())) {
            managed.setPendingAdminProfile(null);
            teamRepository.saveAndFlush(managed);
        }
    }

    public void deleteTeam(Long communityId, Long tournamentId, Long teamId, String username) {
        Profile actor = actor(username);
        requireManager(communityId, actor);
        requireDraft(lockedTeamTournament(communityId, tournamentId));
        CommunityTournamentTeam team = team(tournamentId, teamId);
        if (playerRepository.countByTeamId(teamId) != 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Retira primeiro os jogadores da equipa");
        }
        // Invitations are not roster members; remove them before deleting
        // an empty team so no invitation references a deleted team.
        inviteRepository.deleteByTeamId(teamId);
        teamRepository.delete(team);
    }

    public record TeamAdministration(Long teamId, Long adminProfileId, Long pendingProfileId,
                                      boolean canManage, boolean canAccept) {}

    @Transactional(readOnly = true)
    public TeamAdministration administration(Long communityId, Long tournamentId, Long teamId,
                                              String username) {
        Profile current = actor(username);
        requireMember(communityId, current);
        var tournament = tournamentRepository.findById(tournamentId).orElseThrow(this::notFound);
        verifyScopeAndType(communityId, tournament);
        return administrationStatus(team(tournamentId, teamId), current);
    }

    private TeamAdministration administrationStatus(CommunityTournamentTeam team, Profile actor) {
        Long admin = team.getAdminProfile() == null ? null : team.getAdminProfile().getId();
        Long pending = team.getPendingAdminProfile() == null ? null : team.getPendingAdminProfile().getId();
        boolean canManage = Objects.equals(admin, actor.getId());
        boolean canAccept = pending != null && Objects.equals(pending, actor.getId());
        return new TeamAdministration(team.getId(), admin, canManage || canAccept ? pending : null,
                canManage, canAccept);
    }

    /** The current administrator proposes a replacement already on the roster. */
    public TeamAdministration transferAdministration(Long communityId, Long tournamentId,
                                                       Long teamId, Long successorId, String username) {
        Profile current = actor(username);
        requireMember(communityId, current);
        lockedTeamTournament(communityId, tournamentId);
        CommunityTournamentTeam selected = team(tournamentId, teamId);
        if (selected.getAdminProfile() == null
                || !Objects.equals(selected.getAdminProfile().getId(), current.getId()))
            throw new AccessDeniedException("Apenas o administrador atual pode transferir a equipa");
        if (successorId == null || Objects.equals(successorId, current.getId())
                || playerRepository.findByTeamIdAndProfileId(teamId, successorId).isEmpty())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Escolhe outro membro confirmado desta equipa");
        Profile successor = profileRepository.findById(successorId).orElseThrow(this::notFound);
        selected.setPendingAdminProfile(successor);
        teamRepository.saveAndFlush(selected);
        if (teamNotifications != null)
            teamNotifications.adminTransfer(successor, current, communityId, selected.getName(),
                    TeamInvitationNotificationService.CompetitionTarget.tournament(tournamentId, teamId));
        return administrationStatus(selected, current);
    }

    /** A transfer never leaves the team without an active administrator. */
    public TeamAdministration respondAdministration(Long communityId, Long tournamentId,
                                                     Long teamId, boolean accept, String username) {
        Profile current = actor(username);
        requireMember(communityId, current);
        lockedTeamTournament(communityId, tournamentId);
        CommunityTournamentTeam selected = team(tournamentId, teamId);
        if (selected.getPendingAdminProfile() == null
                || !Objects.equals(selected.getPendingAdminProfile().getId(), current.getId()))
            throw new AccessDeniedException("Não tens uma transferência pendente");
        if (accept) {
            if (playerRepository.findByTeamIdAndProfileId(teamId, current.getId()).isEmpty())
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Já não pertences à equipa");
            selected.setAdminProfile(current);
            if (teamNotifications != null)
                teamNotifications.assigned(current, communityId, selected.getName(),
                        TeamInvitationNotificationService.CompetitionTarget.tournament(tournamentId, teamId));
        }
        selected.setPendingAdminProfile(null);
        teamRepository.saveAndFlush(selected);
        return administrationStatus(selected, current);
    }

    public TeamAdministration cancelAdministrationTransfer(Long communityId, Long tournamentId,
                                                             Long teamId, String username) {
        Profile current = actor(username);
        requireMember(communityId, current);
        lockedTeamTournament(communityId, tournamentId);
        CommunityTournamentTeam selected = team(tournamentId, teamId);
        if (selected.getAdminProfile() == null
                || !Objects.equals(selected.getAdminProfile().getId(), current.getId()))
            throw new AccessDeniedException("Apenas o administrador atual pode cancelar");
        selected.setPendingAdminProfile(null);
        teamRepository.saveAndFlush(selected);
        return administrationStatus(selected, current);
    }

    private void requireTeamManager(Long communityId, Profile actor, CommunityTournamentTeam selected) {
        var membership = memberRepository.findByCommunityIdAndProfileId(communityId, actor.getId())
                .orElseThrow(() -> new AccessDeniedException("Não pertences a esta comunidade"));
        if (selected.getAdminProfile() != null
                && Objects.equals(selected.getAdminProfile().getId(), actor.getId())) return;
        // Organizers retain moderation privileges; routine roster work belongs to the team.
        if (membership.getRole() != CommunityRole.OWNER && membership.getRole() != CommunityRole.ADMIN)
            throw new AccessDeniedException("Não administras esta equipa");
    }

    @Transactional(readOnly = true)
    public List<CommunityTournamentTeamResponse> list(Long communityId, Long tournamentId, String username) {
        Profile actor = actor(username);
        requireMember(communityId, actor);
        CommunityTournament tournament = tournamentRepository.findById(tournamentId)
                .orElseThrow(() -> notFound());
        verifyScopeAndType(communityId, tournament);
        var teams = teamRepository.findByTournamentIdOrderByIdAsc(tournamentId);
        // One batch for the whole tournament instead of N+1 roster queries.
        var byTeam = playerRepository.findByTournamentIdOrderByTeamIdAscIdAsc(tournamentId)
                .stream().collect(Collectors.groupingBy(p -> p.getTeam().getId()));
        return teams.stream().map(t -> toResponse(t, tournament.getPlayersPerTeam(),
                byTeam.getOrDefault(t.getId(), List.of()))).toList();
    }

    private CommunityTournamentTeamResponse toResponse(CommunityTournamentTeam team, Integer size,
            List<CommunityTournamentTeamPlayer> roster) {
        return new CommunityTournamentTeamResponse(team.getId(), team.getName(), size, team.getCreatedAt(),
                roster.stream().map(p -> {
                    var profile = p.getProfile();
                    String display = profile.getNickname();
                    if (display == null || display.isBlank()) display = profile.getFullName();
                    if (display == null || display.isBlank()) display = profile.getUsername();
                    return new CommunityTournamentTeamResponse.Player(profile.getId(),
                            profile.getUsername(), display);
                }).toList());
    }

    // Null means an open roster: no predetermined size, but bounded to prevent abuse.
    private int capacity(CommunityTournament tournament) {
        return tournament.getPlayersPerTeam() == null
                ? MAX_PLAYERS_PER_TEAM : tournament.getPlayersPerTeam();
    }

    private CommunityTournamentTeam team(Long tournamentId, Long teamId) {
        var team = teamRepository.findById(teamId).orElseThrow(() -> notFound());
        if (!team.getTournament().getId().equals(tournamentId)) throw notFound();
        return team;
    }

    private CommunityTournament lockedTeamTournament(Long communityId, Long tournamentId) {
        var t = tournamentRepository.findByIdForUpdate(tournamentId).orElseThrow(() -> notFound());
        verifyScopeAndType(communityId, t);
        return t;
    }

    private void verifyScopeAndType(Long communityId, CommunityTournament tournament) {
        if (!tournament.getCommunity().getId().equals(communityId)) throw notFound();
        if (tournament.getEntryType() != TournamentEntryType.TEAM) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Este torneio é individual e não suporta equipas");
        }
    }

    private void requireDraft(CommunityTournament tournament) {
        if (tournament.getStatus() != TournamentStatus.DRAFT) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Os plantéis só podem ser alterados antes do torneio começar");
        }
    }

    private Profile actor(String username) {
        return profileRepository.findUserByUsernameIgnoreCase(username)
                .orElseThrow(() -> new IllegalArgumentException("Utilizador não encontrado"));
    }

    private void requireMember(Long cid, Profile actor) {
        if (!memberRepository.existsByCommunityIdAndProfileId(cid, actor.getId()))
            throw new AccessDeniedException("Não pertences a esta comunidade");
    }

    private void requireManager(Long cid, Profile actor) {
        var m = memberRepository.findByCommunityIdAndProfileId(cid, actor.getId())
                .orElseThrow(() -> new AccessDeniedException("Não pertences a esta comunidade"));
        if (m.getRole() != CommunityRole.ADMIN && m.getRole() != CommunityRole.OWNER)
            throw new AccessDeniedException("Apenas organizadores podem gerir equipas");
    }

    private ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Equipa ou competição não encontrada");
    }
}
