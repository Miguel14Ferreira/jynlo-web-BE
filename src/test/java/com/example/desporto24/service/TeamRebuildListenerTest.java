package com.example.desporto24.service;

import com.example.desporto24.enumeration.ParticipantState;
import com.example.desporto24.model.Profile;
import com.example.desporto24.model.Session;
import com.example.desporto24.model.dto.session.ConfirmRandomSessionTeamsRequest;
import com.example.desporto24.model.dto.session.SessionTeamPlayerResponse;
import com.example.desporto24.model.dto.session.SessionTeamSuggestionResponse;
import com.example.desporto24.repository.SessionRepository;
import com.example.desporto24.repository.session.SessionParticipantRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TeamRebuildListenerTest {
    private final SessionTeamSuggestionService teams = mock(SessionTeamSuggestionService.class);
    private final SessionRepository sessions = mock(SessionRepository.class);
    private final SessionParticipantRepository participants = mock(SessionParticipantRepository.class);
    private final SessionNotificationService notifications = mock(SessionNotificationService.class);
    private final TeamRebuildListener listener = new TeamRebuildListener(teams, sessions, participants, notifications);

    private Session game() {
        Session s = new Session(); s.setId(5L); s.setSport("Futebol"); s.setMaxParticipants(10);
        Profile org = new Profile(); org.setId(1L); org.setUsername("org"); s.setProfile(org);
        return s;
    }

    private static SessionTeamPlayerResponse player(String username) {
        SessionTeamPlayerResponse p = mock(SessionTeamPlayerResponse.class);
        when(p.username()).thenReturn(username);
        return p;
    }

    @Test
    void remakesTeamsWithAFreshSplitAndTellsThePlayers() {
        when(sessions.findById(5L)).thenReturn(Optional.of(game()));
        when(participants.countBySessionIdAndState(5L, ParticipantState.ACTIVE)).thenReturn(6L);
        List<SessionTeamPlayerResponse> a = List.of(player("a"), player("b"), player("c"));
        List<SessionTeamPlayerResponse> b = List.of(player("d"), player("e"), player("novo"));
        SessionTeamSuggestionResponse draw = mock(SessionTeamSuggestionResponse.class);
        when(draw.teamA()).thenReturn(a);
        when(draw.teamB()).thenReturn(b);
        when(teams.suggest(5L, "org", "RANDOM")).thenReturn(draw);
        listener.rebuild(new TeamRebuildListener.TeamsNeedRebuild(5L));
        ArgumentCaptor<ConfirmRandomSessionTeamsRequest> req = ArgumentCaptor.forClass(ConfirmRandomSessionTeamsRequest.class);
        verify(teams).confirm(eq(5L), eq("org"), eq("RANDOM"), req.capture());
        assertThat(req.getValue().teamB()).contains("novo");
        verify(notifications).notifyTeamsRebuilt(any());
    }

    @Test
    void leavesTeamsUndoneWhenTooFewOrWhenItFails() {
        when(sessions.findById(5L)).thenReturn(Optional.of(game()));
        when(participants.countBySessionIdAndState(5L, ParticipantState.ACTIVE)).thenReturn(3L);
        listener.rebuild(new TeamRebuildListener.TeamsNeedRebuild(5L));
        verifyNoInteractions(teams);
        when(participants.countBySessionIdAndState(5L, ParticipantState.ACTIVE)).thenReturn(6L);
        when(teams.suggest(anyLong(), anyString(), anyString())).thenThrow(new IllegalStateException("no"));
        listener.rebuild(new TeamRebuildListener.TeamsNeedRebuild(5L));
        verify(notifications, never()).notifyTeamsRebuilt(any());
    }

    @Test
    void waitsForTheGamesOwnMinimumBeforeRemakingTeams() {
        Session s = game(); s.setMinParticipants(8);
        when(sessions.findById(5L)).thenReturn(Optional.of(s));
        when(participants.countBySessionIdAndState(5L, ParticipantState.ACTIVE)).thenReturn(6L);
        listener.rebuild(new TeamRebuildListener.TeamsNeedRebuild(5L));
        verifyNoInteractions(teams);
    }
}
