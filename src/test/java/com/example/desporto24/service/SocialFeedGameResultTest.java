package com.example.desporto24.service;

import com.example.desporto24.enumeration.CommunityMatchResult;
import com.example.desporto24.model.community.CommunityRound;
import com.example.desporto24.model.community.CommunityRoundEntry;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** «Participou num jogo» in the feed shows the author's result, their team's score first. */
class SocialFeedGameResultTest {

    private static CommunityRound round(Integer a, Integer b) {
        CommunityRound round = new CommunityRound();
        round.setTeamScoreA(a);
        round.setTeamScoreB(b);
        return round;
    }

    private static CommunityRoundEntry entry(String team, CommunityMatchResult result, boolean mvp) {
        CommunityRoundEntry entry = new CommunityRoundEntry();
        entry.setTeam(team);
        entry.setResult(result);
        entry.setMvp(mvp);
        return entry;
    }

    @Test
    void winnerOfTeamAKeepsTheScoreAsItIs() {
        var r = SocialFeedService.gameResult(round(5, 3), entry("A", CommunityMatchResult.WIN, true));
        assertEquals(5, r.scoreFor());
        assertEquals(3, r.scoreAgainst());
        assertEquals("WIN", r.outcome());
        assertTrue(r.mvp());
    }

    @Test
    void teamBSeesItsOwnGoalsFirst() {
        var r = SocialFeedService.gameResult(round(5, 3), entry("b", CommunityMatchResult.LOSS, false));
        assertEquals(3, r.scoreFor());
        assertEquals(5, r.scoreAgainst());
        assertEquals("LOSS", r.outcome());
        assertFalse(r.mvp());
    }

    @Test
    void outcomeWithoutATypedScoreHasNoNumbers() {
        var r = SocialFeedService.gameResult(round(null, null), entry("A", CommunityMatchResult.DRAW, false));
        assertNull(r.scoreFor());
        assertNull(r.scoreAgainst());
        assertEquals("DRAW", r.outcome());
    }

    @Test
    void noResultMeansNothingToShow() {
        assertNull(SocialFeedService.gameResult(round(2, 1), entry("A", null, false)));
        assertNull(SocialFeedService.gameResult(null, entry("A", CommunityMatchResult.WIN, false)));
        assertNull(SocialFeedService.gameResult(round(2, 1), null));
    }
}
