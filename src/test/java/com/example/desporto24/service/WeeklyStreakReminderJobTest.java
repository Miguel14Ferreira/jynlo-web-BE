package com.example.desporto24.service;

import com.example.desporto24.model.dto.profile.ProfileActivityResponse;
import com.example.desporto24.repository.NotificationsRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class WeeklyStreakReminderJobTest {

    @SuppressWarnings("unchecked")
    @Test
    void remindsOnlyLiveStreaksNotPlayedThisWeek() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ProfileActivityService activity = mock(ProfileActivityService.class);
        NotificationsRepository repo = mock(NotificationsRepository.class);
        ObjectProvider<NotificationPreferencesService> prefs = mock(ObjectProvider.class);
        when(jdbc.queryForList(anyString(), eq(String.class))).thenReturn(List.of("ana", "rui", "eva"));
        when(activity.activity("ana")).thenReturn(stats(3, false));
        when(activity.activity("rui")).thenReturn(stats(1, false));
        when(activity.activity("eva")).thenReturn(stats(5, true));
        when(repo.save(any())).thenAnswer(i -> i.getArgument(0));

        new WeeklyStreakReminderJob(jdbc, activity, repo, prefs, mock(ApplicationEventPublisher.class)).remind();

        verify(repo, times(1)).save(argThat(n -> "ana".equals(n.getUsername())));
    }

    private static ProfileActivityResponse stats(int streak, boolean playedThisWeek) {
        return new ProfileActivityResponse(10, 5, 2, 1, 3, 1, List.of(), streak, streak, playedThisWeek);
    }
}
