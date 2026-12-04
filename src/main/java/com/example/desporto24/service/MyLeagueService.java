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

    private final ProfileRepository profileRepository;
    private final CommunityMemberRepository memberRepository;
    private final CommunityCompetitionService competitionService;

    public Optional<MyLeagueResponse> myLeague(String username) {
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
            CommunityCompetitionOverviewResponse overview;
            try {
                overview = competitionService.overview(community.getId(), username, null);
            } catch (RuntimeException ignored) {
                continue;
            }
            MyLeagueResponse card = pick(community, overview, username);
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
        List<CommunityStandingResponse> rows = overview.standings();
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
