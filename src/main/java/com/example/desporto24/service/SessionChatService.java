package com.example.desporto24.service;

import com.example.desporto24.enumeration.ParticipantState;
import com.example.desporto24.enumeration.SessionStatus;
import com.example.desporto24.enumeration.SessionProblemType;
import com.example.desporto24.exception.SessionNotFound;
import com.example.desporto24.exception.UserNotFoundException;
import com.example.desporto24.model.Profile;
import com.example.desporto24.model.Session;
import com.example.desporto24.model.dto.session.SessionMessageResponse;
import com.example.desporto24.model.session.SessionMessage;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.SessionRepository;
import com.example.desporto24.repository.session.SessionMessageRepository;
import com.example.desporto24.repository.session.SessionParticipantRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.example.desporto24.websocket.SessionChatMessageCreatedEvent;
import com.example.desporto24.storage.PrivateChatFileStorage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.multipart.MultipartFile;

import static com.example.desporto24.constant.UserImplConstant.NO_USER_FOUND_BY_USERNAME;

@Service
@RequiredArgsConstructor
public class SessionChatService {

    private final SessionRepository sessionRepository;
    private final ProfileRepository profileRepository;
    private final SessionParticipantRepository participantRepository;
    private final SessionMessageRepository messageRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final SessionGuestRequestService guestRequestService;

    @Autowired(required = false)
    private PrivateChatFileStorage privateChatStorage;

    @Autowired(required = false)
    private PrivateChatDeletionOutbox privateChatDeletionOutbox;

    /**
     * Keep guest access separate from the authenticated GET endpoint. A public
     * WhatsApp invitation can never read messages without its own approved RSVP.
     */
    @Transactional(readOnly = true)
    public List<SessionMessageResponse> guestMessages(Long sessionId,String receipt) {
        Session session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new SessionNotFound("Session not found"));
        guestRequestService.requireApprovedChatGuest(sessionId,receipt);
        if (!isChatOpen(session,Instant.now())) {
            throw new AccessDeniedException("Session chat is closed");
        }
        return messageRepository.findBySessionIdOrderByCreatedAtAsc(sessionId)
                .stream().map(this::toResponse).toList();
    }

    @Transactional
    public SessionMessageResponse guestPost(Long sessionId,String receipt,String body) {
        // Shares the session lock used by cancellation/removal and member posting.
        Session session = sessionRepository.findByIdForUpdate(sessionId)
                .orElseThrow(() -> new SessionNotFound("Session not found"));
        var guest = guestRequestService.requireApprovedChatGuest(sessionId,receipt);
        if (!isChatOpen(session,Instant.now())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Session chat is closed");
        }
        String normalized = body==null ? "" : body.trim();
        if (normalized.isBlank() || normalized.length()>2000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid message body");
        }
        SessionMessage saved = messageRepository.save(SessionMessage.builder()
                .session(session).senderGuestRequest(guest).body(normalized)
                .createdAt(Instant.now()).build());
        SessionMessageResponse response = toResponse(saved);
        // Only active authenticated accounts have private WebSocket destinations;
        // anonymous guests refresh via verified, receipt-gated POST reads.
        eventPublisher.publishEvent(new SessionChatMessageCreatedEvent(
                response,realtimeRecipients(session)));
        return response;
    }

    @Transactional(readOnly = true)
    public List<SessionMessageResponse> messages(Long sessionId, String username) {
        Session session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new SessionNotFound("Session not found"));
        Profile actor = profileRepository.findUserByUsername(username)
                .orElseThrow(() -> new UserNotFoundException(NO_USER_FOUND_BY_USERNAME));

        requireChatAccess(session, actor);
        if (!isChatOpen(session, Instant.now())) {
            throw new AccessDeniedException("Session chat is available only before the game");
        }

        return messageRepository.findBySessionIdOrderByCreatedAtAsc(sessionId)
                .stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional
    public SessionMessageResponse post(Long sessionId, String body, String username) {
        return post(sessionId, body, username, null);
    }

    @Transactional
    public SessionMessageResponse post(Long sessionId, String body, String username, Long replyToMessageId) {
        // Serialize with cancellation/completion so closed sessions cannot receive new messages.
        Session session = sessionRepository.findByIdForUpdate(sessionId)
                .orElseThrow(() -> new SessionNotFound("Session not found"));
        Profile actor = profileRepository.findUserByUsername(username)
                .orElseThrow(() -> new UserNotFoundException(NO_USER_FOUND_BY_USERNAME));

        requireChatAccess(session, actor);
        if (!isChatOpen(session, Instant.now())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Session chat is available only before the game");
        }

        String normalized = body == null ? "" : body.trim();
        if (normalized.isBlank()) {
            throw new IllegalArgumentException("Message body is required");
        }
        if (normalized.length() > 2000) {
            throw new IllegalArgumentException("Message body must not exceed 2000 characters");
        }

        SessionMessage quoted = null;
        if (replyToMessageId != null) {
            if (replyToMessageId <= 0) {
                throw new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.BAD_REQUEST, "Invalid reply message");
            }
            quoted = messageRepository.findById(replyToMessageId)
                    .orElseThrow(() -> new org.springframework.web.server.ResponseStatusException(
                            org.springframework.http.HttpStatus.BAD_REQUEST, "Invalid reply message"));
            if (!sessionId.equals(quoted.getSession().getId())) {
                throw new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.BAD_REQUEST, "Invalid reply message");
            }
        }

        SessionMessage saved = messageRepository.save(SessionMessage.builder()
                .session(session)
                .senderProfile(actor)
                .body(normalized)
                .replyToMessageId(quoted == null ? null : quoted.getId())
                .replyToSender(quoted == null ? null : senderName(quoted))
                .replyToText(quoted == null ? null : quoted.getBody())
                .createdAt(Instant.now())
                .build());

        SessionMessageResponse response = toResponse(saved);
        eventPublisher.publishEvent(new SessionChatMessageCreatedEvent(
                response,
                realtimeRecipients(session)
        ));

        return response;
    }

    @Transactional
    public SessionMessageResponse editMessage(Long sessionId, Long messageId, String body, String username) {
        Session session = sessionRepository.findByIdForUpdate(sessionId)
                .orElseThrow(() -> new SessionNotFound("Session not found"));
        Profile actor = profileRepository.findUserByUsername(username)
                .orElseThrow(() -> new UserNotFoundException(NO_USER_FOUND_BY_USERNAME));
        requireChatAccess(session, actor);
        if (!isChatOpen(session, Instant.now())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Session chat is closed");
        }
        SessionMessage message = ownedMessage(session, messageId, actor);
        message.setBody(ChatMessageMutationPolicy.editText(body, message.getCreatedAt(),
                Instant.now(), message.getDeletedAt(), message.getAttachmentKey() != null));
        message.setEditedAt(Instant.now());
        messageRepository.saveAndFlush(message);
        SessionMessageResponse response = toResponse(message);
        eventPublisher.publishEvent(new SessionChatMessageCreatedEvent(response, realtimeRecipients(session)));
        return response;
    }

    @Transactional
    public SessionMessageResponse deleteMessage(Long sessionId, Long messageId, String username) {
        Session session = sessionRepository.findByIdForUpdate(sessionId)
                .orElseThrow(() -> new SessionNotFound("Session not found"));
        Profile actor = profileRepository.findUserByUsername(username)
                .orElseThrow(() -> new UserNotFoundException(NO_USER_FOUND_BY_USERNAME));
        requireChatAccess(session, actor);
        if (!isChatOpen(session, Instant.now())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Session chat is closed");
        }
        SessionMessage message = ownedMessage(session, messageId, actor);
        ChatMessageMutationPolicy.requireNotDeleted(message.getDeletedAt());
        // Capture the server-owned keys before marking the message deleted.
        // Never delete objects before the DB commit: rollback must retain media.
        java.util.List<String> attachmentKeys = new java.util.ArrayList<>();
        if (message.getAttachmentKey() != null) attachmentKeys.add(message.getAttachmentKey());
        if (message.getExtraAttachments() != null) {
            for (var attachment : message.getExtraAttachments()) {
                if (attachment != null && attachment.getStorageKey() != null)
                    attachmentKeys.add(attachment.getStorageKey());
            }
        }
        message.setBody("");
        message.setDeletedAt(Instant.now());
        messageRepository.saveAndFlush(message);
        messageRepository.redactRepliesToDeleted(sessionId, messageId, "[message deleted]");
        if (!attachmentKeys.isEmpty()) {
            if (privateChatDeletionOutbox == null)
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                        "Private chat cleanup is unavailable");
            // Enqueue in the same DB transaction as the tombstone. Rollback
            // removes the queue rows as well as reverting the message deletion.
            privateChatDeletionOutbox.enqueueAll(attachmentKeys);
        }
        SessionMessageResponse response = toResponse(message);
        var recipients = realtimeRecipients(session);
        eventPublisher.publishEvent(new SessionChatMessageCreatedEvent(response, recipients));
        // The deleted text leaves the players' notification trays too.
        eventPublisher.publishEvent(new MobilePushDeliveryService.ChatMessageDeleted(
                recipients.stream().filter(u -> u != null && !u.equalsIgnoreCase(actor.getUsername())).toList(),
                "session", String.valueOf(sessionId)));
        return response;
    }

    private SessionMessage ownedMessage(Session session, Long messageId, Profile actor) {
        if (messageId == null || messageId <= 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Message not found");
        }
        SessionMessage message = messageRepository.findById(messageId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Message not found"));
        if (!session.getId().equals(message.getSession().getId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Message not found");
        }
        if (message.getSenderProfile()==null
                || !actor.getId().equals(message.getSenderProfile().getId())) {
            throw new AccessDeniedException("Only the message author may change this message");
        }
        return message;
    }

    /**
     * Session attachments are available only while the session is OPEN,
     * and only to its organizer and active participants.
     */
    @Transactional(readOnly = true)
    public boolean attachmentsAvailable(Long sessionId, String username) {
        Session session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new SessionNotFound("Session not found"));
        Profile actor = profileRepository.findUserByUsername(username)
                .orElseThrow(() -> new UserNotFoundException(NO_USER_FOUND_BY_USERNAME));
        requireChatAccess(session, actor);
        return isChatOpen(session, Instant.now())
                && privateChatStorage != null && privateChatStorage.isConfigured();
    }

    /**
     * Uses the same row lock as text posting and session cancellation. Recheck
     * kickoff AFTER upload: a slow object store must not reopen a closed chat.
     */
    @Transactional
    public SessionMessageResponse postAttachment(Long sessionId, MultipartFile file,
            String caption, String username, Long replyToMessageId) {
        return postAttachments(sessionId, List.of(file), caption, username, replyToMessageId);
    }

    @Transactional
    public SessionMessageResponse postAttachments(Long sessionId, List<MultipartFile> uploads,
            String caption, String username, Long replyToMessageId) {
        Session session = sessionRepository.findByIdForUpdate(sessionId)
                .orElseThrow(() -> new SessionNotFound("Session not found"));
        Profile actor = profileRepository.findUserByUsername(username)
                .orElseThrow(() -> new UserNotFoundException(NO_USER_FOUND_BY_USERNAME));
        requireChatAccess(session, actor);
        if (!isChatOpen(session, Instant.now())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Session chat is available only before the game");
        }
        if (privateChatStorage == null)
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Private chat attachment storage is unavailable");
        String body = caption == null ? "" : caption.trim();
        if (body.length() > 2000 || replyToMessageId != null && replyToMessageId <= 0)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid attachment message");
        SessionMessage quoted = null;
        if (replyToMessageId != null) {
            quoted = messageRepository.findById(replyToMessageId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                            "Invalid reply message"));
            if (!sessionId.equals(quoted.getSession().getId()))
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid reply message");
        }
        var batch = PrivateChatAttachmentBatch.store(privateChatStorage, uploads);
        var first = batch.first();
        try {
            if (!isChatOpen(session, Instant.now()))
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Session chat closed while uploading attachment");
            SessionMessage saved = messageRepository.save(SessionMessage.builder()
                    .session(session).senderProfile(actor)
                    .body(body.isEmpty() ? "📎 " + first.name() : body)
                    .replyToMessageId(quoted == null ? null : quoted.getId())
                    .replyToSender(quoted == null ? null : senderName(quoted))
                    .replyToText(quoted == null ? null : quoted.getBody())
                    .attachmentKey(first.key()).attachmentName(first.name())
                    .attachmentMimeType(first.mime()).attachmentSize(first.size())
                    .extraAttachments(new java.util.ArrayList<>(batch.extras()))
                    .createdAt(Instant.now()).build());
            messageRepository.flush();
            SessionMessageResponse response = toResponse(saved);
            eventPublisher.publishEvent(new SessionChatMessageCreatedEvent(
                    response, realtimeRecipients(session)));
            return response;
        } catch (RuntimeException failure) {
            PrivateChatAttachmentBatch.cleanup(privateChatStorage, batch.files(), failure);
            throw failure;
        }
    }

    /** Never expose attachments after kickoff, even to a former participant. */
    @Transactional(readOnly = true)
    public ChatAttachmentContent downloadAttachment(Long sessionId, Long messageId, String username) {
        Session session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new SessionNotFound("Session not found"));
        Profile actor = profileRepository.findUserByUsername(username)
                .orElseThrow(() -> new UserNotFoundException(NO_USER_FOUND_BY_USERNAME));
        requireChatAccess(session, actor);
        if (!isChatOpen(session, Instant.now())) {
            throw new AccessDeniedException("Session chat is available only before the game");
        }
        if (messageId == null || messageId <= 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Chat attachment not found");
        }
        SessionMessage message = messageRepository.findById(messageId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Chat attachment not found"));
        if (!sessionId.equals(message.getSession().getId()) || message.getAttachmentKey() == null || message.getDeletedAt() != null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Chat attachment not found");
        }
        if (privateChatStorage == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Private chat attachment storage is unavailable");
        }
        return new ChatAttachmentContent(privateChatStorage.read(message.getAttachmentKey()),
                message.getAttachmentMimeType(), message.getAttachmentName());
    }

    @Transactional(readOnly = true)
    public ChatAttachmentContent downloadAttachmentAt(Long sessionId, Long messageId,
            int index, String username) {
        if (index == 0) return downloadAttachment(sessionId, messageId, username);
        if (index < 1 || index >= PrivateChatAttachmentBatch.MAX_FILES
                || messageId == null || messageId <= 0)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Chat attachment not found");
        Session session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new SessionNotFound("Session not found"));
        Profile actor = profileRepository.findUserByUsername(username)
                .orElseThrow(() -> new UserNotFoundException(NO_USER_FOUND_BY_USERNAME));
        requireChatAccess(session, actor);
        if (!isChatOpen(session, Instant.now()))
            throw new AccessDeniedException("Session chat is available only before the game");
        SessionMessage entry = messageRepository.findById(messageId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Chat attachment not found"));
        if (!sessionId.equals(entry.getSession().getId()) || entry.getDeletedAt() != null
                || entry.getAttachmentKey() == null || entry.getExtraAttachments() == null
                || index > entry.getExtraAttachments().size())
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Chat attachment not found");
        var item = entry.getExtraAttachments().get(index - 1);
        if (item == null || item.getStorageKey() == null || item.getStorageKey().isBlank()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Chat attachment not found");
        }
        if (privateChatStorage == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Private chat attachment storage is unavailable");
        }
        return new ChatAttachmentContent(privateChatStorage.read(item.getStorageKey()),
                item.getMimeType(), item.getFilename());
    }

    public record ChatAttachmentContent(byte[] content, String mimeType, String filename) {}

    /**
     * Resolve from committed session membership immediately before realtime fanout.
     * Do not deliver new messages to removed players or after kickoff/cancellation.
     */
    @Transactional(readOnly = true, propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public Set<String> currentRealtimeRecipients(Long sessionId) {
        if (sessionId == null || sessionId <= 0) return Set.of();
        Session session = sessionRepository.findById(sessionId).orElse(null);
        if (session == null || !isChatOpen(session, Instant.now())) return Set.of();
        return realtimeRecipients(session);
    }

    private Set<String> realtimeRecipients(Session session) {
        Set<String> recipients = new LinkedHashSet<>();

        if (session.getProfile() != null && session.getProfile().getUsername() != null) {
            recipients.add(session.getProfile().getUsername());
        }

        participantRepository
                .findBySessionIdAndStateOrderByJoinedAtAsc(session.getId(), ParticipantState.ACTIVE)
                .stream()
                .map(participant -> participant.getProfile().getUsername())
                .filter(username -> username != null && !username.isBlank())
                .forEach(recipients::add);

        return recipients;
    }

    static boolean isChatOpen(Session session, Instant now) {
        if (session.getStatus() == SessionStatus.COMPLETED
                || session.getStatus() == SessionStatus.CANCELLED
                || session.getProblemType() == SessionProblemType.NOT_OCCURRED
                || Boolean.FALSE.equals(session.getEnabled())) {
            return false;
        }

        // Session chat exists only before kick-off. Missing dates fail closed.
        return session.getGameDate() != null
                && session.getGameDate().toInstant().isAfter(now);
    }

    private void requireChatAccess(Session session, Profile actor) {
        boolean creator = session.getProfile() != null
                && session.getProfile().getId().equals(actor.getId());
        boolean participant = participantRepository.existsBySessionIdAndProfileIdAndState(
                session.getId(), actor.getId(), ParticipantState.ACTIVE);

        if (!creator && !participant) {
            throw new AccessDeniedException("Session chat is limited to participants");
        }
    }

    /** A guest who later linked the place to their Jynlo account shows as that account (and opens its profile). */
    private static com.example.desporto24.model.Profile linkedAccount(SessionMessage message) {
        var guest = message.getSenderGuestRequest();
        return guest == null ? null : guest.getLinkedProfile();
    }

    private String senderName(SessionMessage message) {
        if (linkedAccount(message) != null) return linkedAccount(message).getUsername();
        if (message.getSenderGuestRequest()!=null)
            return message.getSenderGuestRequest().getDisplayName();
        return message.getSenderProfile()==null ? null : message.getSenderProfile().getUsername();
    }

    private SessionMessageResponse toResponse(SessionMessage message) {
        return new SessionMessageResponse(
                message.getId(),
                message.getSession().getId(),
                senderName(message),
                message.getBody(),
                message.getCreatedAt(),
                message.getReplyToMessageId(),
                message.getReplyToSender(),
                message.getReplyToText(),
                message.getAttachmentName(),
                message.getAttachmentMimeType(),
                message.getAttachmentSize(),
                message.getEditedAt(),
                message.getDeletedAt(),
                message.getSenderGuestRequest()!=null && linkedAccount(message)==null,
                message.getDeletedAt() != null ? java.util.List.of() :
                        PrivateChatAttachmentBatch.metadata(message.getAttachmentName(),
                            message.getAttachmentMimeType(), message.getAttachmentSize(),
                            message.getExtraAttachments())
        );
    }
}
