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
    private final CommunityManagementService communities;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private SportsTeamDeletionService teamDeletion;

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
        int teams = deleteRobotTeams();
        jdbc.update("delete from desporto24.store_robot_purge_request");
        log.info("JYNLO_STORE_ROBOTS_PURGED all deleted={} teams={}", deleted, teams);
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
        int teams = 0;
        try { teams = deleteRobotTeams(); } catch (RuntimeException e) { log.warn("JYNLO_STORE_ROBOT_TEAMS_FAILED"); }
        if (deleted > 0 || teams > 0) log.info("JYNLO_STORE_ROBOTS_PURGED nightly deleted={} teams={}", deleted, teams);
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
                if (!deleteRobotOnlyCommunities(username)) continue;
                deletion.deleteMyAccount(username);
                deleted++;
            } catch (RuntimeException failed) {
                // One account that cannot be removed (e.g. owns a community) must not stop the rest.
                log.warn("JYNLO_STORE_ROBOT_DELETE_FAILED reason={}", failed.getClass().getSimpleName());
            }
        }
        return deleted;
    }

    /** Teams created by robots (also after the robot account itself was deleted, as its row keeps the robot mark). */
    int deleteRobotTeams() {
        if (teamDeletion == null) return 0;
        List<Long> ids = jdbc.queryForList(
                "select t.id from desporto24.sports_team t join desporto24.profile p on p.id = t.owner_profile_id"
                        + " where p.review_account = true order by t.id limit 500", Long.class);
        int deleted = 0;
        for (Long id : ids) {
            try {
                if (teamDeletion.deleteRobotTeam(id)) deleted++;
                else log.warn("JYNLO_STORE_ROBOT_TEAM_KEPT teamId={}", id);
            } catch (RuntimeException failed) {
                log.warn("JYNLO_STORE_ROBOT_TEAM_FAILED teamId={} reason={}", id, failed.getClass().getSimpleName());
            }
        }
        return deleted;
    }

    /**
     * A robot that created communities cannot be deleted until they are gone. Removes those it owns when
     * nobody real is a member (every other member is also a robot). Returns false, keeping the robot, when
     * one of its communities has a real member: that one is left alone and logged for a person to decide.
     */
    boolean deleteRobotOnlyCommunities(String username) {
        List<java.util.Map<String, Object>> owned = jdbc.queryForList(
                "select c.id, c.name,"
                        + " (select count(*) from desporto24.community_member m"
                        + "   join desporto24.profile p on p.id = m.profile_id"
                        + "  where m.community_id = c.id and p.id <> c.owner_profile_id and p.review_account = false) as real_members"
                        + " from desporto24.community c join desporto24.profile o on o.id = c.owner_profile_id"
                        + " where lower(o.username) = lower(?)", username);
        boolean allGone = true;
        for (java.util.Map<String, Object> row : owned) {
            long id = ((Number) row.get("id")).longValue();
            long realMembers = ((Number) row.get("real_members")).longValue();
            if (realMembers > 0) {
                log.warn("JYNLO_STORE_ROBOT_COMMUNITY_HAS_REAL_MEMBERS communityId={} realMembers={}", id, realMembers);
                allGone = false;
                continue;
            }
            communities.deleteCommunity(id, username, (String) row.get("name"));
        }
        return allGone;
    }
}
