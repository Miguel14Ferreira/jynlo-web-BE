package com.example.desporto24.websocket;

import com.example.desporto24.register.Notifications.Notifications;
import jakarta.persistence.PostPersist;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * Every stored notification refreshes that person's bell and list in real time, also the ones
 * whose service does not publish a push event (venue edits, admin decisions, …).
 */
@Component
public class NotificationRealtimeEntityListener {
    /** Fired for every new notification row; sent to the browser after the commit. */
    public record NotificationPersisted(String username) {}

    private final ApplicationEventPublisher events;

    public NotificationRealtimeEntityListener(ApplicationEventPublisher events) {
        this.events = events;
    }

    @PostPersist
    public void persisted(Notifications notification) {
        if (events == null || notification == null || notification.getUsername() == null) return;
        events.publishEvent(new NotificationPersisted(notification.getUsername()));
    }
}
