package com.example.desporto24.service;

import com.example.desporto24.enumeration.AttendanceStatus;
import com.example.desporto24.enumeration.ParticipantState;
import com.example.desporto24.enumeration.SessionStatus;
import com.example.desporto24.model.Profile;
import com.example.desporto24.model.Session;
import com.example.desporto24.model.community.CommunityPlayer;
import com.example.desporto24.model.community.CommunityRound;
import com.example.desporto24.model.community.CommunityRoundEntry;
import com.example.desporto24.model.session.SessionMvpVote;
import com.example.desporto24.model.session.SessionParticipant;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.SessionRepository;
import com.example.desporto24.repository.community.CommunityRoundEntryRepository;
import com.example.desporto24.repository.community.CommunityRoundRepository;
import com.example.desporto24.repository.session.SessionMvpVoteRepository;
import com.example.desporto24.repository.session.SessionParticipantRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SessionMvpServiceTest {

    @Mock private SessionRepository sessionRepository;
    @Mock private ProfileRepository profileRepository;
    @Mock private SessionParticipantRepository participantRepository;
    @Mock private SessionMvpVoteRepository voteRepository;
    @Mock private CommunityRoundRepository roundRepository;
    @Mock private CommunityRoundEntryRepository entryRepository;
    @InjectMocks private SessionMvpService service;

    private final Profile ana = profile(1L, "ana", "Ana Silva");
    private final Profile rui = profile(2L, "rui", "Rui Costa");
    private final Profile joao = profile(3L, "joao", null);
    private final Profile outsider = profile(9L, "zeca", "Zeca");

    @BeforeEach
    void wire() {
        ReflectionTestUtils.setField(service, "roundRepository", roundRepository);
        ReflectionTestUtils.setField(service, "roundEntryRepository", entryRepository);
        for (Profile p : List.of(ana, rui, joao, outsider)) {
            when(profileRepository.findUserByUsernameIgnoreCase(p.getUsername())).thenReturn(Optional.of(p));
            when(profileRepository.findById(p.getId())).thenReturn(Optional.of(p));
        }
        when(voteRepository.save(any(SessionMvpVote.class))).thenAnswer(i -> i.getArgument(0));
    }

    @Test
    void playerVotesForAnotherPlayerWhileTheVoteIsOpen() {
        Session s = game(Duration.ofHours(3), ana, rui, joao);
        when(voteRepository.findBySessionIdAndVoterId(7L, 1L)).thenReturn(Optional.empty());

        var view = service.vote(7L, "ana", "RUI");

        verify(voteRepository).save(argThat(v -> v.getVoter() == ana && v.getCandidate() == rui && v.getSession() == s));
        assertEquals("OPEN", view.status());
        assertNull(view.votes(), "no running count while the vote is open");
    }

    @Test
    void nobodyVotesForThemselves() {
        game(Duration.ofHours(3), ana, rui, joao);
        assertThrows(IllegalArgumentException.class, () -> service.vote(7L, "ana", "ana"));
        verify(voteRepository, never()).save(any());
    }

    @Test
    void onlyPlayersVoteAndOnlyForPlayers() {
        game(Duration.ofHours(3), ana, rui, joao);
        assertThrows(AccessDeniedException.class, () -> service.vote(7L, "zeca", "rui"));
        assertThrows(IllegalArgumentException.class, () -> service.vote(7L, "ana", "zeca"));
        verify(voteRepository, never()).save(any());
    }

    @Test
    void absentPlayersAreNeitherVotersNorCandidates() {
        Session s = game(Duration.ofHours(3), ana, rui, joao);
        SessionParticipant absent = participant(s, outsider);
        absent.setAttendanceStatus(AttendanceStatus.NO_SHOW);
        List<SessionParticipant> all = new ArrayList<>(participantRepository
                .findBySessionIdAndStateOrderByJoinedAtAsc(7L, ParticipantState.ACTIVE));
        all.add(absent);
        when(participantRepository.findBySessionIdAndStateOrderByJoinedAtAsc(7L, ParticipantState.ACTIVE)).thenReturn(all);

        assertThrows(IllegalArgumentException.class, () -> service.vote(7L, "ana", "zeca"));
        assertThrows(AccessDeniedException.class, () -> service.vote(7L, "zeca", "ana"));
    }

    @Test
    void voteIsClosedBeforeTheGameEndsAndAfterTwentyFourHours() {
        game(Duration.ofHours(1), ana, rui, joao);
        assertThrows(IllegalStateException.class, () -> service.vote(7L, "ana", "rui"));
        game(Duration.ofHours(27), ana, rui, joao);
        assertThrows(IllegalStateException.class, () -> service.vote(7L, "ana", "rui"));
    }

    @Test
    void cancelledGamesAndTinyGamesHaveNoVote() {
        Session s = game(Duration.ofHours(3), ana, rui, joao);
        s.setStatus(SessionStatus.CANCELLED);
        assertEquals("UNAVAILABLE", service.view(7L, "ana").status());
        s.setStatus(SessionStatus.OPEN);
        game(Duration.ofHours(3), ana, rui);
        assertEquals("UNAVAILABLE", service.view(7L, "ana").status());
    }

    @Test
    void agoraNaoHidesThePromptButKeepsAVoteAlreadyGiven() {
        game(Duration.ofHours(3), ana, rui, joao);
        when(voteRepository.findBySessionIdAndVoterId(7L, 1L)).thenReturn(Optional.empty());
        service.skip(7L, "ana");
        verify(voteRepository).save(argThat(v -> v.getVoter() == ana && v.getCandidate() == null));

        clearInvocations(voteRepository);
        when(voteRepository.findBySessionIdAndVoterId(7L, 1L)).thenReturn(Optional.of(
                SessionMvpVote.builder().voter(ana).candidate(rui).build()));
        service.skip(7L, "ana");
        verify(voteRepository, never()).save(any());
    }

    @Test
    void openViewListsTheOtherPlayersAndMyChoice() {
        game(Duration.ofHours(3), ana, rui, joao);
        when(voteRepository.findBySessionIdAndVoterId(7L, 1L)).thenReturn(Optional.of(
                SessionMvpVote.builder().voter(ana).candidate(rui).build()));

        var view = service.view(7L, "ana");

        assertTrue(view.canVote());
        assertTrue(view.answered());
        assertEquals("rui", view.myChoice());
        assertEquals(List.of("rui", "joao"), view.candidates().stream().map(c -> c.username()).toList());
        assertEquals("joao", view.candidates().get(1).name(), "falls back to the username");
    }

    @Test
    void closedViewShowsTheWinnerOrATieButNeverWhoVotedForWhom() {
        game(Duration.ofHours(30), ana, rui, joao);
        when(voteRepository.tally(7L)).thenReturn(List.<Object[]>of(new Object[]{2L, 2L}, new Object[]{3L, 1L}));
        var view = service.view(7L, "ana");
        assertEquals("CLOSED", view.status());
        assertEquals(3L, view.votes());
        assertEquals(List.of("rui"), view.winners().stream().map(c -> c.username()).toList());
        assertNull(view.myChoice());

        when(voteRepository.tally(7L)).thenReturn(List.<Object[]>of(new Object[]{2L, 2L}, new Object[]{3L, 2L}));
        assertEquals(2, service.view(7L, "ana").winners().size());
        assertNull(service.winnerId(7L), "a tie has no single MVP");

        when(voteRepository.tally(7L)).thenReturn(List.<Object[]>of(new Object[]{2L, 1L}));
        assertTrue(service.view(7L, "ana").winners().isEmpty(), "one vote is not enough");
    }

    @Test
    void outsidersSeeNothing() {
        game(Duration.ofHours(30), ana, rui, joao);
        assertEquals("UNAVAILABLE", service.view(7L, "zeca").status());
    }

    @Test
    void winnerFillsTheCommunityRoundMvpUnlessAnAdminAlreadyChoseOne() {
        Session s = game(Duration.ofHours(30), ana, rui, joao);
        when(voteRepository.tally(7L)).thenReturn(List.<Object[]>of(new Object[]{2L, 3L}));
        CommunityRound round = new CommunityRound();
        round.setId(40L);
        when(roundRepository.findBySourceSessionId(7L)).thenReturn(Optional.of(round));
        CommunityRoundEntry anaEntry = entry(ana, null);
        CommunityRoundEntry ruiEntry = entry(null, rui); // linked through the community player
        when(entryRepository.findByRoundIdOrderByIdAsc(40L)).thenReturn(List.of(anaEntry, ruiEntry));

        service.applyToCommunityRound(s);
        assertTrue(ruiEntry.isMvp());
        assertFalse(anaEntry.isMvp());

        ruiEntry.setMvp(false);
        anaEntry.setMvp(true); // the administrator's choice
        clearInvocations(entryRepository);
        service.applyToCommunityRound(s);
        assertFalse(ruiEntry.isMvp());
        verify(entryRepository, never()).save(any());
    }

    @Test
    void settleRunsOnceAfterTheVoteCloses() {
        Session s = game(Duration.ofHours(30), ana, rui, joao);
        when(sessionRepository.findByIdForUpdate(7L)).thenReturn(Optional.of(s));
        when(voteRepository.tally(7L)).thenReturn(List.of());
        service.settle(7L, Instant.now());
        assertNotNull(s.getMvpSettledAt());
        verify(sessionRepository).save(s);

        clearInvocations(sessionRepository);
        when(sessionRepository.findByIdForUpdate(7L)).thenReturn(Optional.of(s));
        service.settle(7L, Instant.now());
        verify(sessionRepository, never()).save(any());
    }

    @Test
    void settleWaitsWhileTheVoteIsOpen() {
        Session s = game(Duration.ofHours(5), ana, rui, joao);
        when(sessionRepository.findByIdForUpdate(7L)).thenReturn(Optional.of(s));
        service.settle(7L, Instant.now());
        assertNull(s.getMvpSettledAt());
    }

    @Test
    void pendingOffersTheMostRecentUnansweredGame() {
        Session older = game(8L, Duration.ofHours(20), ana, rui, joao);
        Session newer = game(7L, Duration.ofHours(3), ana, rui, joao);
        when(participantRepository.findByProfileAndStateWithGameBetween(eq(1L), eq(ParticipantState.ACTIVE), any(), any()))
                .thenReturn(List.of(participant(older, ana), participant(newer, ana)));
        when(voteRepository.answeredSessionIds(anyCollection(), eq(1L))).thenReturn(List.of(7L));
        when(voteRepository.findBySessionIdAndVoterId(anyLong(), eq(1L))).thenReturn(Optional.empty());

        var pending = service.pending("ana");

        assertTrue(pending.isPresent());
        assertEquals(8L, pending.get().sessionId());

        when(voteRepository.answeredSessionIds(anyCollection(), eq(1L))).thenReturn(List.of(7L, 8L));
        assertTrue(service.pending("ana").isEmpty());
    }

    // ---------------------------------------------------------------------------------------

    private Session game(Duration sinceStart, Profile... players) {
        return game(7L, sinceStart, players);
    }

    private Session game(Long id, Duration sinceStart, Profile... players) {
        Session s = new Session();
        s.setId(id);
        s.setSport("Futebol");
        s.setGameDate(Date.from(Instant.now().minus(sinceStart)));
        s.setStatus(SessionStatus.OPEN);
        s.setEnabled(true);
        s.setProfile(players.length > 0 ? players[0] : null);
        when(sessionRepository.findById(id)).thenReturn(Optional.of(s));
        when(sessionRepository.findByIdForUpdate(id)).thenReturn(Optional.of(s));
        List<SessionParticipant> list = Arrays.stream(players).map(p -> participant(s, p)).toList();
        when(participantRepository.findBySessionIdAndStateOrderByJoinedAtAsc(id, ParticipantState.ACTIVE)).thenReturn(list);
        return s;
    }

    private static SessionParticipant participant(Session s, Profile p) {
        return SessionParticipant.builder().session(s).profile(p)
                .state(ParticipantState.ACTIVE).attendanceStatus(AttendanceStatus.PENDING)
                .joinedAt(Instant.now()).build();
    }

    private static CommunityRoundEntry entry(Profile direct, Profile viaPlayer) {
        CommunityRoundEntry e = new CommunityRoundEntry();
        e.setProfile(direct);
        if (viaPlayer != null) {
            CommunityPlayer cp = new CommunityPlayer();
            cp.setProfile(viaPlayer);
            e.setCommunityPlayer(cp);
        }
        return e;
    }

    private static Profile profile(Long id, String username, String fullName) {
        Profile p = new Profile();
        p.setId(id);
        p.setUsername(username);
        p.setFullName(fullName);
        return p;
    }
}
