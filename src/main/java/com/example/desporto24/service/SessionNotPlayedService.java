package com.example.desporto24.service;

import com.example.desporto24.enumeration.SessionStatus;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/**
 * "O jogo não se realizou": the organiser takes a past game that never happened out of the
 * lists. Only before a result is recorded for it, and without notifying anyone (it is over).
 */
@Service
public class SessionNotPlayedService {
    private final JdbcTemplate jdbc;

    /** In-app payments go back to the players, as when a game is cancelled. Optional in tests. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private org.springframework.beans.factory.ObjectProvider<com.example.desporto24.service.payment.OnlinePaymentService> onlinePayments;

    public SessionNotPlayedService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void markNotPlayed(long sessionId, String username) {
        List<java.util.Map<String, Object>> rows = jdbc.queryForList("""
                select s.status, s.game_date, p.username as creator
                  from session s left join profile p on p.id = s.perfil_id
                 where s.id = ? for update of s
                """, sessionId);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        var row = rows.get(0);
        String creator = (String) row.get("creator");
        if (creator == null || !creator.equalsIgnoreCase(username)) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        String status = String.valueOf(row.get("status"));
        if (SessionStatus.CANCELLED.name().equals(status)) return;
        java.sql.Timestamp when = (java.sql.Timestamp) row.get("game_date");
        if (when == null || when.toInstant().isAfter(java.time.Instant.now()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Use cancel for games that have not happened yet");
        Integer recorded = jdbc.queryForObject("select count(*) from community_round where source_session_id = ?",
                Integer.class, sessionId);
        if (recorded != null && recorded > 0)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A result is already recorded for this game");
        jdbc.update("update session set status = ?, updated_at = now() where id = ?", SessionStatus.CANCELLED.name(), sessionId);
        // The game did not happen: give back what was paid in the app, after this is saved, never blocking it.
        var payments = onlinePayments == null ? null : onlinePayments.getIfAvailable();
        if (payments != null) com.example.desporto24.service.payment.AfterCommit.run(() -> {
            try { payments.refundCancelledSession(sessionId); }
            catch (RuntimeException e) { org.slf4j.LoggerFactory.getLogger(SessionNotPlayedService.class)
                    .warn("Refunds for not-played session {} failed: {}", sessionId, e.getMessage()); }
        });
    }
}
