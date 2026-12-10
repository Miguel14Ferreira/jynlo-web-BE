package com.example.desporto24.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * "Sugestões para ti": everyone worth adding, each with the strongest reason, like Instagram's list.
 * Reasons, strongest first: played a game together, share a community, friend of a friend, followed by people
 * you follow, plays the same sport near you. Only facts the viewer could already see are used as reasons;
 * "near you" never names the other person's town. Excludes you, friends, people who already sent you a
 * request, blocks either way, suspended or disabled accounts, people you dismissed and QA accounts.
 */
@Service
public class PeopleSuggestionsService {

    public enum Reason { PLAYED_TOGETHER, COMMUNITY, MUTUAL_FRIEND, FOLLOWED_BY, NEARBY_SPORT, NEW_ON_JYNLO, SUGGESTED }

    public record Suggestion(String username, String fullName, String nickname, String profilePicUrl,
                             Reason reason, String detail, int count, boolean requestSent) {}

    static final int MAX = 50;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM").withZone(ZoneId.of("Europe/Lisbon"));

    private final JdbcTemplate jdbc;
    private final PeopleYouMayKnowService followedBy;

    public PeopleSuggestionsService(JdbcTemplate jdbc, PeopleYouMayKnowService followedBy) {
        this.jdbc = jdbc;
        this.followedBy = followedBy;
    }

    /** One candidate's best reason so far. */
    static final class Pick {
        final long id; Reason reason; String detail; int count; int score;
        Pick(long id) { this.id = id; }
        void offer(Reason r, String d, int n, int s) {
            if (s > score) { reason = r; detail = d; count = n; score = s; }
        }
    }

    static int score(Reason reason, int count) {
        int n = Math.max(1, Math.min(count, 20));
        return switch (reason) {
            case PLAYED_TOGETHER -> 1000 + n * 20;
            case COMMUNITY -> 600 + n * 10;
            case MUTUAL_FRIEND -> 400 + n * 15;
            case FOLLOWED_BY -> 300 + n * 10;
            case NEARBY_SPORT -> 100;
            case NEW_ON_JYNLO -> 20;
            case SUGGESTED -> 10;
        };
    }

    public List<Suggestion> suggestions(String viewer, int limit) {
        int size = Math.max(1, Math.min(limit, MAX));
        List<Map<String, Object>> meRows = jdbc.queryForList(
                "select id, username, location, favorite_sports from profile where lower(username) = lower(?)", viewer);
        if (meRows.isEmpty()) return List.of();
        Map<String, Object> me = meRows.get(0);
        long meId = ((Number) me.get("id")).longValue();
        String myName = (String) me.get("username");
        Map<Long, Pick> picks = new HashMap<>();

        jdbc.query("""
                select p2.profile_id, count(distinct s.id), max(s.game_date)
                  from session_participant p1
                  join session_participant p2 on p2.session_id = p1.session_id and p2.profile_id <> p1.profile_id
                  join session s on s.id = p1.session_id
                 where p1.profile_id = ? and p1.state = 'ACTIVE' and p2.state = 'ACTIVE'
                   and s.game_date < now() and coalesce(s.status, 'OPEN') <> 'CANCELLED'
                 group by p2.profile_id
                """, rs -> {
            java.sql.Timestamp last = rs.getTimestamp(3);
            int n = rs.getInt(2);
            pick(picks, rs.getLong(1)).offer(Reason.PLAYED_TOGETHER,
                    last == null ? null : DAY.format(last.toInstant()), n, score(Reason.PLAYED_TOGETHER, n));
        }, meId);

        jdbc.query("""
                with mine as (
                  select community_id as id from community_member where profile_id = ?
                  union select id from community where owner_profile_id = ?),
                others as (
                  select m.community_id, m.profile_id from community_member m join mine on mine.id = m.community_id
                  union select c.id, c.owner_profile_id from community c join mine on mine.id = c.id)
                select o.profile_id, count(distinct o.community_id), min(c.name)
                  from others o join community c on c.id = o.community_id
                 where o.profile_id <> ?
                 group by o.profile_id
                """, rs -> {
            int n = rs.getInt(2);
            pick(picks, rs.getLong(1)).offer(Reason.COMMUNITY, rs.getString(3), n, score(Reason.COMMUNITY, n));
        }, meId, meId, meId);

        jdbc.query("""
                with mine as (
                  select case when f.profile1 = ? then f.profile2 else f.profile1 end as id
                    from friend f where f.profile1 = ? or f.profile2 = ?)
                select case when f.profile1 = mine.id then f.profile2 else f.profile1 end as other,
                       count(distinct mine.id), min(p.username)
                  from friend f
                  join mine on mine.id in (f.profile1, f.profile2)
                  join profile p on p.id = mine.id
                 group by 1
                """, rs -> {
            int n = rs.getInt(2);
            pick(picks, rs.getLong(1)).offer(Reason.MUTUAL_FRIEND, rs.getString(3), n, score(Reason.MUTUAL_FRIEND, n));
        }, meId, meId, meId);

        try {
            for (PeopleYouMayKnowService.Suggestion s : followedBy.suggestions(myName, 20)) {
                Long id = idOf(s.username());
                if (id == null) continue;
                String first = s.followedBy().isEmpty() ? null : s.followedBy().get(0);
                pick(picks, id).offer(Reason.FOLLOWED_BY, first, s.followedByCount(), score(Reason.FOLLOWED_BY, s.followedByCount()));
            }
        } catch (RuntimeException ignored) {
            // The other reasons are enough on their own.
        }

        String myTown = normalise((String) me.get("location"));
        Set<String> mySports = sports((String) me.get("favorite_sports"));
        if (!myTown.isEmpty() && !mySports.isEmpty()) {
            jdbc.query("""
                    select id, favorite_sports from profile
                     where id <> ? and lower(trim(location)) = ? and not coalesce(is_private_profile, false)
                     order by id desc limit 200
                    """, rs -> {
                String shared = firstShared(mySports, (String) rs.getString(2));
                if (shared != null) pick(picks, rs.getLong(1)).offer(Reason.NEARBY_SPORT, shared, 1, score(Reason.NEARBY_SPORT, 1));
            }, meId, myTown);
        }

        // Few connections yet: fill the list with other people on Jynlo, newest first, like the feed card does.
        jdbc.query("""
                select id, join_date from profile
                 where id <> ? and coalesce(enabled, true) and moderation_suspended_at is null
                 order by id desc limit 60
                """, rs -> {
            java.sql.Timestamp joined = rs.getTimestamp(2);
            boolean recent = joined != null && joined.toInstant().isAfter(java.time.Instant.now().minus(java.time.Duration.ofDays(30)));
            Reason reason = recent ? Reason.NEW_ON_JYNLO : Reason.SUGGESTED;
            pick(picks, rs.getLong(1)).offer(reason, null, 1, score(reason, 1));
        }, meId);

        picks.remove(meId);
        if (picks.isEmpty()) return List.of();
        Set<Long> excluded = excluded(meId, myName);
        List<Pick> ranked = picks.values().stream()
                .filter(p -> p.reason != null && !excluded.contains(p.id))
                .sorted(Comparator.comparingInt((Pick p) -> -p.score).thenComparingLong(p -> -p.id))
                .limit(size * 2L)
                .toList();
        if (ranked.isEmpty()) return List.of();

        Map<Long, Map<String, Object>> profiles = new HashMap<>();
        String in = String.join(",", Collections.nCopies(ranked.size(), "?"));
        jdbc.queryForList("select id, username, full_name, nickname, profile_pic_url from profile where id in (" + in + ")"
                        + " and moderation_suspended_at is null and coalesce(enabled, true)",
                ranked.stream().map(p -> p.id).toArray())
                .forEach(row -> profiles.put(((Number) row.get("id")).longValue(), row));
        // Waiting for a private profile to accept my follow request.
        Set<String> sent = new HashSet<>(jdbc.queryForList("""
                select lower(p.username) from profile_follow_request r join profile p on p.id = r.target_id
                 where r.requester_id = ?
                """, String.class, meId));

        List<Suggestion> out = new ArrayList<>();
        for (Pick p : ranked) {
            Map<String, Object> row = profiles.get(p.id);
            if (row == null) continue;
            String username = (String) row.get("username");
            if (username == null || QaAccounts.isHidden(username)) continue;
            out.add(new Suggestion(username, (String) row.get("full_name"), (String) row.get("nickname"),
                    (String) row.get("profile_pic_url"), p.reason, p.detail, p.count,
                    sent.contains(username.toLowerCase(Locale.ROOT))));
            if (out.size() == size) break;
        }
        return out;
    }

    /** "Não me interessa": hides this person from the viewer's suggestions for good. */
    public void dismiss(String viewer, String username) {
        Long me = idOf(viewer);
        Long other = idOf(username);
        if (me == null || other == null || me.equals(other)) return;
        jdbc.update("""
                insert into people_suggestion_dismissal (viewer_id, dismissed_id, created_at) values (?, ?, now())
                on conflict (viewer_id, dismissed_id) do nothing
                """, me, other);
    }

    private Set<Long> excluded(long meId, String myName) {
        Set<Long> out = new HashSet<>();
        out.addAll(jdbc.queryForList("""
                select case when profile1 = ? then profile2 else profile1 end from friend where profile1 = ? or profile2 = ?
                """, Long.class, meId, meId, meId));
        out.addAll(jdbc.queryForList("""
                select case when blocker_profile_id = ? then blocked_profile_id else blocker_profile_id end
                  from user_block where blocker_profile_id = ? or blocked_profile_id = ?
                """, Long.class, meId, meId, meId));
        out.addAll(jdbc.queryForList("select dismissed_id from people_suggestion_dismissal where viewer_id = ?", Long.class, meId));
        // People I already follow are not suggestions any more.
        out.addAll(jdbc.queryForList("select following_id from profile_follow where follower_id = ?", Long.class, meId));
        out.addAll(jdbc.queryForList("""
                select p.id from friend_request r join profile p on lower(p.username) = lower(r.perfil1)
                 where lower(r.perfil2) = lower(?) and r.confirmed_at is null
                """, Long.class, myName));
        return out;
    }

    private Long idOf(String username) {
        if (username == null || username.isBlank()) return null;
        List<Long> ids = jdbc.queryForList("select id from profile where lower(username) = lower(?)", Long.class, username.trim());
        return ids.isEmpty() ? null : ids.get(0);
    }

    private static Pick pick(Map<Long, Pick> picks, long id) {
        return picks.computeIfAbsent(id, Pick::new);
    }

    static String normalise(String town) {
        return town == null ? "" : town.trim().toLowerCase(Locale.ROOT);
    }

    static Set<String> sports(String csv) {
        Set<String> out = new LinkedHashSet<>();
        if (csv == null) return out;
        for (String s : csv.split("[,;]")) {
            String v = s.trim().toLowerCase(Locale.ROOT);
            if (!v.isEmpty()) out.add(v);
        }
        return out;
    }

    /** The first sport both play, written as the other person wrote it. */
    static String firstShared(Set<String> mine, String theirsCsv) {
        if (theirsCsv == null) return null;
        for (String s : theirsCsv.split("[,;]")) {
            String v = s.trim();
            if (!v.isEmpty() && mine.contains(v.toLowerCase(Locale.ROOT))) return v;
        }
        return null;
    }
}
