package com.example.desporto24.configuration;

import com.example.desporto24.repository.NotificationsRepository;
import com.example.desporto24.service.InboxSummaryService;
import com.example.desporto24.service.MyLeagueService;
import com.example.desporto24.service.SessionPaymentService;
import com.example.desporto24.service.SocialFeedService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.function.Consumer;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class StartupWarmUpTest {
    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T bean) {
        ObjectProvider<T> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(bean);
        doAnswer(inv -> { ((Consumer<T>) inv.getArgument(0)).accept(bean); return null; }).when(p).ifAvailable(any());
        return p;
    }

    @Test
    void runsTheAppOpenReadsTwiceForAnAdministratorAndSurvivesFailures() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForList(anyString(), eq(String.class))).thenReturn(List.of("TMF14"));
        InboxSummaryService inbox = mock(InboxSummaryService.class);
        when(inbox.unreadTotal("TMF14")).thenThrow(new RuntimeException("cold"));
        MyLeagueService league = mock(MyLeagueService.class);
        SessionPaymentService payments = mock(SessionPaymentService.class);
        SocialFeedService feed = mock(SocialFeedService.class);
        NotificationsRepository notifications = mock(NotificationsRepository.class);

        new StartupWarmUp(provider(jdbc), provider(inbox), provider(league), provider(payments), provider(feed),
                provider(notifications)).warmUp();

        verify(inbox, times(2)).unreadTotal("TMF14");
        verify(league, times(2)).myLeague("TMF14");
        verify(payments, times(2)).dueFor(eq("TMF14"), any());
        verify(feed, times(2)).feed("TMF14");
        verify(notifications, times(2)).findByUsername("TMF14");
    }

    @Test
    void withoutAnAdministratorNothingRuns() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForList(anyString(), eq(String.class))).thenReturn(List.of());
        InboxSummaryService inbox = mock(InboxSummaryService.class);
        new StartupWarmUp(provider(jdbc), provider(inbox), provider(mock(MyLeagueService.class)),
                provider(mock(SessionPaymentService.class)), provider(mock(SocialFeedService.class)),
                provider(mock(NotificationsRepository.class))).warmUp();
        verifyNoInteractions(inbox);
    }

    @Test
    void reportsNotReadyUntilTheWarmUpFinishes() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForList(anyString(), eq(String.class))).thenReturn(List.of());
        StartupWarmUp warmUp = new StartupWarmUp(provider(jdbc), provider(mock(InboxSummaryService.class)),
                provider(mock(MyLeagueService.class)), provider(mock(SessionPaymentService.class)),
                provider(mock(SocialFeedService.class)), provider(mock(NotificationsRepository.class)));
        org.springframework.test.util.ReflectionTestUtils.setField(warmUp, "readyAt", System.currentTimeMillis());
        org.junit.jupiter.api.Assertions.assertEquals("OUT_OF_SERVICE", warmUp.health().getStatus().getCode());
        warmUp.warmUp();
        org.junit.jupiter.api.Assertions.assertEquals("UP", warmUp.health().getStatus().getCode());
    }
}
