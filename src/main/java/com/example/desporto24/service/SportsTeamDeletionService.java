package com.example.desporto24.service;

import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.team.*;
import com.example.desporto24.repository.community.CommunityChampionshipTeamRepository;
import com.example.desporto24.repository.community.CommunityTournamentTeamRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Retire only unreferenced, empty permanent teams.
 * Never destroy private chat, member decisions or historical trophies.
 */
@Service
@RequiredArgsConstructor
public class SportsTeamDeletionService {
    private final SportsTeamRepository teams;
    private final ProfileRepository profiles;
    private final SportsTeamMemberRepository members;
    private final SportsTeamContentRepository content;
    private final SportsTeamFollowRepository followers;
    private final SportsTeamCommunityMembershipRepository communities;
    private final SportsTeamCompetitionApplicationRepository applications;
    private final SportsTeamCompetitionInvitationRepository invitations;
    private final SportsTeamChallengeRepository challenges;
    private final CommunityTournamentTeamRepository tournamentTeams;
    private final CommunityChampionshipTeamRepository championshipTeams;
    private final com.example.desporto24.repository.team.SportsTeamContentReactionRepository reactions;
    private final com.example.desporto24.repository.social.SocialStoryRepository stories;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    @Transactional
    public void deleteEmpty(Long teamId, String username) {
        if (teamId == null || teamId <= 0)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Equipa inválida");
        var actor = profiles.findUserByUsername(username)
                .orElseThrow(() -> new AccessDeniedException("Utilizador desconhecido"));
        var team = teams.findForDeletion(teamId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Equipa não encontrada"));
        if (!team.getOwner().getId().equals(actor.getId()))
            throw new AccessDeniedException("Só o responsável pode eliminar a equipa");
        if (Boolean.FALSE.equals(actor.getEnabled()) || actor.getModerationSuspendedAt() != null)
            throw new AccessDeniedException("Conta indisponível para gerir equipas");
        // Refuse deletion if anything might be retained or referenced by another module.
        // All invitation statuses (including declined) are checked, not only ACTIVE.
        if (followers.existsByTeamId(teamId)
                || members.existsByTeamId(teamId)
                // Only the owner's own chat/posts may go with the team; other people's words are kept.
                || content.existsByTeamIdAndAuthorIdNot(teamId, actor.getId())
                || (stories != null && stories.existsByTeamId(teamId))
                || communities.existsByTeamId(teamId)
                || applications.existsByTeamId(teamId)
                || invitations.existsByTeamId(teamId)
                || challenges.existsByChallengerIdOrChallengedId(teamId,teamId)
                || tournamentTeams.existsByGlobalTeamId(teamId)
                || championshipTeams.existsByGlobalTeamId(teamId))
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "A equipa tem histórico ou ligações. Não pode ser eliminada.");
        if (content.existsByTeamId(teamId)) {
            if (reactions != null) reactions.deleteAllForTeam(teamId);
            content.deleteAll(content.findByTeamId(teamId));
            content.flush();
        }
        teams.delete(team);
        teams.flush();
    }

    /**
     * A team created by a Google Play test robot (owner marked review_account). Robot members, followers and robot
     * posts go first; if anything real is still attached (a person joined, a tournament uses it), it is kept.
     * Returns true when deleted.
     */
    @Transactional
    public boolean deleteRobotTeam(Long teamId) {
        if (jdbc == null || teamId == null) return false;
        var team = teams.findForDeletion(teamId).orElse(null);
        if (team == null || team.getOwner() == null || !team.getOwner().isReviewAccount()) return false;
        String robots = "(select id from desporto24.profile where review_account = true)";
        jdbc.update("delete from desporto24.sports_team_member where team_id = ? and profile_id in " + robots, teamId);
        jdbc.update("delete from desporto24.sports_team_follow where team_id = ? and follower_profile_id in " + robots, teamId);
        if (followers.existsByTeamId(teamId)
                || members.existsByTeamId(teamId)
                || content.existsByTeamIdAndAuthorIdNot(teamId, team.getOwner().getId())
                || (stories != null && stories.existsByTeamId(teamId))
                || communities.existsByTeamId(teamId)
                || applications.existsByTeamId(teamId)
                || invitations.existsByTeamId(teamId)
                || challenges.existsByChallengerIdOrChallengedId(teamId, teamId)
                || tournamentTeams.existsByGlobalTeamId(teamId)
                || championshipTeams.existsByGlobalTeamId(teamId)) return false;
        if (content.existsByTeamId(teamId)) {
            if (reactions != null) reactions.deleteAllForTeam(teamId);
            content.deleteAll(content.findByTeamId(teamId));
            content.flush();
        }
        teams.delete(team);
        teams.flush();
        return true;
    }
}
