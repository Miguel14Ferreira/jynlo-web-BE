package com.example.desporto24.service;

import com.example.desporto24.enumeration.AttendanceStatus;
import com.example.desporto24.enumeration.CommunityMatchResult;
import com.example.desporto24.enumeration.ParticipantState;
import com.example.desporto24.model.Profile;
import com.example.desporto24.model.Session;
import com.example.desporto24.model.community.CommunityRound;
import com.example.desporto24.model.community.CommunityRoundEntry;
import com.example.desporto24.model.session.SessionParticipant;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.community.CommunityMemberRepository;
import com.example.desporto24.repository.community.CommunityRoundEntryRepository;
import com.example.desporto24.repository.community.CommunityRoundRepository;
import com.example.desporto24.repository.session.SessionParticipantRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProfileGamesServiceTest {
    private final ProfileRepository profiles = mock(ProfileRepository.class);
    private final SessionParticipantRepository participants = mock(SessionParticipantRepository.class);
    private final CommunityMemberRepository members = mock(CommunityMemberRepository.class);
    private final CommunityRoundRepository rounds = mock(CommunityRoundRepository.class);
    private final CommunityRoundEntryRepository entries = mock(CommunityRoundEntryRepository.class);
    private final ProfileGamesService service = new ProfileGamesService(profiles, participants, members, rounds, entries);
    private Profile miguel, rui;

    private Profile profile(long id, String name) {
        Profile p = new Profile();
        p.setId(id);
        p.setUsername(name);
        p.setEnabled(true);
        when(profiles.findUserByUsernameIgnoreCase(name)).thenReturn(Optional.of(p));
        return p;
    }

    private Session session(long id, boolean privateGame, Instant when) {
        Session s = new Session();
        s.setId(id);
        s.setOutcome(com.example.desporto24.enumeration.SessionOutcome.OCCURRED);
        s.setSport("Futebol");
        s.setCity("Lisboa");
        s.setPrivateGame(privateGame);
        s.setGameDate(Date.from(when));
        return s;
    }

    private SessionParticipant part(Session s, Profile p) {
        SessionParticipant sp = new SessionParticipant();
        sp.setSession(s);
        sp.setProfile(p);
        return sp;
    }

    @BeforeEach
    void setUp() {
        miguel = profile(1L, "miguel");
        rui = profile(2L, "rui");
    }

    @Test
    void showsPlayedGamesWithTheResultAndHidesPrivateOnesFromStrangers() {
        Session open = session(10L, false, Instant.now().minusSeconds(86400));
        Session secret = session(11L, true, Instant.now().minusSeconds(3 * 86400));
        when(participants.findByProfileIdAndAttendanceStatusOrderByAttendanceRecordedAtDesc(1L, AttendanceStatus.ATTENDED))
                .thenReturn(List.of(part(open, miguel), part(secret, miguel)));
        CommunityRound round = new CommunityRound();
        round.setId(7L);
        round.setTeamScoreA(5);
        round.setTeamScoreB(3);
        when(rounds.findBySourceSessionId(10L)).thenReturn(Optional.of(round));
        CommunityRoundEntry entry = new CommunityRoundEntry();
        entry.setProfile(miguel);
        entry.setTeam("A");
        entry.setResult(CommunityMatchResult.WIN);
        when(entries.findByRoundIdOrderByIdAsc(7L)).thenReturn(List.of(entry));

        var forRui = service.games("miguel", "rui");
        assertEquals(1, forRui.played().size(), "a private game never shows to someone who was not there");
        var game = forRui.played().get(0);
        assertEquals(5, game.scoreA());
        assertEquals("A", game.team());
        assertEquals("WIN", game.result());

        assertEquals(2, service.games("miguel", "miguel").played().size(), "your own list has everything");
    }

    @Test
    void unmarkedAttendanceCountsButGamesThatDidNotHappenDoNot() {
        Session real = session(30L, false, Instant.now().minusSeconds(86400));
        real.setOutcome(null);
        real.setMinParticipants(2);
        Session lonely = session(31L, false, Instant.now().minusSeconds(86400));
        lonely.setOutcome(null);
        Session called = session(32L, false, Instant.now().minusSeconds(86400));
        called.setOutcome(com.example.desporto24.enumeration.SessionOutcome.NOT_OCCURRED);
        SessionParticipant me = part(real, miguel);
        me.setState(ParticipantState.ACTIVE);
        me.setAttendanceStatus(AttendanceStatus.PENDING);
        SessionParticipant friend = part(real, rui);
        friend.setState(ParticipantState.ACTIVE);
        friend.setAttendanceStatus(AttendanceStatus.PENDING);
        when(participants.findByProfileIdAndStateOrderByJoinedAtAsc(1L, ParticipantState.ACTIVE))
                .thenReturn(List.of(me, part(lonely, miguel), part(called, miguel)));
        when(participants.findBySessionIdAndStateOrderByJoinedAtAsc(30L, ParticipantState.ACTIVE)).thenReturn(List.of(me, friend));
        when(participants.findBySessionIdAndStateOrderByJoinedAtAsc(31L, ParticipantState.ACTIVE)).thenReturn(List.of(part(lonely, miguel)));
        var played = service.games("miguel", "miguel").played();
        assertEquals(List.of(30L), played.stream().map(ProfileGamesService.GameRow::sessionId).toList());
    }

    @Test
    void upcomingGamesAndTheProfileSwitch() {
        Session next = session(20L, false, Instant.now().plusSeconds(86400));
        when(participants.findByProfileIdAndStateOrderByJoinedAtAsc(1L, ParticipantState.ACTIVE)).thenReturn(List.of(part(next, miguel)));
        assertEquals(1, service.games("miguel", "rui").upcoming().size());
        miguel.setShowGamesOnProfile(false);
        var hidden = service.games("miguel", "rui");
        assertTrue(hidden.hidden());
        assertTrue(hidden.upcoming().isEmpty());
        assertEquals(1, service.games("miguel", "miguel").upcoming().size(), "you still see your own games");
    }

    @Test
    void gamesAtTheTestVenueNeverCountOnAProfile() {
        Session real = session(40L, false, Instant.now().minusSeconds(86400));
        Session test = session(41L, false, Instant.now().minusSeconds(86400));
        com.example.desporto24.model.venue.Venue testVenue = new com.example.desporto24.model.venue.Venue();
        testVenue.setId(7104L);
        test.setVenue(testVenue);
        when(participants.findByProfileIdAndAttendanceStatusOrderByAttendanceRecordedAtDesc(1L, AttendanceStatus.ATTENDED))
                .thenReturn(List.of(part(real, miguel), part(test, miguel)));
        var played = service.games("miguel", "miguel").played();
        assertEquals(List.of(40L), played.stream().map(ProfileGamesService.GameRow::sessionId).toList());
    }
}
