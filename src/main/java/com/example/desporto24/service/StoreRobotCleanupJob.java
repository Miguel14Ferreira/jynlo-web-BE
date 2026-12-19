package com.example.desporto24.service;

import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Deletes the accounts Google Play's automated test devices create (marked review_account) with the same
 * process as a person deleting their own account. Runs every night for robots older than {@link #MIN_AGE};
 * a row in store_robot_purge_request asks for one immediate pass over all of them.
 * Only review_account rows are touched: our own test accounts and the Apple demo account are never marked.
 */
@Component
@org.springframework.context.annotation.Lazy(false)
@RequiredArgsConstructor
public class StoreRobotCleanupJob {
    private static final Logger log = LoggerFactory.getLogger(StoreRobotCleanupJob.class);
    static final Duration MIN_AGE = Duration.ofDays(7);
    static final int BATCH = 200;

    private final JdbcTemplate jdbc;
    private final AccountDeletionService deletion;

    /** Shortly after start: honours a pending one-time request to remove every robot now. */
    @Scheduled(initialDelayString = "${jynlo.robots.purge-initial-delay-ms:120000}", fixedDelay = Long.MAX_VALUE)
    public void purgeIfRequested() {
        Integer pending;
        try {
            pending = jdbc.queryForObject("select count(*) from desporto24.store_robot_purge_request", Integer.class);
        } catch (org.springframework.dao.DataAccessException missingTable) {
            return;
        }
        if (pending == null || pending == 0) return;
        int deleted = deleteRobotsJoinedBefore(Instant.now());
        jdbc.update("delete from desporto24.store_robot_purge_request");
        log.info("JYNLO_STORE_ROBOTS_PURGED all deleted={}", deleted);
    }

    /** Every night at 04:17 Lisbon time: robots older than a week. */
    @Scheduled(cron = "0 17 4 * * *", zone = "Europe/Lisbon")
    public void nightly() {
        int deleted;
        try {
            deleted = deleteRobotsJoinedBefore(Instant.now().minus(MIN_AGE));
        } catch (org.springframework.dao.DataAccessException failed) {
            log.warn("JYNLO_STORE_ROBOT_CLEANUP_FAILED");
            return;
        }
        if (deleted > 0) log.info("JYNLO_STORE_ROBOTS_PURGED nightly deleted={}", deleted);
    }

    int deleteRobotsJoinedBefore(Instant cutoff) {
        List<String> usernames = jdbc.queryForList(
                "select username from desporto24.profile"
                        + " where review_account = true"
                        + " and username not like 'deleted-%'"
                        + " and (email is null or lower(email) not like '%@deleted.invalid')"
                        + " and join_date < ?"
                        + " order by join_date limit " + BATCH,
                String.class, Timestamp.from(cutoff));
        int deleted = 0;
        for (String username : usernames) {
            try {
                deletion.deleteMyAccount(username);
                deleted++;
            } catch (RuntimeException failed) {
                // One account that cannot be removed (e.g. owns a community) must not stop the rest.
                log.warn("JYNLO_STORE_ROBOT_DELETE_FAILED reason={}", failed.getClass().getSimpleName());
            }
        }
        return deleted;
    }
}
