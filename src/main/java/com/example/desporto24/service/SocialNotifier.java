package com.example.desporto24.service;

import com.example.desporto24.enumeration.NotificationType;
import com.example.desporto24.register.Notifications.Notifications;
import com.example.desporto24.service.interfaces.NotificationService;
import com.example.desporto24.websocket.InboxInvalidatedEvent;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Arrays;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Social notices ("aceitou o teu pedido…") and realtime inbox refresh hints.
 * Goes through NotificationService.save so preferences, the bell and phone push all apply.
 */
@Service
public class SocialNotifier {
    @Autowired(required = false) @Lazy
    private NotificationService notifications;
    @Autowired(required = false)
    private ApplicationEventPublisher events;

    public void notify(String recipient, String about, NotificationType type, String subject, String message) {
        if (notifications == null || recipient == null || recipient.isBlank()) return;
        try {
            Notifications n = new Notifications();
            n.setUsername(recipient);
            n.setRelatedUsername(about);
            n.setSubject(subject);
            n.setMessage(message);
            n.setGreeting("");
            n.setSignature("");
            n.setCreatedAt(Instant.now().toString());
            n.setType(type);
            n.setRead(false);
            notifications.save(n);
        } catch (RuntimeException ignored) {
            // A notice must never undo the accepted request.
        }
    }

    /** Ask these accounts' open screens to reload their messages (after the change commits). */
    public void inboxChanged(String... usernames) {
        if (events == null || usernames == null) return;
        Set<String> set = Arrays.stream(usernames).filter(Objects::nonNull).filter(u -> !u.isBlank())
                .collect(Collectors.toUnmodifiableSet());
        if (!set.isEmpty()) events.publishEvent(new InboxInvalidatedEvent(set));
    }
}
