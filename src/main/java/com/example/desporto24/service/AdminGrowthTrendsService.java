package com.example.desporto24.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Eight calendar weeks of actual creation events (UTC, Monday through Sunday).
 * Three grouped SQL queries only; missing weeks are explicitly reported as zero.
 * No private user details leave the database.
 */
@Service
@RequiredArgsConstructor
public class AdminGrowthTrendsService {
    public static final int WEEKS = 8;
    private final JdbcTemplate jdbc;

    @Transactional(readOnly = true)
    public GrowthTrends trends() {
        Instant now = Instant.now();
        LocalDate thisMonday = now.atZone(ZoneOffset.UTC).toLocalDate()
                .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate firstMonday = thisMonday.minusWeeks(WEEKS - 1L);
        Instant since = firstMonday.atStartOfDay(ZoneOffset.UTC).toInstant();

        Map<LocalDate, Long> registered = readWeekly("""
                SELECT date_trunc('week', join_date)::date AS week_start, COUNT(*) AS total
                FROM desporto24.profile
                WHERE join_date >= ? AND join_date <= ?
                  AND NOT review_account
                  AND (email IS NULL OR lower(email) NOT LIKE '%@deleted.invalid')
                GROUP BY 1
                """, since, now);
        Map<LocalDate, Long> sessions = readWeekly("""
                SELECT date_trunc('week', created_at)::date AS week_start, COUNT(*) AS total
                FROM desporto24.session
                WHERE created_at >= ? AND created_at <= ?
                GROUP BY 1
                """, since, now);
        Map<LocalDate, Long> communities = readWeekly("""
                SELECT date_trunc('week', created_at)::date AS week_start, COUNT(*) AS total
                FROM desporto24.community
                WHERE created_at >= ? AND created_at <= ?
                GROUP BY 1
                """, since, now);

        List<WeeklyActivity> use = activity().weeks();
        List<WeeklyGrowth> weeks = new ArrayList<>(WEEKS);
        for (int i = 0; i < WEEKS; i++) {
            LocalDate monday = firstMonday.plusWeeks(i);
            WeeklyActivity a = use.get(i);
            weeks.add(new WeeklyGrowth(monday,
                    registered.getOrDefault(monday, 0L),
                    sessions.getOrDefault(monday, 0L),
                    communities.getOrDefault(monday, 0L),
                    a.gamesPlayed(), a.playersInGames(), a.linkConfirmations(), a.bookingRequests()));
        }
        return new GrowthTrends(now, "UTC", "CREATED_PER_WEEK", List.copyOf(weeks));
    }

    /**
     * Is the Jynlo being used, week by week (UTC, Monday to Sunday): games that took place, people in them
     * (accounts and confirmed guests), confirmations through invitation links and court booking requests.
     * Counts only, from data the platform already keeps; nothing about who did what.
     */
    @Transactional(readOnly = true)
    public ActivityTrends activity() {
        Instant now = Instant.now();
        LocalDate thisMonday = now.atZone(ZoneOffset.UTC).toLocalDate()
                .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate firstMonday = thisMonday.minusWeeks(WEEKS - 1L);
        Instant since = firstMonday.atStartOfDay(ZoneOffset.UTC).toInstant();
        Map<LocalDate, Long> games = readWeekly("""
                SELECT date_trunc('week', game_date)::date AS week_start, COUNT(*) AS total
                FROM desporto24.session
                WHERE game_date >= ? AND game_date <= ? AND status <> 'CANCELLED'
                GROUP BY 1
                """, since, now);
        Map<LocalDate, Long> accounts = readWeekly("""
                SELECT date_trunc('week', s.game_date)::date AS week_start, COUNT(DISTINCT sp.profile_id) AS total
                FROM desporto24.session_participant sp JOIN desporto24.session s ON s.id = sp.session_id
                WHERE s.game_date >= ? AND s.game_date <= ? AND s.status <> 'CANCELLED'
                GROUP BY 1
                """, since, now);
        Map<LocalDate, Long> guests = readWeekly("""
                SELECT date_trunc('week', s.game_date)::date AS week_start, COUNT(*) AS total
                FROM desporto24.session_guest_request g JOIN desporto24.session s ON s.id = g.session_id
                WHERE s.game_date >= ? AND s.game_date <= ? AND s.status <> 'CANCELLED' AND g.status IN ('APPROVED', 'LINKED')
                GROUP BY 1
                """, since, now);
        Map<LocalDate, Long> linkConfirmations = readWeekly("""
                SELECT date_trunc('week', created_at)::date AS week_start, COUNT(*) AS total
                FROM desporto24.session_guest_request
                WHERE created_at >= ? AND created_at <= ?
                GROUP BY 1
                """, since, now);
        Map<LocalDate, Long> bookings = readWeekly("""
                SELECT date_trunc('week', created_at)::date AS week_start, COUNT(*) AS total
                FROM desporto24.venue_booking_request
                WHERE created_at >= ? AND created_at <= ?
                GROUP BY 1
                """, since, now);
        List<WeeklyActivity> weeks = new ArrayList<>(WEEKS);
        for (int i = 0; i < WEEKS; i++) {
            LocalDate monday = firstMonday.plusWeeks(i);
            weeks.add(new WeeklyActivity(monday, games.getOrDefault(monday, 0L),
                    accounts.getOrDefault(monday, 0L) + guests.getOrDefault(monday, 0L),
                    linkConfirmations.getOrDefault(monday, 0L), bookings.getOrDefault(monday, 0L)));
        }
        return new ActivityTrends(now, "UTC", List.copyOf(weeks));
    }

    public record WeeklyActivity(LocalDate weekStart, long gamesPlayed, long playersInGames,
                                 long linkConfirmations, long bookingRequests) {}
    public record ActivityTrends(Instant generatedAt, String timezone, List<WeeklyActivity> weeks) {}

    private Map<LocalDate, Long> readWeekly(String sql, Instant since, Instant now) {
        Map<LocalDate, Long> results = new HashMap<>();
        jdbc.query(sql, rs -> {
            LocalDate week = rs.getDate("week_start").toLocalDate();
            results.put(week, rs.getLong("total"));
        }, Timestamp.from(since), Timestamp.from(now));
        return results;
    }

    public record WeeklyGrowth(LocalDate weekStart, long users, long sessions, long communities,
                               long gamesPlayed, long playersInGames, long linkConfirmations, long bookingRequests) {}

    public record GrowthTrends(Instant generatedAt, String timezone, String metric,
                               List<WeeklyGrowth> weeks) {}
}
