package com.example.desporto24.configuration;

import com.example.desporto24.repository.NotificationsRepository;
import com.example.desporto24.service.InboxSummaryService;
import com.example.desporto24.service.MyLeagueService;
import com.example.desporto24.service.SessionPaymentService;
import com.example.desporto24.service.SocialFeedService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

/**
 * Right after a deploy the first requests took 2–6 s (cold queries, JIT, caches). Once started, run the
 * read-only work the app does when it opens, for one administrator account, so real people get a warm server.
 * Nothing is written and nothing is sent: only the same reads an app open does.
 */
@Slf4j
@Component
public class StartupWarmUp {
    private final ObjectProvider<JdbcTemplate> jdbc;
    private final ObjectProvider<InboxSummaryService> inbox;
    private final ObjectProvider<MyLeagueService> league;
    private final ObjectProvider<SessionPaymentService> payments;
    private final ObjectProvider<SocialFeedService> feed;
    private final ObjectProvider<NotificationsRepository> notifications;
    @Value("${jynlo.warmup.enabled:true}")
    boolean enabled = true;

    public StartupWarmUp(ObjectProvider<JdbcTemplate> jdbc, ObjectProvider<InboxSummaryService> inbox,
                         ObjectProvider<MyLeagueService> league, ObjectProvider<SessionPaymentService> payments,
                         ObjectProvider<SocialFeedService> feed, ObjectProvider<NotificationsRepository> notifications) {
        this.jdbc = jdbc;
        this.inbox = inbox;
        this.league = league;
        this.payments = payments;
        this.feed = feed;
        this.notifications = notifications;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        if (!enabled) return;
        Thread worker = new Thread(this::warmUp, "jynlo-warmup");
        worker.setDaemon(true);
        worker.start();
    }

    void warmUp() {
        String user = warmUser();
        if (user == null) return;
        long started = System.currentTimeMillis();
        int ok = 0;
        // Twice: the second pass runs on compiled code and filled caches, which is what the first visitor gets.
        for (int pass = 0; pass < 2; pass++) {
            ok += run(() -> inbox.ifAvailable(s -> s.unreadTotal(user)));
            ok += run(() -> league.ifAvailable(s -> s.myLeague(user)));
            ok += run(() -> payments.ifAvailable(s -> s.dueFor(user, Instant.now())));
            ok += run(() -> feed.ifAvailable(s -> s.feed(user)));
            ok += run(() -> notifications.ifAvailable(r -> r.findByUsername(user)));
        }
        log.info("JYNLO_WARMUP done steps={} ms={}", ok, System.currentTimeMillis() - started);
    }

    String warmUser() {
        JdbcTemplate db = jdbc.getIfAvailable();
        if (db == null) return null;
        try {
            List<String> users = db.queryForList(
                    "select username from desporto24.profile where role in ('ROLE_SUPER_ADMIN','ROLE_ADMIN')"
                            + " and coalesce(enabled, true) order by id limit 1", String.class);
            return users.isEmpty() ? null : users.get(0);
        } catch (RuntimeException failed) {
            log.info("JYNLO_WARMUP skipped: {}", failed.getClass().getSimpleName());
            return null;
        }
    }

    private static int run(Runnable step) {
        try {
            step.run();
            return 1;
        } catch (RuntimeException ignored) {
            // A warm-up step must never affect the server.
            return 0;
        }
    }
}
