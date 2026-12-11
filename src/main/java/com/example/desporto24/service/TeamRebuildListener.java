package com.example.desporto24.service;

import com.example.desporto24.enumeration.ParticipantState;
import com.example.desporto24.model.Session;
import com.example.desporto24.model.dto.session.ConfirmRandomSessionTeamsRequest;
import com.example.desporto24.model.dto.session.SessionTeamPlayerResponse;
import com.example.desporto24.repository.SessionRepository;
import com.example.desporto24.repository.session.SessionParticipantRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Teams were already made and the list changed (someone left and the next on the waiting list came in,
 * someone joined, …): the teams are made again for whoever is going now, balanced by form/ranking when the
 * game has a ranking community, otherwise a fresh random split. Runs after the change is saved, in its own
 * transaction, so a failure here never undoes the change itself; if it cannot be done (too few players),
 * the teams simply stay undone as before.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TeamRebuildListener {
    public record TeamsNeedRebuild(Long sessionId) {}

    private final SessionTeamSuggestionService teams;
    private final SessionRepository sessions;
    private final SessionParticipantRepository participants;
    private final SessionNotificationService notifications;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void rebuild(TeamsNeedRebuild event) {
        if (event == null || event.sessionId() == null) return;
        Session session = sessions.findById(event.sessionId()).orElse(null);
        if (session == null || session.getProfile() == null || session.getProfile().getUsername() == null) return;
        long active = participants.countBySessionIdAndState(session.getId(), ParticipantState.ACTIVE);
        // Respect the game's own minimum; two teams always need at least 2 players each.
        int needed = Math.max(SessionMinimumPlayers.required(session), SessionTeamSuggestionService.MIN_PLAYERS_FOR_TEAMS);
        if (active < needed) return;
        String organiser = session.getProfile().getUsername();
        try {
            if (TeamBalancingSportPolicy.rankingCommunity(session) != null) {
                teams.confirm(session.getId(), organiser, "FORM");
            } else {
                var draw = teams.suggest(session.getId(), organiser, "RANDOM");
                teams.confirm(session.getId(), organiser, "RANDOM", new ConfirmRandomSessionTeamsRequest(
                        draw.teamA().stream().map(SessionTeamPlayerResponse::username).toList(),
                        draw.teamB().stream().map(SessionTeamPlayerResponse::username).toList()));
            }
            notifications.notifyTeamsRebuilt(session);
            log.info("teams_rebuilt session={}", session.getId());
        } catch (RuntimeException e) {
            log.info("Teams not rebuilt for session {}: {}", session.getId(), e.getMessage());
        }
    }
}
