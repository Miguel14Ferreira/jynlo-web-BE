package com.example.desporto24.service;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class StoreRobotCleanupJobTest {

    @Test
    void deletesEachRobotAndKeepsGoingWhenOneFails() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AccountDeletionService deletion = mock(AccountDeletionService.class);
        when(jdbc.queryForList(contains("review_account = true"), eq(String.class), any()))
                .thenReturn(List.of("robot1", "robot2", "robot3"));
        doThrow(new IllegalStateException("owns community")).when(deletion).deleteMyAccount("robot2");

        int deleted = new StoreRobotCleanupJob(jdbc, deletion).deleteRobotsJoinedBefore(Instant.now());

        assertEquals(2, deleted);
        verify(deletion).deleteMyAccount("robot1");
        verify(deletion).deleteMyAccount("robot3");
    }

    @Test
    void oneTimeRequestDeletesAllRobotsThenClearsTheRequest() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AccountDeletionService deletion = mock(AccountDeletionService.class);
        when(jdbc.queryForObject(contains("store_robot_purge_request"), eq(Integer.class))).thenReturn(1);
        when(jdbc.queryForList(contains("review_account = true"), eq(String.class), any())).thenReturn(List.of("robot1"));

        new StoreRobotCleanupJob(jdbc, deletion).purgeIfRequested();

        verify(deletion).deleteMyAccount("robot1");
        verify(jdbc).update("delete from desporto24.store_robot_purge_request");
    }

    @Test
    void noRequestMeansNothingIsDeleted() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AccountDeletionService deletion = mock(AccountDeletionService.class);
        when(jdbc.queryForObject(contains("store_robot_purge_request"), eq(Integer.class))).thenReturn(0);

        new StoreRobotCleanupJob(jdbc, deletion).purgeIfRequested();

        verifyNoInteractions(deletion);
    }
}
