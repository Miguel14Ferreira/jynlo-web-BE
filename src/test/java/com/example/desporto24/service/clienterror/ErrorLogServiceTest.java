package com.example.desporto24.service.clienterror;

import com.example.desporto24.email.EmailSender;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ErrorLogServiceTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final ErrorLogService service = new ErrorLogService(jdbc, Clock.fixed(Instant.parse("2026-12-11T10:00:00Z"), ZoneOffset.UTC));

    @Test
    void groupsRoutesWithDifferentIds() {
        assertThat(ErrorLogService.normaliseRoute("/api/venues/7104/claims?x=1")).isEqualTo("/api/venues/{id}/claims");
        assertThat(ErrorLogService.fingerprint("web", "Falhou o jogo 12", "at a (x.js:10)", ""))
                .isEqualTo(ErrorLogService.fingerprint("web", "Falhou o jogo 99", "at a (x.js:44)", ""));
        assertThat(ErrorLogService.fingerprint("server", "NPE", "", "/a"))
                .isNotEqualTo(ErrorLogService.fingerprint("server", "NPE", "", "/b"));
    }

    @Test
    void countsAgainWhenSeenBeforeAndInsertsOtherwise() {
        when(jdbc.update(anyString(), any(Object[].class)))
                .thenAnswer(inv -> ((String) inv.getArgument(0)).contains("UPDATE desporto24.error_report SET occurrences") ? 1 : 0);
        service.record("web", "1.0", "/menu/feed", "Boom", "", false);
        verify(jdbc, never()).update(contains("INSERT"), any(Object[].class));

        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(0);
        when(jdbc.queryForObject(anyString(), eq(Long.class))).thenReturn(3L);
        service.record("web", "1.0", "/menu/feed", "Novo", "", false);
        verify(jdbc).update(contains("INSERT"), any(Object[].class));
    }

    @Test
    void neverThrowsWhenTheDatabaseFails() {
        when(jdbc.update(anyString(), any(Object[].class))).thenThrow(new RuntimeException("down"));
        service.record("android", "1.6.55", "/x", "Boom", "", true);
        service.recordServer(new IllegalStateException("x"), "/api/a/1");
    }

    @Test
    @SuppressWarnings("unchecked")
    void emailsTheTeamOnlyWhenThereAreErrors() {
        EmailSender emails = mock(EmailSender.class);
        service.setEmails(emails);
        when(jdbc.query(anyString(), any(RowMapper.class), any(), any())).thenReturn(List.of());
        service.dailyDigest();
        verify(emails, never()).send(anyString(), anyString(), anyString());

        when(jdbc.query(anyString(), any(RowMapper.class), any(), any())).thenReturn(List.of(
                new ErrorLogService.ErrorItem(1, "server", null, "/api/x/{id}", "IllegalStateException: <b>", "", true, 7,
                        Instant.now(), Instant.now(), null)));
        service.dailyDigest();
        verify(emails).send(eq(ErrorLogService.TEAM_INBOX), contains("1 erro(s)"), contains("&lt;b&gt;"));
    }
}
