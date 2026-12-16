package com.example.desporto24.service;

import com.example.desporto24.enumeration.NotificationType;
import com.example.desporto24.register.Notifications.Notifications;
import com.example.desporto24.repository.NotificationsRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * «O Miguel mencionou-te em …»: when a chat message names a member with @username, that member gets
 * their own alert, even if they muted the conversation (like WhatsApp). Only members of that chat can
 * be mentioned (never widens the audience); the sender is never alerted; the "Menções" preference applies.
 * One alert per member per message, and at most 20 people per message.
 */
@Component
@RequiredArgsConstructor
public class ChatMentionNotifier {
    static final Pattern MENTION = Pattern.compile("(?:^|[\\s(\\[{,;:!?\"'])@([\\p{L}\\p{N}_.-]{2,32})");
    static final int MAX_PER_MESSAGE = 20;

    private final NotificationsRepository notifications;
    private final NotificationPreferencesService preferences;
    private final ApplicationEventPublisher events;

    /** Lower-case usernames written as @username, in order, without trailing punctuation. */
    static Set<String> mentioned(String body) {
        Set<String> out = new LinkedHashSet<>();
        if (body == null || body.indexOf('@') < 0) return out;
        Matcher m = MENTION.matcher(body);
        while (m.find() && out.size() < MAX_PER_MESSAGE) {
            String name = m.group(1).replaceAll("[.\\-]+$", "");
            if (name.length() >= 2) out.add(name.toLowerCase(Locale.ROOT));
        }
        return out;
    }

    /**
     * @param members the chat's members (any case); only these can be alerted.
     * @param kind "private", "community", "session" or "team".
     */
    public void notifyMentions(String sender, String body, Collection<String> members, String kind, Long chatId, String chatName) {
        notifyMentions(sender, body, members, kind, chatId, chatName, false);
    }

    /** «@todos» (also @todas, @all, @everyone): alerts every member, only for whoever runs the chat (e.g. the game organiser). */
    static final Set<String> EVERYONE = Set.of("todos", "todas", "all", "everyone");
    static final int MAX_EVERYONE = 60;

    public void notifyMentions(String sender, String body, Collection<String> members, String kind, Long chatId, String chatName,
                               boolean senderMayMentionEveryone) {
        if (sender == null || chatId == null || members == null) return;
        Set<String> names = mentioned(body);
        if (names.isEmpty()) return;
        Map<String, String> byLower = new LinkedHashMap<>();
        for (String m : members) if (m != null) byLower.putIfAbsent(m.toLowerCase(Locale.ROOT), m);
        boolean everyone = senderMayMentionEveryone
                && names.stream().anyMatch(n -> EVERYONE.contains(n) && !byLower.containsKey(n));
        if (everyone) {
            int sent = 0;
            for (String member : new LinkedHashSet<>(byLower.values())) {
                if (member.equalsIgnoreCase(sender)) continue;
                if (sent++ >= MAX_EVERYONE) break;
                try { notifyOne(member, sender, body, kind, chatId, chatName); }
                catch (RuntimeException ignored) { /* one member must never block the others */ }
            }
            return;
        }
        for (String name : names) {
            String member = byLower.get(name);
            if (member == null || member.equalsIgnoreCase(sender)) continue;
            try { notifyOne(member, sender, body, kind, chatId, chatName); }
            catch (RuntimeException ignored) { /* one member must never block the others */ }
        }
    }

    private void notifyOne(String member, String sender, String body, String kind, Long chatId, String chatName) {
        Notifications n = new Notifications();
        String where = chatName == null || chatName.isBlank() ? "" : " em " + chatName.strip();
        n.setSubject(sender + " mencionou-te" + where);
        n.setMessage(ChatMessagePreview.forText(body));
        n.setGreeting("");
        n.setSignature("");
        n.setCreatedAt(Instant.now().toString());
        n.setNormalMessage(true);
        n.setUsername(member);
        n.setType(NotificationType.CHAT_MENTION);
        n.setRelatedUsername(sender);
        switch (kind) {
            case "private" -> n.setPrivateGroupId(chatId);
            case "team" -> n.setSportsTeamId(chatId);
            case "session" -> n.setSessionId(chatId);
            default -> n.setCommunityId(chatId);
        }
        n.setRead(false);
        if (!preferences.allowsInApp(member, n)) return;
        Notifications saved = notifications.save(n);
        if (saved != null && saved.getId() != null) {
            events.publishEvent(new MobilePushDeliveryService.StoredNotification(
                    saved.getUsername(), saved.getId(), NotificationType.CHAT_MENTION.name(),
                    "session".equals(kind) ? chatId : null, "community".equals(kind) ? chatId : null,
                    sender, true, "private".equals(kind) ? chatId : null, "team".equals(kind) ? chatId : null));
        }
    }
}
