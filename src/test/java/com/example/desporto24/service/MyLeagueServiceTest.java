package com.example.desporto24.service;

import com.example.desporto24.model.community.Community;
import com.example.desporto24.model.dto.community.CommunityCompetitionOverviewResponse;
import com.example.desporto24.model.dto.community.CommunityCompetitionSettingsResponse;
import com.example.desporto24.model.dto.community.CommunityStandingResponse;
import com.example.desporto24.model.dto.community.MyLeagueResponse;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MyLeagueServiceTest {

    private static CommunityStandingResponse row(int position, String username, int points, int games) {
        return new CommunityStandingResponse(position, (long) position, username, username, null,
                games, 1, 0, 0, points, 0, 0, 0, 0, 0.0, null, 0);
    }

    private static CommunityCompetitionOverviewResponse overview(boolean enabled, List<CommunityStandingResponse> rows) {
        return new CommunityCompetitionOverviewResponse(new CommunityCompetitionSettingsResponse(enabled, 3, 1, 0),
                List.of(), null, null, List.of(), rows, List.of(), List.of(), List.of());
    }

    private static Community community() {
        Community c = Community.builder().name("Bola à Quinta").build();
        c.setId(7L);
        return c;
    }

    @Test
    void showsRealPositionAndGapToThePlaceAbove() {
        MyLeagueResponse r = MyLeagueService.pick(community(),
                overview(true, List.of(row(1, "marco", 15, 6), row(2, "rui", 13, 6), row(3, "Tiago", 12, 6))), "tiago");
        assertThat(r).isNotNull();
        assertThat(r.position()).isEqualTo(3);
        assertThat(r.total()).isEqualTo(3);
        assertThat(r.gapAbove()).isEqualTo(1);
        assertThat(r.aboveName()).isEqualTo("rui");
        assertThat(r.communityName()).isEqualTo("Bola à Quinta");
    }

    @Test
    void leaderHasNoGapAndNoGamesMeansNoLeague() {
        assertThat(MyLeagueService.pick(community(), overview(true, List.of(row(1, "tiago", 9, 3))), "tiago").gapAbove()).isNull();
        assertThat(MyLeagueService.pick(community(), overview(true, List.of(row(1, "tiago", 0, 0))), "tiago")).isNull();
        assertThat(MyLeagueService.pick(community(), overview(true, List.of(row(1, "ana", 3, 1))), "tiago")).isNull();
        assertThat(MyLeagueService.pick(community(), overview(false, List.of(row(1, "tiago", 9, 3))), "tiago")).isNull();
    }
}
