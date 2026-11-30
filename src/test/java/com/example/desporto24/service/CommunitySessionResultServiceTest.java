package com.example.desporto24.service;

import com.example.desporto24.enumeration.CommunityRole;
import com.example.desporto24.enumeration.ParticipantState;
import com.example.desporto24.enumeration.SessionStatus;
import com.example.desporto24.model.Profile;
import com.example.desporto24.model.Session;
import com.example.desporto24.model.community.Community;
import com.example.desporto24.model.community.CommunityMember;
import com.example.desporto24.model.community.CommunityRound;
import com.example.desporto24.model.community.CommunitySeason;
import com.example.desporto24.model.dto.community.CommunityRoundResponse;
import com.example.desporto24.model.dto.community.CommunitySessionResultRequest;
import com.example.desporto24.model.dto.community.CreateCommunityRoundRequest;
import com.example.desporto24.model.session.SessionParticipant;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.SessionRepository;
import com.example.desporto24.repository.community.CommunityMemberRepository;
import com.example.desporto24.repository.community.CommunityRepository;
import com.example.desporto24.repository.community.CommunityRoundRepository;
import com.example.desporto24.repository.session.SessionParticipantRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CommunitySessionResultServiceTest {
    @Mock CommunityRepository communities;
    @Mock CommunityMemberRepository memberships;
    @Mock ProfileRepository profiles;
    @Mock SessionRepository sessions;
    @Mock SessionParticipantRepository participants;
    @Mock CommunityRoundRepository rounds;
    @Mock CommunityCompetitionService competition;
    @InjectMocks CommunitySessionResultService service;

    private final long communityId = 8L;
    private final long sessionId = 63L;

    private CommunitySessionResultRequest winnerA() {
        return new CommunitySessionResultRequest(CommunitySessionResultRequest.Outcome.A, List.of(
                new CommunitySessionResultRequest.Player("ana", CommunitySessionResultRequest.Team.A),
                new CommunitySessionResultRequest.Player("bea", CommunitySessionResultRequest.Team.B)));
    }

    private void eligible(CommunityRole role, boolean rankingsEnabled) {
        var community = Community.builder().id(communityId).rankingsEnabled(rankingsEnabled).build();
        var owner = new Profile(); owner.setId(90L);
        var member = CommunityMember.builder().role(role).build();
        org.mockito.Mockito.lenient().when(communities.findById(communityId)).thenReturn(Optional.of(community));
        org.mockito.Mockito.lenient().when(profiles.findUserByUsernameIgnoreCase("manager")).thenReturn(Optional.of(owner));
        org.mockito.Mockito.lenient().when(memberships.findByCommunityIdAndProfileId(communityId, 90L)).thenReturn(Optional.of(member));
    }

    private void pastSession(SessionStatus status) { pastSession(status, "Futebol"); }

    private void pastSession(SessionStatus status, String sport) {
        var session = new Session();
        session.setId(sessionId);
        session.setSport(sport);
        session.setStatus(status);
        session.setGameDate(Date.from(Instant.now().minusSeconds(86400)));
        when(sessions.lockForCommunityResult(communityId, sessionId)).thenReturn(Optional.of(session));
    }

    private void players() {
        var ana = new Profile(); ana.setUsername("ana");
        var bea = new Profile(); bea.setUsername("bea");
        when(participants.findBySessionIdAndStateOrderByJoinedAtAsc(sessionId, ParticipantState.ACTIVE))
                .thenReturn(List.of(SessionParticipant.builder().profile(ana).build(),
                        SessionParticipant.builder().profile(bea).build()));
    }

    @Test
    void createsRankedRoundWithPlayerResultsAndUniqueSessionReference() {
        eligible(CommunityRole.ADMIN, true);
        pastSession(SessionStatus.COMPLETED);
        players();
        var response = new CommunityRoundResponse(25L,"Sessão #63", Instant.now(), List.of(),
                "Futebol", null, null, null);
        var round = new CommunityRound(); round.setId(25L);
        when(competition.createRoundFromGame(eq(communityId), eq("manager"), any(CreateCommunityRoundRequest.class)))
                .thenReturn(response);
        when(rounds.findById(25L)).thenReturn(Optional.of(round));

        assertEquals(25L, service.record(communityId, sessionId, "manager", winnerA()).id());
        var captor = ArgumentCaptor.forClass(CreateCommunityRoundRequest.class);
        verify(competition).createRoundFromGame(eq(communityId), eq("manager"), captor.capture());
        assertEquals(2, captor.getValue().entries().size());
        assertEquals("WIN", captor.getValue().entries().get(0).result().name());
        assertEquals("LOSS", captor.getValue().entries().get(1).result().name());
        assertEquals(0, captor.getValue().entries().get(0).goals());
        assertEquals(sessionId, round.getSourceSessionId());
        verify(rounds).saveAndFlush(round);
    }

    @Test
    void sharedSeasonGameUsesOnlyItsSelectedCommunityForResults() {
        eligible(CommunityRole.ADMIN, true);
        Community group = Community.builder().id(communityId).rankingsEnabled(true).build();
        CommunitySeason season = CommunitySeason.builder().id(27L).community(group).active(true).build();
        Session game = new Session();
        game.setId(sessionId);
        game.setSport("Futebol");
        game.setSeasonCompetition(season);
        game.setStatus(SessionStatus.COMPLETED);
        game.setGameDate(Date.from(Instant.now().minusSeconds(86400)));
        // A shared game has no direct community, but an explicit season destination.
        when(sessions.lockForCommunityResult(communityId, sessionId)).thenReturn(Optional.of(game));
        players();
        var round = new CommunityRound(); round.setId(25L);
        var response = new CommunityRoundResponse(25L, "Sessão #63",
                Instant.now(), List.of(), "Futebol", null, null, null);
        when(competition.createRoundFromGame(eq(communityId), eq("manager"),
                any(CreateCommunityRoundRequest.class))).thenReturn(response);
        when(rounds.findById(25L)).thenReturn(Optional.of(round));

        assertEquals(25L, service.record(communityId, sessionId, "manager", winnerA()).id());
        assertEquals(sessionId, round.getSourceSessionId());
        verify(rounds).saveAndFlush(round);

        season.setActive(false);
        assertThrows(ResponseStatusException.class,
                () -> service.record(communityId, sessionId, "manager", winnerA()));
        verify(competition, times(1)).createRoundFromGame(eq(communityId), eq("manager"),
                any(CreateCommunityRoundRequest.class));
    }

    @Test
    void rejectsDisabledRankingsWithoutTouchingSessionsOrStandings() {
        eligible(CommunityRole.ADMIN, false);
        assertThrows(ResponseStatusException.class,
                () -> service.record(communityId, sessionId, "manager", winnerA()));
        verifyNoInteractions(sessions, competition, rounds);
    }

    @Test
    void rejectsNonManagers() {
        eligible(CommunityRole.MEMBER, true);
        assertThrows(AccessDeniedException.class,
                () -> service.record(communityId, sessionId, "manager", winnerA()));
        verifyNoInteractions(sessions, competition);
    }

    @Test
    void refusesCancelledSessions() {
        eligible(CommunityRole.ADMIN, true);
        pastSession(SessionStatus.CANCELLED);
        assertThrows(ResponseStatusException.class,
                () -> service.record(communityId, sessionId, "manager", winnerA()));
        verifyNoInteractions(competition);
    }

    @Test
    void refusesDuplicateSessionBeforeCreatingAnyRound() {
        eligible(CommunityRole.ADMIN, true);
        pastSession(SessionStatus.COMPLETED);
        when(rounds.existsByCommunityIdAndSourceSessionId(communityId, sessionId)).thenReturn(true);
        assertThrows(ResponseStatusException.class,
                () -> service.record(communityId, sessionId, "manager", winnerA()));
        verifyNoInteractions(competition);
    }

    @Test
    void refusesInventedPlayersAndUnbalancedTeams() {
        eligible(CommunityRole.ADMIN, true);
        pastSession(SessionStatus.COMPLETED);
        players();
        assertThrows(IllegalArgumentException.class, () -> service.record(
                communityId, sessionId, "manager",
                new CommunitySessionResultRequest(CommunitySessionResultRequest.Outcome.A, List.of(
                    new CommunitySessionResultRequest.Player("ana", CommunitySessionResultRequest.Team.A),
                    new CommunitySessionResultRequest.Player("impostor", CommunitySessionResultRequest.Team.B)))));
        assertThrows(IllegalArgumentException.class, () -> service.record(
                communityId, sessionId, "manager",
                new CommunitySessionResultRequest(CommunitySessionResultRequest.Outcome.DRAW, List.of(
                    new CommunitySessionResultRequest.Player("ana", CommunitySessionResultRequest.Team.A),
                    new CommunitySessionResultRequest.Player("bea", CommunitySessionResultRequest.Team.A)))));
        verifyNoInteractions(competition);
    }
    @Test
    void preservesExplicitFootballGoalsAndAssistsWithoutInventingTeamScore() {
        eligible(CommunityRole.ADMIN, true);
        pastSession(SessionStatus.COMPLETED);
        players();
        var round = new CommunityRound(); round.setId(25L);
        when(competition.createRoundFromGame(eq(communityId), eq("manager"), any(CreateCommunityRoundRequest.class)))
                .thenReturn(new CommunityRoundResponse(25L, "Sessão #63", Instant.now(), List.of(),
                        "Futebol", null, null, null));
        when(rounds.findById(25L)).thenReturn(Optional.of(round));
        var report = new CommunitySessionResultRequest(CommunitySessionResultRequest.Outcome.A, List.of(
                new CommunitySessionResultRequest.Player("ana", CommunitySessionResultRequest.Team.A, 2, 1),
                new CommunitySessionResultRequest.Player("bea", CommunitySessionResultRequest.Team.B, 1, 0)));
        assertEquals(25L, service.record(communityId, sessionId, "manager", report).id());
        var captured = ArgumentCaptor.forClass(CreateCommunityRoundRequest.class);
        verify(competition).createRoundFromGame(eq(communityId), eq("manager"), captured.capture());
        assertEquals(2, captured.getValue().entries().get(0).goals());
        assertEquals(1, captured.getValue().entries().get(0).assists());
        assertEquals(1, captured.getValue().entries().get(1).goals());
        assertNull(captured.getValue().teamScore());
    }

    @Test
    void rejectsImpossibleIndividualStatsBeforeCreatingRound() {
        eligible(CommunityRole.ADMIN, true);
        pastSession(SessionStatus.COMPLETED);
        players();
        var report = new CommunitySessionResultRequest(CommunitySessionResultRequest.Outcome.A, List.of(
                new CommunitySessionResultRequest.Player("ana", CommunitySessionResultRequest.Team.A, -1, 0),
                new CommunitySessionResultRequest.Player("bea", CommunitySessionResultRequest.Team.B, 0, 0)));
        assertThrows(IllegalArgumentException.class,
                () -> service.record(communityId, sessionId, "manager", report));
        verifyNoInteractions(competition);
    }

    @Test
    void oldWinnerOnlyPayloadRetainsZeroTotalsForExistingClients() {
        eligible(CommunityRole.ADMIN, true);
        pastSession(SessionStatus.COMPLETED);
        players();
        var round = new CommunityRound(); round.setId(25L);
        when(competition.createRoundFromGame(eq(communityId), eq("manager"), any(CreateCommunityRoundRequest.class)))
                .thenReturn(new CommunityRoundResponse(25L, "Sessão #63", Instant.now(), List.of(),
                        "Futebol", null, null, null));
        when(rounds.findById(25L)).thenReturn(Optional.of(round));
        service.record(communityId, sessionId, "manager", winnerA());
        var captor = ArgumentCaptor.forClass(CreateCommunityRoundRequest.class);
        verify(competition).createRoundFromGame(eq(communityId), eq("manager"), captor.capture());
        assertEquals(0, captor.getValue().entries().get(0).goals());
        assertEquals(0, captor.getValue().entries().get(0).assists());
        assertNull(captor.getValue().teamScore());
    }

    @Test
    void rejectsIndividualFootballStatisticsForOtherSports() {
        eligible(CommunityRole.ADMIN, true);
        var game = new Session();
        game.setId(sessionId);
        game.setSport("Andebol");
        game.setStatus(SessionStatus.COMPLETED);
        game.setGameDate(Date.from(Instant.now().minusSeconds(86400)));
        when(sessions.lockForCommunityResult(communityId, sessionId)).thenReturn(Optional.of(game));
        players();
        var invalid = new CommunitySessionResultRequest(CommunitySessionResultRequest.Outcome.A, List.of(
                new CommunitySessionResultRequest.Player("ana", CommunitySessionResultRequest.Team.A, 2, 1),
                new CommunitySessionResultRequest.Player("bea", CommunitySessionResultRequest.Team.B)));
        assertThrows(IllegalArgumentException.class,
                () -> service.record(communityId, sessionId, "manager", invalid));
        verifyNoInteractions(competition);
    }

    @Test
    void adminCanNegotiateFootballScorerSupportBeforeRecording() {
        eligible(CommunityRole.ADMIN, true);
        var community = Community.builder().id(communityId).rankingsEnabled(true).build();
        var session = new Session();
        session.setId(sessionId);
        session.setCommunity(community);
        session.setSport("Futebol");
        when(sessions.findById(sessionId)).thenReturn(Optional.of(session));

        var capabilities = service.capabilities(communityId, sessionId, "manager");

        assertTrue(capabilities.footballGoalsAssists());
        assertTrue(capabilities.footballFinalScore());
        assertEquals(1, capabilities.version());
        verifyNoInteractions(competition, rounds);
    }

    @Test
    void otherSportsCanNegotiateButCannotClaimFootballScorerSupport() {
        eligible(CommunityRole.ADMIN, true);
        var community = Community.builder().id(communityId).rankingsEnabled(true).build();
        var session = new Session();
        session.setId(sessionId);
        session.setCommunity(community);
        session.setSport("Andebol");
        when(sessions.findById(sessionId)).thenReturn(Optional.of(session));

        var capabilities = service.capabilities(communityId, sessionId, "manager");

        assertFalse(capabilities.footballGoalsAssists());
        assertFalse(capabilities.footballFinalScore());
        assertEquals(1, capabilities.version());
        verifyNoInteractions(competition, rounds);
    }

    @Test
    void nonAdminCannotProbeCapabilitiesOrPrivateRoster() {
        eligible(CommunityRole.MEMBER, true);

        assertThrows(AccessDeniedException.class,
                () -> service.capabilities(communityId, sessionId, "manager"));

        verifyNoInteractions(sessions, competition, rounds);
    }

    @Test
    void capabilitiesRejectUnlinkedSessionForCommunity() {
        eligible(CommunityRole.ADMIN, true);
        var session = new Session();
        session.setId(sessionId);
        session.setSport("Futebol");
        when(sessions.findById(sessionId)).thenReturn(Optional.of(session));

        assertThrows(ResponseStatusException.class,
                () -> service.capabilities(communityId, sessionId, "manager"));

        verifyNoInteractions(competition, rounds);
    }

    @Test
    void officialFootballScoreAndIndividualScorersAreRecordedInOneRound() {
        eligible(CommunityRole.ADMIN, true);
        pastSession(SessionStatus.COMPLETED);
        players();
        var round = new CommunityRound(); round.setId(25L);
        when(competition.createRoundFromGame(eq(communityId), eq("manager"),
                any(CreateCommunityRoundRequest.class)))
                .thenReturn(new CommunityRoundResponse(25L, "Sessão #63",
                        Instant.now(), List.of(), "Futebol", null, null, null));
        when(rounds.findById(25L)).thenReturn(Optional.of(round));
        var request = new CommunitySessionResultRequest(
                CommunitySessionResultRequest.Outcome.A, List.of(
                    new CommunitySessionResultRequest.Player(
                            "ana", CommunitySessionResultRequest.Team.A, 2, 1),
                    new CommunitySessionResultRequest.Player(
                            "bea", CommunitySessionResultRequest.Team.B, 1, 0)), 3, 1);
        assertEquals(25L, service.record(communityId, sessionId, "manager", request).id());
        var captured = ArgumentCaptor.forClass(CreateCommunityRoundRequest.class);
        verify(competition).createRoundFromGame(eq(communityId), eq("manager"), captured.capture());
        assertEquals("FOOTBALL_FINAL", captured.getValue().eventType());
        assertEquals(3, captured.getValue().teamScore().sideA());
        assertEquals(1, captured.getValue().teamScore().sideB());
        assertEquals(2, captured.getValue().entries().get(0).goals());
        assertEquals(1, captured.getValue().entries().get(0).assists());
        assertEquals(sessionId, round.getSourceSessionId());
    }

    @Test
    void officialFootballScoreRejectsMissingSideAndContradictoryOutcome() {
        eligible(CommunityRole.ADMIN, true);
        pastSession(SessionStatus.COMPLETED);
        players();
        var invalid = new CommunitySessionResultRequest(
                CommunitySessionResultRequest.Outcome.B, winnerA().players(), 2, 1);
        assertThrows(IllegalArgumentException.class,
                () -> service.record(communityId, sessionId, "manager", invalid));
        var incomplete = new CommunitySessionResultRequest(
                CommunitySessionResultRequest.Outcome.A, winnerA().players(), 2, null);
        assertThrows(IllegalArgumentException.class,
                () -> service.record(communityId, sessionId, "manager", incomplete));
        verifyNoInteractions(competition);
    }

    @Test
    void onlyFootballCanRecordThisOfficialScore() {
        eligible(CommunityRole.ADMIN, true);
        var game = new Session();
        game.setId(sessionId);
        game.setSport("Andebol");
        game.setStatus(SessionStatus.COMPLETED);
        game.setGameDate(Date.from(Instant.now().minusSeconds(86400)));
        when(sessions.lockForCommunityResult(communityId, sessionId))
                .thenReturn(Optional.of(game));
        players();
        var invalid = new CommunitySessionResultRequest(
                CommunitySessionResultRequest.Outcome.A, winnerA().players(), 2, 1);
        assertThrows(IllegalArgumentException.class,
                () -> service.record(communityId, sessionId, "manager", invalid));
        verifyNoInteractions(competition);
    }


    @Test
    void playersWithoutAccountFromTheWhatsAppLinkStillMoveTheTable() {
        eligible(CommunityRole.ADMIN, true);
        pastSession(SessionStatus.COMPLETED);
        players();
        var guestRepo = org.mockito.Mockito.mock(com.example.desporto24.repository.session.SessionGuestRequestRepository.class);
        var playerRepo = org.mockito.Mockito.mock(com.example.desporto24.repository.community.CommunityPlayerRepository.class);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "guestRequests", guestRepo);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "communityPlayers", playerRepo);
        // ana and bea are members of the community.
        org.mockito.Mockito.lenient().when(memberships.findByCommunityIdAndProfileId(communityId, null))
                .thenReturn(Optional.of(CommunityMember.builder().role(CommunityRole.MEMBER).build()));

        var vasquinho = com.example.desporto24.model.community.CommunityPlayer.builder().id(31L).displayName("Vasquinho").build();
        var fromTable = new com.example.desporto24.model.session.SessionGuestRequest();
        fromTable.setId(5L); fromTable.setDisplayName("Vasquinho"); fromTable.setCommunityPlayer(vasquinho);
        var newName = new com.example.desporto24.model.session.SessionGuestRequest();
        newName.setId(6L); newName.setDisplayName("Tiago");
        when(guestRepo.findBySessionIdAndStatusOrderByCreatedAtAsc(sessionId,
                com.example.desporto24.model.session.SessionGuestRequest.State.APPROVED)).thenReturn(List.of(fromTable, newName));
        when(playerRepo.findByCommunityIdAndNormalizedName(communityId, "tiago")).thenReturn(Optional.empty());
        when(playerRepo.saveAndFlush(any())).thenAnswer(i -> {
            com.example.desporto24.model.community.CommunityPlayer created = i.getArgument(0);
            created.setId(77L);
            return created;
        });
        var response = new CommunityRoundResponse(25L,"Sessão #63", Instant.now(), List.of(), "Futebol", null, null, null);
        var round = new CommunityRound(); round.setId(25L);
        when(competition.createRoundFromGame(eq(communityId), eq("manager"), any(CreateCommunityRoundRequest.class))).thenReturn(response);
        when(rounds.findById(25L)).thenReturn(Optional.of(round));

        var result = new CommunitySessionResultRequest(CommunitySessionResultRequest.Outcome.A, List.of(
                new CommunitySessionResultRequest.Player("ana", CommunitySessionResultRequest.Team.A),
                new CommunitySessionResultRequest.Player("guest:5", CommunitySessionResultRequest.Team.A),
                new CommunitySessionResultRequest.Player("bea", CommunitySessionResultRequest.Team.B),
                new CommunitySessionResultRequest.Player("guest:6", CommunitySessionResultRequest.Team.B)));
        service.record(communityId, sessionId, "manager", result);

        var captor = ArgumentCaptor.forClass(CreateCommunityRoundRequest.class);
        verify(competition).createRoundFromGame(eq(communityId), eq("manager"), captor.capture());
        var entries = captor.getValue().entries();
        assertEquals(4, entries.size());
        assertEquals("player:31", entries.get(1).username(), "a name picked from the table keeps its table row");
        assertEquals("WIN", entries.get(1).result().name());
        assertEquals("player:77", entries.get(3).username(), "a new name becomes a new table player");
        assertEquals("LOSS", entries.get(3).result().name());
    }

    @Test
    void raceSportRecordsFinishingOrderWithoutTeams() {
        eligible(CommunityRole.ADMIN, true);
        pastSession(SessionStatus.COMPLETED, "Corrida");
        players();
        var round = new CommunityRound(); round.setId(26L);
        when(competition.createRoundFromGame(eq(communityId), eq("manager"), any(CreateCommunityRoundRequest.class)))
                .thenReturn(new CommunityRoundResponse(26L, "Sessão #63", Instant.now(), List.of(),
                        "Corrida", null, null, null));
        when(rounds.findById(26L)).thenReturn(Optional.of(round));
        var report = new CommunitySessionResultRequest(null, List.of(
                CommunitySessionResultRequest.Player.finisher("bea", 1, new java.math.BigDecimal("1830.5")),
                CommunitySessionResultRequest.Player.finisher("ana", 2, null)));
        assertEquals(26L, service.record(communityId, sessionId, "manager", report).id());
        var captured = ArgumentCaptor.forClass(CreateCommunityRoundRequest.class);
        verify(competition).createRoundFromGame(eq(communityId), eq("manager"), captured.capture());
        var entries = captured.getValue().entries();
        assertEquals(1, entries.get(0).finishPosition());
        assertEquals(new java.math.BigDecimal("1830.5"), entries.get(0).elapsedSeconds());
        assertNull(entries.get(0).team());
        assertEquals(2, entries.get(1).finishPosition());
        assertEquals(sessionId, round.getSourceSessionId());
    }

    @Test
    void raceSportRejectsRepeatedPositionsAndTeamOutcome() {
        eligible(CommunityRole.ADMIN, true);
        pastSession(SessionStatus.COMPLETED, "Corrida");
        players();
        var repeated = new CommunitySessionResultRequest(null, List.of(
                CommunitySessionResultRequest.Player.finisher("ana", 1, null),
                CommunitySessionResultRequest.Player.finisher("bea", 1, null)));
        assertThrows(IllegalArgumentException.class,
                () -> service.record(communityId, sessionId, "manager", repeated));
        assertThrows(IllegalArgumentException.class,
                () -> service.record(communityId, sessionId, "manager", winnerA()));
        verifyNoInteractions(competition);
    }

    @Test
    void individualSportsRecordAFinalPlacingWithoutTimes() {
        eligible(CommunityRole.ADMIN, true);
        pastSession(SessionStatus.COMPLETED, "Golfe");
        players();
        var round = new CommunityRound(); round.setId(27L);
        when(competition.createRoundFromGame(eq(communityId), eq("manager"), any(CreateCommunityRoundRequest.class)))
                .thenReturn(new CommunityRoundResponse(27L, "Sessão #63", Instant.now(), List.of(),
                        "Golfe", null, null, null));
        when(rounds.findById(27L)).thenReturn(Optional.of(round));
        var report = new CommunitySessionResultRequest(null, List.of(
                CommunitySessionResultRequest.Player.finisher("ana", 1, null),
                CommunitySessionResultRequest.Player.finisher("bea", 2, null)));
        service.record(communityId, sessionId, "manager", report);
        var captured = ArgumentCaptor.forClass(CreateCommunityRoundRequest.class);
        verify(competition).createRoundFromGame(eq(communityId), eq("manager"), captured.capture());
        assertEquals("PLACEMENT", captured.getValue().eventType());
        assertEquals(1, captured.getValue().entries().get(0).finishPosition());
        assertTrue(CommunityRoundEventType.isRaceEvent("Golfe", "PLACEMENT"));
        assertTrue(CommunityRoundEventType.isChampionshipRaceEvent("Atletismo", "PLACEMENT"));
        assertFalse(CommunityRoundEventType.isRaceEvent("Futebol", "PLACEMENT"));
    }

    @Test
    void activitiesHaveNoResultToRecord() {
        eligible(CommunityRole.ADMIN, true);
        pastSession(SessionStatus.COMPLETED, "Yoga");
        players();
        assertThrows(IllegalArgumentException.class,
                () -> service.record(communityId, sessionId, "manager", winnerA()));
        verifyNoInteractions(competition);
    }
}
