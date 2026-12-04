package com.example.desporto24.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;

/**
 * Admin-only aggregate view of the guest → account funnel. Counts only: no names, receipts or contacts.
 * A "guest" is identified by the roster player they picked (community_player_id) or, for a new name,
 * by organiser + normalised name, so the same person at several games of the same organiser counts once.
 */
@Service
@RequiredArgsConstructor
public class AdminGuestFunnelService {
    private final JdbcTemplate jdbc;

    public record GuestFunnel(int days, long requests, long confirmed, long distinctGuests,
                              long guestsWithTwoOrMoreGames, long guestsWithThreeOrMoreGames,
                              long linkedSeats, long guestsWhoCreatedAccount, long rosterPlayersWithAccount,
                              long sessionsWithGuests, long organisersWithGuests,
                              long fromRosterPick, long fromNewName) {}

    private static final String GUESTS = """
            WITH g AS (
              SELECT g.status, g.linked_profile_id, g.community_player_id, g.session_id, s.perfil_id,
                     CASE WHEN g.community_player_id IS NOT NULL THEN 'p' || g.community_player_id
                          ELSE 'n' || s.perfil_id || ':' || g.normalized_name END AS guest_key
                FROM desporto24.session_guest_request g
                JOIN desporto24.session s ON s.id = g.session_id
               WHERE g.created_at >= ?
            )
            """;

    @Transactional(readOnly = true)
    public GuestFunnel funnel(int days) {
        int window = Math.max(7, Math.min(days, 365));
        Timestamp since = Timestamp.from(Instant.now().minus(window, ChronoUnit.DAYS));
        Map<String, Object> r = jdbc.queryForMap(GUESTS + """
                SELECT COUNT(*) AS requests,
                       COUNT(*) FILTER (WHERE status IN ('APPROVED','LINKED')) AS confirmed,
                       COUNT(DISTINCT guest_key) FILTER (WHERE status IN ('APPROVED','LINKED')) AS distinct_guests,
                       COUNT(*) FILTER (WHERE status = 'LINKED') AS linked_seats,
                       COUNT(DISTINCT linked_profile_id) AS linked_people,
                       COUNT(DISTINCT session_id) FILTER (WHERE status IN ('APPROVED','LINKED')) AS sessions,
                       COUNT(DISTINCT perfil_id) FILTER (WHERE status IN ('APPROVED','LINKED')) AS organisers,
                       COUNT(*) FILTER (WHERE status IN ('APPROVED','LINKED') AND community_player_id IS NOT NULL) AS roster_pick,
                       COUNT(*) FILTER (WHERE status IN ('APPROVED','LINKED') AND community_player_id IS NULL) AS new_name
                  FROM g
                """, since);
        Map<String, Object> repeat = jdbc.queryForMap(GUESTS + """
                SELECT COUNT(*) FILTER (WHERE games >= 2) AS two, COUNT(*) FILTER (WHERE games >= 3) AS three
                  FROM (SELECT guest_key, COUNT(DISTINCT session_id) AS games FROM g
                         WHERE status IN ('APPROVED','LINKED') GROUP BY guest_key) x
                """, since);
        Long rosterWithAccount = jdbc.queryForObject(GUESTS + """
                SELECT COUNT(DISTINCT g.community_player_id) FROM g
                  JOIN desporto24.community_player cp ON cp.id = g.community_player_id
                 WHERE cp.profile_id IS NOT NULL AND g.status IN ('APPROVED','LINKED')
                """, Long.class, since);
        return new GuestFunnel(window, n(r.get("requests")), n(r.get("confirmed")), n(r.get("distinct_guests")),
                n(repeat.get("two")), n(repeat.get("three")), n(r.get("linked_seats")), n(r.get("linked_people")),
                rosterWithAccount == null ? 0 : rosterWithAccount, n(r.get("sessions")), n(r.get("organisers")),
                n(r.get("roster_pick")), n(r.get("new_name")));
    }

    private static long n(Object v) { return v instanceof Number num ? num.longValue() : 0L; }
}
