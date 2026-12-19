package com.example.desporto24.service;

import com.example.desporto24.enumeration.NotificationType;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

/**
 * Sunday at 17:10 (Lisbon): players with a weekly streak of 2 or more who have not played this week and have no
 * game left this week get one reminder, so the streak does not end. Robots and suspended accounts are skipped.
 */
@Component
@org.springframework.context.annotation.Lazy(false)
@RequiredArgsConstructor
public class WeeklyStreakReminderJob {
    private static final Logger log = LoggerFactory.getLogger(WeeklyStreakReminderJob.class);
    static final int MIN_STREAK = 2;

    private final JdbcTemplate jdbc;
    private final ProfileActivityService activity;
    private final com.example.desporto24.repository.NotificationsRepository notifications;
    private final ObjectProvider<NotificationPreferencesService> preferences;
    private final ApplicationEventPublisher pushEvents;

    @Scheduled(cron = "0 10 17 * * SUN", zone = "Europe/Lisbon")
    public void remind() {
        List<String> candidates;
        try {
            // Played last week (so a streak can be alive) and nothing played or booked this week.
            candidates = jdbc.queryForList("""
                    select distinct p.username from desporto24.session_participant sp
                      join desporto24.session s on s.id = sp.session_id
                      join desporto24.profile p on p.id = sp.profile_id
                     where sp.state = 'ACTIVE'
                       and sp.attendance_status not in ('NO_SHOW', 'LATE_CANCELLED')
                       and p.review_account = false
                       and p.moderation_suspended_at is null
                       and s.game_date >= date_trunc('week', now() at time zone 'Europe/Lisbon') - interval '7 days'
                       and s.game_date <  date_trunc('week', now() at time zone 'Europe/Lisbon')
                       and not exists (
                         select 1 from desporto24.session_participant sp2
                           join desporto24.session s2 on s2.id = sp2.session_id
                          where sp2.profile_id = sp.profile_id and sp2.state = 'ACTIVE'
                            and s2.game_date >= date_trunc('week', now() at time zone 'Europe/Lisbon'))
                    """, String.class);
        } catch (org.springframework.dao.DataAccessException failed) {
            log.warn("JYNLO_WEEKLY_STREAK_QUERY_FAILED");
            return;
        }
        int sent = 0;
        for (String username : candidates) {
            try {
                var stats = activity.activity(username);
                if (stats.playedThisWeek() || stats.weeklyStreak() < MIN_STREAK) continue;
                if (send(username, stats.weeklyStreak())) sent++;
            } catch (RuntimeException failed) {
                log.warn("JYNLO_WEEKLY_STREAK_REMINDER_FAILED reason={}", failed.getClass().getSimpleName());
            }
        }
        log.info("JYNLO_WEEKLY_STREAK_REMINDERS sent={} candidates={}", sent, candidates.size());
    }

    boolean send(String username, int streak) {
        var n = new com.example.desporto24.register.Notifications.Notifications();
        n.setUsername(username);
        n.setSubject("🔥 " + streak + " semanas seguidas");
        n.setMessage("Ainda não jogaste esta semana. Encontra um jogo hoje para não perderes a tua sequência.");
        n.setGreeting("");
        n.setSignature("");
        n.setCreatedAt(Instant.now().toString());
        n.setFriendRequest(false);
        n.setUpdateProfile(false);
        n.setSessionInvite(false);
        n.setNormalMessage(false);
        n.setToken(null);
        n.setType(NotificationType.WEEKLY_STREAK);
        n.setRead(false);
        NotificationPreferencesService prefs = preferences.getIfAvailable();
        if (prefs != null && !prefs.allowsInApp(username, n)) return false;
        var saved = notifications.save(n);
        if (saved != null && saved.getId() != null) {
            pushEvents.publishEvent(new MobilePushDeliveryService.StoredNotification(
                    saved.getUsername(), saved.getId(), NotificationPreferencesService.category(saved),
                    null, null, null, true));
        }
        return true;
    }
}
