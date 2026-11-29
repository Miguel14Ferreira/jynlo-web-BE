package com.example.desporto24.service;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.util.*;

/**
 * What someone who is not a member sees before joining. Public communities show members (friends first),
 * admins, how active it is and the next games without where they are played (the place and the chat stay for
 * members). Private communities only show how many members they have.
 */
@Service
public class CommunityPreviewService {

    public record Person(String username, String fullName, String nickname, String profilePicUrl,
                         boolean friend, String role) {}
    public record Game(long id, String gameDate, String sport, String players, int confirmed) {}
    public record Preview(boolean publicCommunity, int memberCount, String createdAt, String city,
                          int gamesLast30Days, int friendCount, List<Person> members, List<Person> admins,
                          List<Game> upcoming) {}

    static final int MEMBERS_SHOWN = 8;
    static final int GAMES_SHOWN = 3;

    private final JdbcTemplate jdbc;

    public CommunityPreviewService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Preview preview(long communityId, String viewer) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "select visibility, created_at, habitual_city from community where id = ?", communityId);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Community not found");
        Map<String, Object> c = rows.get(0);
        Integer members = jdbc.queryForObject("""
                select count(*) from (
                  select profile_id from community_member where community_id = ?
                  union select owner_profile_id from community where id = ?) m
                """, Integer.class, communityId, communityId);
        int memberCount = members == null ? 0 : members;
        Object created = c.get("created_at");
        String createdAt = created instanceof Timestamp t ? t.toInstant().toString()
                : created == null ? null : created.toString();
        if (!"PUBLIC".equals(String.valueOf(c.get("visibility")))) {
            // Private: only how many members and how old it is; nobody's name, games or place.
            return new Preview(false, memberCount, createdAt, null, 0, 0, List.of(), List.of(), List.of());
        }
        Long me = jdbc.queryForList("select id from profile where lower(username) = lower(?)", Long.class, viewer)
                .stream().findFirst().orElse(-1L);

        List<Person> people = jdbc.query("""
                with ms as (
                  select profile_id, role from community_member where community_id = ?
                  union select owner_profile_id, 'OWNER' from community where id = ?),
                friends as (
                  select case when profile1 = ? then profile2 else profile1 end as id from friend
                   where profile1 = ? or profile2 = ?)
                select p.username, p.full_name, p.nickname, p.profile_pic_url,
                       exists (select 1 from friends f where f.id = p.id) as friend, max(ms.role) as role
                  from ms join profile p on p.id = ms.profile_id
                 where p.id <> ? and p.moderation_suspended_at is null and coalesce(p.enabled, true)
                   and not exists (select 1 from user_block b
                                    where (b.blocker_profile_id = ? and b.blocked_profile_id = p.id)
                                       or (b.blocker_profile_id = p.id and b.blocked_profile_id = ?))
                 group by p.id, p.username, p.full_name, p.nickname, p.profile_pic_url
                 order by friend desc, max(case when ms.role in ('OWNER', 'ADMIN') then 1 else 0 end) desc, p.id desc
                 limit 200
                """, (rs, i) -> new Person(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4),
                rs.getBoolean(5), rs.getString(6)),
                communityId, communityId, me, me, me, me, me, me)
                .stream().filter(p -> !QaAccounts.isHidden(p.username())).toList();

        int friendCount = (int) people.stream().filter(Person::friend).count();
        List<Person> shown = people.stream().limit(MEMBERS_SHOWN).toList();
        List<Person> admins = people.stream()
                .filter(p -> "OWNER".equals(p.role()) || "ADMIN".equals(p.role()))
                .sorted(Comparator.comparing((Person p) -> !"OWNER".equals(p.role())))
                .limit(4).toList();

        Integer recent = jdbc.queryForObject("""
                select count(*) from session where community_id = ? and coalesce(status, 'OPEN') <> 'CANCELLED'
                   and game_date between now() - interval '30 days' and now()
                """, Integer.class, communityId);

        List<Game> upcoming = jdbc.query("""
                select s.id, s.game_date, s.sport, coalesce(cast(s.max_participants as varchar), s.players),
                       (select count(*) from session_participant sp where sp.session_id = s.id and sp.state = 'ACTIVE')
                         + coalesce(s.external_confirmed_participants, 0)
                  from session s
                 where s.community_id = ? and s.game_date > now()
                   and coalesce(s.status, 'OPEN') not in ('CANCELLED', 'COMPLETED')
                   and not coalesce(s.private_game, false)
                 order by s.game_date limit ?
                """, (rs, i) -> {
            Timestamp at = rs.getTimestamp(2);
            return new Game(rs.getLong(1), at == null ? null : at.toInstant().toString(), rs.getString(3),
                    rs.getString(4), rs.getInt(5));
        }, communityId, GAMES_SHOWN);

        String city = (String) c.get("habitual_city");
        return new Preview(true, memberCount, createdAt, city == null || city.isBlank() ? null : city.trim(),
                recent == null ? 0 : recent, friendCount, shown, admins, upcoming);
    }
}
