package com.example.desporto24.service;

import com.example.desporto24.enumeration.NotificationType;
import com.example.desporto24.register.Notifications.Notifications;
import com.example.desporto24.repository.NotificationsRepository;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class SocialNotifierTest {
    private final NotificationsRepository rows = mock(NotificationsRepository.class);
    private final SocialNotifier notifier = new SocialNotifier();

    private Notifications request() {
        Notifications n = new Notifications();
        n.setUsername("miguel");
        n.setRelatedUsername("Davidfut");
        n.setType(NotificationType.SOCIAL_FOLLOW_REQUEST);
        n.setSubject("Novo pedido para seguir");
        n.setMessage("@Davidfut pediu para te seguir.");
        n.setRead(true);
        return n;
    }

    @Test
    void anAcceptedRequestBecomesANewFollowerNotice() {
        ReflectionTestUtils.setField(notifier, "notificationRows", rows);
        Notifications n = request();
        when(rows.findByUsernameIgnoreCaseAndRelatedUsernameIgnoreCaseAndType("miguel", "Davidfut",
                NotificationType.SOCIAL_FOLLOW_REQUEST)).thenReturn(List.of(n));

        notifier.followRequestDecided("miguel", "Davidfut", true);

        assertEquals(NotificationType.SOCIAL_NEW_FOLLOWER, n.getType());
        assertEquals("Novo seguidor", n.getSubject());
        assertEquals("@Davidfut começou a seguir-te.", n.getMessage());
        assertEquals(true, n.isRead());
        verify(rows).saveAll(List.of(n));
        verify(rows, never()).deleteAll(any());
    }

    @Test
    void aDeclinedRequestNoticeIsRemoved() {
        ReflectionTestUtils.setField(notifier, "notificationRows", rows);
        Notifications n = request();
        when(rows.findByUsernameIgnoreCaseAndRelatedUsernameIgnoreCaseAndType("miguel", "Davidfut",
                NotificationType.SOCIAL_FOLLOW_REQUEST)).thenReturn(List.of(n));

        notifier.followRequestDecided("miguel", "Davidfut", false);

        verify(rows).deleteAll(List.of(n));
        verify(rows, never()).saveAll(any());
    }

    @Test
    void aFailureNeverEscapes() {
        ReflectionTestUtils.setField(notifier, "notificationRows", rows);
        when(rows.findByUsernameIgnoreCaseAndRelatedUsernameIgnoreCaseAndType(any(), any(), any()))
                .thenThrow(new RuntimeException("db down"));
        notifier.followRequestDecided("miguel", "Davidfut", true);
    }
}
