package com.example.desporto24.websocket;

import com.example.desporto24.service.MobilePushDeliveryService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.Set;

/**
 * Realtime "reload" hints after the change is committed, so screens update without a manual refresh:
 * any stored notification refreshes that person's bell, and inbox events refresh message lists.
 */
@Component
@RequiredArgsConstructor
public class UserRealtimeListener {
    private final ChatRealtimeGateway gateway;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void notificationStored(MobilePushDeliveryService.StoredNotification event) {
        if (event == null || event.username() == null) return;
        gateway.publishUserEvent(Set.of(event.username()), "NOTIFICATIONS_CHANGED");
    }

    /** Any new notification row (also those without a push), so the bell updates without a refresh. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void notificationPersisted(NotificationRealtimeEntityListener.NotificationPersisted event) {
        if (event == null || event.username() == null) return;
        gateway.publishUserEvent(Set.of(event.username()), "NOTIFICATIONS_CHANGED");
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void inboxInvalidated(InboxInvalidatedEvent event) {
        if (event == null || event.usernames() == null) return;
        gateway.publishUserEvent(event.usernames(), "INBOX_INVALIDATED");
    }
}
