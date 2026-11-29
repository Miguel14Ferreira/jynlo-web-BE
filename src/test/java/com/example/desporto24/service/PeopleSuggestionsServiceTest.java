package com.example.desporto24.service;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class PeopleSuggestionsServiceTest {

    @Test
    void playingTogetherBeatsEveryOtherReason() {
        int played = PeopleSuggestionsService.score(PeopleSuggestionsService.Reason.PLAYED_TOGETHER, 1);
        assertThat(played).isGreaterThan(PeopleSuggestionsService.score(PeopleSuggestionsService.Reason.COMMUNITY, 20));
        assertThat(PeopleSuggestionsService.score(PeopleSuggestionsService.Reason.COMMUNITY, 1))
                .isGreaterThan(PeopleSuggestionsService.score(PeopleSuggestionsService.Reason.MUTUAL_FRIEND, 1));
        assertThat(PeopleSuggestionsService.score(PeopleSuggestionsService.Reason.FOLLOWED_BY, 1))
                .isGreaterThan(PeopleSuggestionsService.score(PeopleSuggestionsService.Reason.NEARBY_SPORT, 1));
        assertThat(PeopleSuggestionsService.score(PeopleSuggestionsService.Reason.NEARBY_SPORT, 1))
                .isGreaterThan(PeopleSuggestionsService.score(PeopleSuggestionsService.Reason.NEW_ON_JYNLO, 1));
        assertThat(PeopleSuggestionsService.score(PeopleSuggestionsService.Reason.NEW_ON_JYNLO, 1))
                .isGreaterThan(PeopleSuggestionsService.score(PeopleSuggestionsService.Reason.SUGGESTED, 1));
    }

    @Test
    void bestReasonIsKept() {
        PeopleSuggestionsService.Pick pick = new PeopleSuggestionsService.Pick(7);
        pick.offer(PeopleSuggestionsService.Reason.NEARBY_SPORT, "Padel", 1, 100);
        pick.offer(PeopleSuggestionsService.Reason.PLAYED_TOGETHER, "22/11", 2, 1040);
        pick.offer(PeopleSuggestionsService.Reason.COMMUNITY, "CNG", 1, 610);
        assertThat(pick.reason).isEqualTo(PeopleSuggestionsService.Reason.PLAYED_TOGETHER);
        assertThat(pick.detail).isEqualTo("22/11");
    }

    @Test
    void sharedSportIgnoresCaseAndSpacing() {
        Set<String> mine = PeopleSuggestionsService.sports("Futebol, padel");
        assertThat(PeopleSuggestionsService.firstShared(mine, "Ténis; Padel ")).isEqualTo("Padel");
        assertThat(PeopleSuggestionsService.firstShared(mine, "Ténis")).isNull();
        assertThat(PeopleSuggestionsService.firstShared(mine, null)).isNull();
        assertThat(PeopleSuggestionsService.normalise("  Montijo ")).isEqualTo("montijo");
    }
}
