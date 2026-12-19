package com.example.desporto24.service.payment;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class FreeGameRewardServiceTest {

    private JdbcTemplate jdbc(int counted, int used, int usedThisMonth, int monthTotal, boolean robot, int ageDays) {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForList(contains("lower(username)"), eq(Long.class), any())).thenReturn(List.of(7L));
        when(jdbc.queryForObject(contains("session_online_payment"), eq(Integer.class), any(), any())).thenReturn(counted);
        when(jdbc.queryForObject(eq("select count(*) from desporto24.free_game_reward where profile_id = ?"), eq(Integer.class), any()))
                .thenReturn(used);
        when(jdbc.queryForObject(contains("profile_id = ? and created_at >= ?"), eq(Integer.class), any(), any()))
                .thenReturn(usedThisMonth);
        when(jdbc.queryForObject(contains("coalesce(sum(amount_cents)"), eq(Integer.class), any())).thenReturn(monthTotal);
        when(jdbc.queryForMap(contains("join_date"), any())).thenReturn(Map.of(
                "join_date", Timestamp.from(Instant.now().minus(ageDays, ChronoUnit.DAYS)), "review_account", robot));
        return jdbc;
    }

    private FreeGameRewardService service(JdbcTemplate jdbc) {
        return new FreeGameRewardService(jdbc, true, 10, 500, 5000);
    }

    @Test
    void showsProgressTowardsTheNextFreeGame() {
        var p = service(jdbc(17, 1, 0, 0, false, 90)).progress("ana");
        assertEquals(7, p.towardsNext());
        assertFalse(p.available());
    }

    @Test
    void tenCountedGamesGiveAFreeGame() {
        var p = service(jdbc(10, 0, 0, 0, false, 90)).progress("ana");
        assertTrue(p.available());
        assertNull(p.blockedReason());
    }

    @Test
    void newAccountsRobotsAndSecondUseInAMonthAreBlocked() {
        assertFalse(service(jdbc(10, 0, 0, 0, false, 5)).progress("ana").available());
        assertFalse(service(jdbc(10, 0, 0, 0, true, 90)).progress("ana").available());
        assertFalse(service(jdbc(20, 1, 1, 400, false, 90)).progress("ana").available());
    }

    @Test
    void monthlyBudgetStopsNewFreeGames() {
        assertFalse(service(jdbc(10, 0, 0, 5000, false, 90)).progress("ana").available());
    }

    @Test
    void coversOnlyGamesWithinTheMaximumPrice() {
        JdbcTemplate j = jdbc(10, 0, 0, 0, false, 90);
        FreeGameRewardService s = service(j);
        assertFalse(s.coverIfAvailable(7, 1, 2, 3L, 600));
        assertTrue(s.coverIfAvailable(7, 1, 2, 3L, 400));
        verify(j).update(contains("insert into desporto24.free_game_reward"), eq(7L), eq(1L), eq(2L), eq(3L), eq(400));
        verify(j).update(contains("session_participant_payment"), eq(2L));
    }

    @Test
    void noFreeGameWithoutTenCountedGames() {
        JdbcTemplate j = jdbc(9, 0, 0, 0, false, 90);
        assertFalse(service(j).coverIfAvailable(7, 1, 2, 3L, 400));
        verify(j, never()).update(contains("free_game_reward"), any(Object[].class));
    }

    @Test
    void payoutDetailsAreValidatedBeforeSaving() {
        JdbcTemplate j = jdbc(0, 0, 0, 0, false, 90);
        FreeGameRewardService s = service(j);
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> s.savePayout("ana", new FreeGameRewardService.PayoutRequest("MBWAY", "12345", null, null)));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> s.savePayout("ana", new FreeGameRewardService.PayoutRequest("TRANSFER", null, "PT50000000000000000000000", "Ana")));
        s.savePayout("ana", new FreeGameRewardService.PayoutRequest("MBWAY", "912 345 678", null, null));
        verify(j).update(contains("organiser_payout_details"), eq(7L), eq("912345678"), isNull(), isNull());
    }
}
