package com.example.desporto24.service.impl;

import com.example.desporto24.Chat.ChatRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import com.example.desporto24.enumeration.NotificationType;
import com.example.desporto24.exception.ChatBlockedException;
import com.example.desporto24.model.Chat;
import com.example.desporto24.model.Friend;
import com.example.desporto24.model.Profile;
import com.example.desporto24.register.Notifications.Notifications;
import com.example.desporto24.repository.FriendRepository;
import com.example.desporto24.repository.NotificationsRepository;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.service.UserBlockService;
import com.example.desporto24.service.ChatMessagePreview;
import com.example.desporto24.service.interfaces.ChatService;
import com.example.desporto24.websocket.ChatMessageCreatedEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Date;
import java.util.List;

import static com.example.desporto24.constant.UserImplConstant.CHAT_BLOCKED;

@Service
@RequiredArgsConstructor
public class ChatServiceImpl implements ChatService {

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.service.NotificationPreferencesService preferenceService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.service.ConversationNotificationMuteService muteService;

    private final FriendRepository friendRepository;
    private final ChatRepository chatRepository;
    private final ProfileRepository profileRepository;
    private final NotificationsRepository notificationsRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final UserBlockService userBlockService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.service.PrivateChatDeletionOutbox privateChatDeletionOutbox;

    /** Session-scoped contact permission is additive to normal friendship. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.service.SessionContactAccessService sessionContactAccess;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.service.MessageRequestService messageRequests;

    @Override
    @Transactional
    public Chat sendMessage(Chat chat) {
        Friend friend = requireFriendship(chat.getUsername1(), chat.getUsername2());
        if (friend.isChatBlocked()) {
            throw new ChatBlockedException(CHAT_BLOCKED);
        }

        // Session-only contacts are not friends: restrict bursts without
        // changing the established friendship chat experience.
        if (friend.getId() == null) {
            // Hold the sender's database row lock until this transaction commits.
            // Concurrent requests on different nodes then recount after the prior save.
            profileRepository.lockForSessionChatQuota(chat.getUsername1())
                    .orElseThrow(() -> new AccessDeniedException("Sender profile not found"));
            // Recheck after acquiring the database lock: membership or block state
            // may have changed while this request was waiting for the lock.
            // Never persist a session-only message on a stale authorization.
            Friend currentAccess = requireFriendship(chat.getUsername1(), chat.getUsername2());
            if (currentAccess.isChatBlocked()) {
                throw new ChatBlockedException(CHAT_BLOCKED);
            }
            Date now = new Date();
            if (chatRepository.countRecentOutbound(chat.getUsername1(), chat.getUsername2(),
                    Date.from(now.toInstant().minusSeconds(60))) >= 10
                    || chatRepository.countRecentOutbound(chat.getUsername1(), chat.getUsername2(),
                    Date.from(now.toInstant().minusSeconds(3600))) >= 60) {
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                        "Too many messages to this session participant");
            }
        }

        attachVerifiedReply(chat);
        Chat saved = saveChatMessage(chat, new Date());
        createChatNotification(saved);
        eventPublisher.publishEvent(new ChatMessageCreatedEvent(saved));
        return saved;
    }


    /**
     * Resolve quoted messages ONLY after friendship/block authorization and
     * ONLY within the authenticated direct conversation. Never trust quoted
     * author or text from a client. Persist a snapshot so history pagination
     * still renders the quote when the original message is outside the page.
     */
    private void attachVerifiedReply(Chat chat) {
        Long parentId = chat.getReplyToMessageId();
        if (parentId == null) return;
        if (parentId <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid reply message");
        }
        Chat parent = chatRepository.findById(parentId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "Invalid reply message"));
        boolean forward = chat.getUsername1().equals(parent.getUsername1())
                && chat.getUsername2().equals(parent.getUsername2());
        boolean reverse = chat.getUsername1().equals(parent.getUsername2())
                && chat.getUsername2().equals(parent.getUsername1());
        if (!forward && !reverse) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid reply message");
        }
        chat.setReplyToSender(parent.getUsername1());
        chat.setReplyToText(parent.getText());
    }

    private Chat saveChatMessage(Chat chat, Date date) {
        chat.setDate(date);
        chatRepository.save(chat);
        return chat;
    }

    /** The chat keeps its original GIF envelope. Alerts only store a safe summary. */
    static String notificationPreview(String message) {
        return ChatMessagePreview.forText(message);
    }

    private void createChatNotification(Chat chat) {
        Notifications notification = new Notifications();
        notification.setSubject("Nova mensagem de " + chat.getUsername1());
        notification.setMessage(ChatMessagePreview.forMessage(chat));
        notification.setGreeting("");
        notification.setSignature("");
        notification.setCreatedAt(Instant.now().toString());
        notification.setFriendRequest(false);
        notification.setUpdateProfile(false);
        notification.setSessionInvite(false);
        notification.setNormalMessage(true);
        notification.setToken(null);
        notification.setUsername(chat.getUsername2());
        notification.setRelatedUsername(chat.getUsername1());
        notification.setType(NotificationType.CHAT_MESSAGE);
        notification.setSessionId(null);
        notification.setRead(false);
        boolean enabled = preferenceService == null ||
                preferenceService.allowsInApp(notification.getUsername(), notification);
        boolean muted = muteService != null && muteService.silenced(
                notification.getUsername(), "direct",
                chat.getUsername1().toLowerCase(java.util.Locale.ROOT));
        if (enabled && !muted) {
            Notifications saved = notificationsRepository.save(notification);
            // Phone alert after commit; MobilePushDeliveryService re-checks preferences and mutes.
            if (saved != null && saved.getId() != null) {
                eventPublisher.publishEvent(new com.example.desporto24.service.MobilePushDeliveryService.StoredNotification(
                        saved.getUsername(), saved.getId(), NotificationType.CHAT_MESSAGE.name(),
                        null, null, saved.getRelatedUsername(), true));
            }
        }
    }

    @Override
    @Transactional
    public Chat editMessage(String actor, String peer, Long messageId, String text) {
        Chat message = ownedMessage(actor, peer, messageId);
        String normalized = com.example.desporto24.service.ChatMessageMutationPolicy.editText(
                text, message.getDate() == null ? null : message.getDate().toInstant(),
                Instant.now(), message.getDeletedAt(), message.getAttachmentKey() != null);
        message.setText(normalized);
        message.setEditedAt(Instant.now());
        chatRepository.saveAndFlush(message);
        eventPublisher.publishEvent(new ChatMessageCreatedEvent(message));
        return message;
    }

    @Override
    @Transactional
    public Chat deleteMessage(String actor, String peer, Long messageId) {
        Chat message = ownedMessage(actor, peer, messageId);
        com.example.desporto24.service.ChatMessageMutationPolicy.requireNotDeleted(message.getDeletedAt());
        java.util.List<String> keys = new java.util.ArrayList<>();
        if (message.getAttachmentKey() != null) keys.add(message.getAttachmentKey());
        if (message.getExtraAttachments() != null) {
            for (var file : message.getExtraAttachments())
                if (file != null && file.getStorageKey() != null) keys.add(file.getStorageKey());
        }
        if (!keys.isEmpty() && privateChatDeletionOutbox == null)
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Private chat cleanup unavailable");
        String alertText = ChatMessagePreview.forMessage(message);
        message.setText("");
        message.setDeletedAt(Instant.now());
        chatRepository.saveAndFlush(message);
        redactDeletedMessageAlerts(message, alertText);
        // Historical reply snapshots may quote this text. Redact them too.
        chatRepository.redactRepliesToDeleted(message.getId(), "[message deleted]");
        // In the same transaction as the tombstone; never lose a deletion on crash.
        if (!keys.isEmpty()) privateChatDeletionOutbox.enqueueAll(keys);
        eventPublisher.publishEvent(new ChatMessageCreatedEvent(message));
        // Its phone alert leaves the recipient's notification tray (after commit).
        eventPublisher.publishEvent(new com.example.desporto24.service.MobilePushDeliveryService.ChatMessageDeleted(
                java.util.List.of(message.getUsername2()), "direct", message.getUsername1()));
        return message;
    }

    /** The unread «Nova mensagem» alert that showed this text now says it was deleted (never keeps the text). */
    private void redactDeletedMessageAlerts(Chat message, String alertText) {
        if (notificationsRepository == null || alertText == null) return;
        try {
            var alerts = notificationsRepository.findByUsernameIgnoreCaseAndRelatedUsernameIgnoreCaseAndTypeAndReadFalse(
                    message.getUsername2(), message.getUsername1(), NotificationType.CHAT_MESSAGE);
            for (var alert : alerts) {
                if (alertText.equals(alert.getMessage())) {
                    alert.setMessage("Mensagem apagada");
                    notificationsRepository.save(alert);
                }
            }
        } catch (RuntimeException ignored) { /* the deletion itself must never fail because of an alert */ }
    }

    private Chat ownedMessage(String actor, String peer, Long messageId) {
        Friend friend = requireFriendship(actor, peer);
        if (friend.isChatBlocked()) throw new ChatBlockedException(CHAT_BLOCKED);
        if (messageId == null || messageId <= 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Message not found");
        }
        Chat message = chatRepository.findById(messageId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Message not found"));
        if (!actor.equalsIgnoreCase(message.getUsername1())
                || !peer.equalsIgnoreCase(message.getUsername2())) {
            throw new AccessDeniedException("Only the message author may change this message");
        }
        return message;
    }

    @Override
    public List<Chat> findChatMessages(String sender, String recipient) {
        requireFriendship(sender, recipient);
        java.util.Optional<java.time.Instant> cleared = clearedAt(sender, recipient);
        if (cleared.isPresent())
            return chatRepository.findConversationAfter(sender, recipient, java.util.Date.from(cleared.get()));
        return chatRepository.findConversation(sender, recipient);
    }

    @Override
    public Page<Chat> findChatMessagesPage(String sender, String recipient, int page, int size) {
        requireFriendship(sender, recipient);
        PageRequest request = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "date").and(Sort.by(Sort.Direction.DESC, "id")));
        java.util.Optional<java.time.Instant> cleared = clearedAt(sender, recipient);
        if (cleared.isPresent())
            return chatRepository.findConversationPageAfter(sender, recipient, java.util.Date.from(cleared.get()), request);
        return chatRepository.findConversationPage(sender, recipient, request);
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.service.ConversationPreferenceService conversationPreferences;

    /** "Apagar para mim" hides the earlier history from this user only. */
    private java.util.Optional<java.time.Instant> clearedAt(String me, String peer) {
        if (conversationPreferences == null) return java.util.Optional.empty();
        try {
            return conversationPreferences.clearedAt(me, "direct", peer);
        } catch (RuntimeException unavailable) {
            return java.util.Optional.empty();
        }
    }

    @Override
    public Friend getChatInfo(String firstUsername, String secondUsername) {
        return requireFriendship(firstUsername, secondUsername);
    }

    private Friend requireFriendship(String firstUsername, String secondUsername) {
        Profile first = profileRepository.findUserByUsername(firstUsername)
                .orElseThrow(() -> new AccessDeniedException("Friendship not found"));
        Profile second = profileRepository.findUserByUsername(secondUsername)
                .orElseThrow(() -> new AccessDeniedException("Friendship not found"));

        userBlockService.ensureInteractionAllowed(first, second);

        return friendRepository.findConnection(first.getId(), second.getId())
                .orElseGet(() -> {
                    // This is an ephemeral conversation permission, not a saved friendship.
                    // A fresh server-side session check is required for every read/write/call.
                    if (sessionContactAccess != null
                            && sessionContactAccess.mayContact(first.getUsername(), second.getUsername())) {
                        return new Friend(); // Unblocked session contact; never persisted.
                    }
                    // Accepted message request, the other person follows them, or a shared community.
                    if (messageRequests != null && messageRequests.directlyAllowed(first, second)) {
                        return new Friend(); // Conversation permission only; not a friendship.
                    }
                    throw new AccessDeniedException("Users are not friends or session contacts");
                });
    }
}
