package com.example.desporto24.service;

import com.example.desporto24.model.Profile;
import com.example.desporto24.model.community.Community;
import com.example.desporto24.model.dto.community.CommunityCompetitionOverviewResponse;
import com.example.desporto24.model.dto.community.CommunityStandingResponse;
import com.example.desporto24.model.dto.community.MyLeagueResponse;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.community.CommunityMemberRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

/**
 * Read-only: looks at the main standings of the player's own communities and keeps
 * the one where the player has games and the best position. Nothing is inferred.
 */
@Service
@RequiredArgsConstructor
public class MyLeagueService {

    static final int MAX_COMMUNITIES = 6;
    /** The home card is asked for several times when the app opens; the standings behind it rarely change in 2 minutes. */
    static final long CACHE_MILLIS = 120_000;
    private static final int CACHE_MAX_ENTRIES = 5_000;

    private record Cached(long expiresAt, Optional<MyLeagueResponse> value) {}
    private final java.util.concurrent.ConcurrentHashMap<String, Cached> cache = new java.util.concurrent.ConcurrentHashMap<>();
    java.util.function.LongSupplier clock = System::currentTimeMillis;

    private final ProfileRepository profileRepository;
    private final CommunityMemberRepository memberRepository;
    private final CommunityCompetitionService competitionService;

    public Optional<MyLeagueResponse> myLeague(String username) {
        if (username == null) return Optional.empty();
        String key = username.toLowerCase(java.util.Locale.ROOT);
        long now = clock.getAsLong();
        Cached hit = cache.get(key);
        if (hit != null && hit.expiresAt() > now) return hit.value();
        Optional<MyLeagueResponse> fresh = compute(username);
        if (cache.size() >= CACHE_MAX_ENTRIES) cache.entrySet().removeIf(e -> e.getValue().expiresAt() <= now);
        if (cache.size() < CACHE_MAX_ENTRIES) cache.put(key, new Cached(now + CACHE_MILLIS, fresh));
        return fresh;
    }

    private Optional<MyLeagueResponse> compute(String username) {
        Optional<Profile> me = profileRepository.findUserByUsernameIgnoreCase(username);
        if (me.isEmpty()) {
            return Optional.empty();
        }
        MyLeagueResponse best = null;
        List<Community> communities = memberRepository.findByProfileIdOrderByJoinedAtDesc(me.get().getId()).stream()
                .map(member -> member.getCommunity())
                .limit(MAX_COMMUNITIES)
                .toList();
        for (Community community : communities) {
            List<CommunityStandingResponse> rows;
            try {
                // Main table only: the full overview also builds every round and the other tables (slow).
                rows = competitionService.mainStandings(community.getId(), username);
            } catch (RuntimeException ignored) {
                continue;
            }
            MyLeagueResponse card = rows == null ? null : pick(community, rows, username);
            if (card != null && (best == null || card.position() < best.position()
                    || (card.position() == best.position() && card.games() > best.games()))) {
                best = card;
            }
        }
        return Optional.ofNullable(best);
    }

    static MyLeagueResponse pick(Community community, CommunityCompetitionOverviewResponse overview, String username) {
        if (overview == null || overview.standings() == null
                || (overview.settings() != null && !overview.settings().rankingsEnabled())) {
            return null;
        }
        return pick(community, overview.standings(), username);
    }

    static MyLeagueResponse pick(Community community, List<CommunityStandingResponse> rows, String username) {
        CommunityStandingResponse mine = rows.stream()
                .filter(row -> row.username() != null && row.username().equalsIgnoreCase(username))
                .findFirst().orElse(null);
        if (mine == null || mine.games() <= 0 || mine.position() <= 0) {
            return null;
        }
        CommunityStandingResponse above = rows.stream()
                .filter(row -> row.position() == mine.position() - 1)
                .findFirst().orElse(null);
        return new MyLeagueResponse(community.getId(), community.getName(), mine.position(), rows.size(),
                mine.points(), mine.games(), mine.wins(),
                above == null ? null : Math.max(0, above.points() - mine.points()),
                above == null ? null : (above.fullName() != null && !above.fullName().isBlank() ? above.fullName() : above.username()));
    }
}
