package com.example.desporto24.service;

import com.example.desporto24.enumeration.NotificationType;
import com.example.desporto24.register.Notifications.Notifications;
import com.example.desporto24.repository.NotificationsRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class ChatMentionNotifierTest {
    private final NotificationsRepository notifications = mock(NotificationsRepository.class);
    private final NotificationPreferencesService preferences = mock(NotificationPreferencesService.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final ChatMentionNotifier notifier = new ChatMentionNotifier(notifications, preferences, events);

    @Test
    void findsHandlesButNotEmailsOrTrailingDots() {
        assertThat(ChatMentionNotifier.mentioned("Boas @Pedro.lopes, e @ana. Escreve para a@b.pt (@rui)"))
                .containsExactly("pedro.lopes", "ana", "rui");
        assertThat(ChatMentionNotifier.mentioned("sem menções")).isEmpty();
    }

    @Test
    void alertsOnlyMembersOtherThanTheSender() {
        when(preferences.allowsInApp(anyString(), any(Notifications.class))).thenReturn(true);
        when(notifications.save(any())).thenAnswer(i -> { Notifications n = i.getArgument(0); n.setId(5L); return n; });
        notifier.notifyMentions("miguel", "@Ana @miguel @estranho joga sábado?", List.of("Ana", "miguel", "rui"), "private", 9L, "Padel");
        ArgumentCaptor<Notifications> saved = ArgumentCaptor.forClass(Notifications.class);
        verify(notifications, times(1)).save(saved.capture());
        Notifications n = saved.getValue();
        assertThat(n.getUsername()).isEqualTo("Ana");
        assertThat(n.getType()).isEqualTo(NotificationType.CHAT_MENTION);
        assertThat(n.getPrivateGroupId()).isEqualTo(9L);
        assertThat(n.getSubject()).isEqualTo("miguel mencionou-te em Padel");
        verify(events).publishEvent(any(MobilePushDeliveryService.StoredNotification.class));
    }

    @Test
    void respectsThePreference() {
        when(preferences.allowsInApp(anyString(), any(Notifications.class))).thenReturn(false);
        notifier.notifyMentions("miguel", "@ana", List.of("ana"), "team", 3L, "Equipa");
        verify(notifications, never()).save(any());
    }

    @Test
    void organiserAtTodosAlertsEveryPlayerButNotThemselves() {
        when(preferences.allowsInApp(anyString(), any(Notifications.class))).thenReturn(true);
        when(notifications.save(any())).thenAnswer(i -> i.getArgument(0));
        notifier.notifyMentions("miguel", "@todos amanhã às 20h, tragam coletes", List.of("miguel", "ana", "rui", "pops"), "session", 4L, "o jogo de Futsal", true);
        ArgumentCaptor<Notifications> saved = ArgumentCaptor.forClass(Notifications.class);
        verify(notifications, times(3)).save(saved.capture());
        assertThat(saved.getAllValues()).extracting(Notifications::getUsername).containsExactlyInAnyOrder("ana", "rui", "pops");
        assertThat(saved.getAllValues()).allMatch(n -> Long.valueOf(4L).equals(n.getSessionId()));
    }

    @Test
    void atTodosFromAPlayerAlertsNobody() {
        notifier.notifyMentions("ana", "@todos bora", List.of("miguel", "ana", "rui"), "session", 4L, "o jogo", false);
        verify(notifications, never()).save(any());
    }
}
