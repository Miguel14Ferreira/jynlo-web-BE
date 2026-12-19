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

        int deleted = new StoreRobotCleanupJob(jdbc, deletion, mock(CommunityManagementService.class)).deleteRobotsJoinedBefore(Instant.now());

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

        new StoreRobotCleanupJob(jdbc, deletion, mock(CommunityManagementService.class)).purgeIfRequested();

        verify(deletion).deleteMyAccount("robot1");
        verify(jdbc).update("delete from desporto24.store_robot_purge_request");
    }

    @Test
    void noRequestMeansNothingIsDeleted() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AccountDeletionService deletion = mock(AccountDeletionService.class);
        when(jdbc.queryForObject(contains("store_robot_purge_request"), eq(Integer.class))).thenReturn(0);

        new StoreRobotCleanupJob(jdbc, deletion, mock(CommunityManagementService.class)).purgeIfRequested();

        verifyNoInteractions(deletion);
    }

    @Test
    void robotCommunitiesAreDeletedOnlyWithoutRealMembers() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AccountDeletionService deletion = mock(AccountDeletionService.class);
        CommunityManagementService communities = mock(CommunityManagementService.class);
        when(jdbc.queryForList(contains("review_account = true"), eq(String.class), any()))
                .thenReturn(List.of("robotA", "robotB"));
        when(jdbc.queryForList(contains("real_members"), eq("robotA")))
                .thenReturn(List.of(java.util.Map.of("id", 10L, "name", "Teste", "real_members", 0L)));
        when(jdbc.queryForList(contains("real_members"), eq("robotB")))
                .thenReturn(List.of(java.util.Map.of("id", 11L, "name", "Grupo", "real_members", 2L)));

        int deleted = new StoreRobotCleanupJob(jdbc, deletion, communities).deleteRobotsJoinedBefore(Instant.now());

        assertEquals(1, deleted);
        verify(communities).deleteCommunity(10L, "robotA", "Teste");
        verify(communities, never()).deleteCommunity(eq(11L), any(), any());
        verify(deletion).deleteMyAccount("robotA");
        verify(deletion, never()).deleteMyAccount("robotB");
    }
}
