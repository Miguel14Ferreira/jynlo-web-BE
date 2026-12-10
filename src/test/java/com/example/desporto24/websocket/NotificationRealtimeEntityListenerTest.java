package com.example.desporto24.websocket;

import com.example.desporto24.register.Notifications.Notifications;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class NotificationRealtimeEntityListenerTest {
    @Test
    void everyStoredNotificationRefreshesThatPersonsBell() {
        ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
        Notifications n = new Notifications();
        n.setUsername("TMF14");
        new NotificationRealtimeEntityListener(events).persisted(n);
        verify(events).publishEvent(new NotificationRealtimeEntityListener.NotificationPersisted("TMF14"));

        ChatRealtimeGateway gateway = mock(ChatRealtimeGateway.class);
        new UserRealtimeListener(gateway).notificationPersisted(new NotificationRealtimeEntityListener.NotificationPersisted("TMF14"));
        verify(gateway).publishUserEvent(Set.of("TMF14"), "NOTIFICATIONS_CHANGED");
    }

    @Test
    void notificationsWithoutOwnerAreIgnored() {
        ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
        new NotificationRealtimeEntityListener(events).persisted(new Notifications());
        verify(events, never()).publishEvent(any(Object.class));
    }
}
