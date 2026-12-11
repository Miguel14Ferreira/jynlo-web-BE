package com.example.desporto24.service.spotfill;

import com.example.desporto24.enumeration.ParticipantState;
import com.example.desporto24.enumeration.SessionAudience;
import com.example.desporto24.enumeration.SessionStatus;
import com.example.desporto24.model.Profile;
import com.example.desporto24.model.Session;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.SessionRepository;
import com.example.desporto24.repository.session.SessionParticipantRepository;
import com.example.desporto24.repository.session.SessionWaitlistRepository;
import com.example.desporto24.service.SessionNotificationService;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SpotFillServiceTest {
    private final Instant now = Instant.parse("2026-12-11T12:00:00Z");
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final SessionParticipantRepository participants = mock(SessionParticipantRepository.class);
    private final SpotFillService service = new SpotFillService(jdbc, mock(SessionRepository.class), participants,
            mock(SessionWaitlistRepository.class), mock(ProfileRepository.class), mock(SessionNotificationService.class),
            mock(PlatformTransactionManager.class), "on");
    { service.clock = Clock.fixed(now, ZoneOffset.UTC); }

    private Session game(Duration fromNow) {
        Session s = new Session();
        s.setId(9L); s.setStatus(SessionStatus.OPEN); s.setGameDate(Date.from(now.plus(fromNow)));
        s.setMaxParticipants(4); s.setSport("Padel"); s.setCity("Porto"); s.setAudience(SessionAudience.PUBLIC);
        Profile org = new Profile(); org.setId(1L); org.setUsername("org"); s.setProfile(org);
        return s;
    }

    @Test
    void neverWithinOneHourOfTheStartNorMoreThanAWeekAhead() {
        assertThat(SpotFillService.eligible(game(Duration.ofMinutes(50)), now)).isFalse();
        assertThat(SpotFillService.eligible(game(Duration.ofHours(3)), now)).isTrue();
        assertThat(SpotFillService.eligible(game(Duration.ofDays(8)), now)).isFalse();
    }

    @Test
    void privateOrPasswordGamesOnlyAskTheOrganisersCircle() {
        Session s = game(Duration.ofHours(5));
        assertThat(SpotFillService.publicGame(s)).isTrue();
        s.setPrivateGame(true);
        assertThat(SpotFillService.publicGame(s)).isFalse();
        Session p = game(Duration.ofHours(5)); p.setPasswordHash("x");
        assertThat(SpotFillService.publicGame(p)).isFalse();
    }

    @Test
    void startsLookingOnlyWhenASpotIsStillFree() {
        Session s = game(Duration.ofHours(5));
        when(participants.countBySessionIdAndState(9L, ParticipantState.ACTIVE)).thenReturn(4L);
        assertThat(service.onPlayerLeft(s)).isFalse();
        when(participants.countBySessionIdAndState(9L, ParticipantState.ACTIVE)).thenReturn(3L);
        when(jdbc.update(contains("INSERT INTO desporto24.session_spot_search"), any(Object[].class))).thenReturn(1);
        assertThat(service.onPlayerLeft(s)).isTrue();
    }

    @Test
    void textSaysHowManyAreMissingAndThatTheFirstGetsIt() {
        String[] text = service.text(game(Duration.ofHours(5)), 2, now);
        assertThat(text[0]).isEqualTo("Faltam 2 no jogo de padel");
        assertThat(text[1]).startsWith("Padel em Porto, ").endsWith("O primeiro a entrar fica com o lugar.");
    }
}
