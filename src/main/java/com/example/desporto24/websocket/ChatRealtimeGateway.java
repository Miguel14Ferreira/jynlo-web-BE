package com.example.desporto24.websocket;

import com.example.desporto24.model.Chat;
import com.example.desporto24.model.Profile;
import com.example.desporto24.model.dto.session.SessionMessageResponse;
import com.example.desporto24.model.dto.community.CommunityTimelineEntryResponse;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.utility.JWTokenProvider;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.util.Set;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;

@Component
public class ChatRealtimeGateway extends TextWebSocketHandler {

    private final JWTokenProvider jwtTokenProvider;
    private final ProfileRepository profileRepository;
    private final com.example.desporto24.service.ChatTypingService typingService;
    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    public ChatRealtimeGateway(
            JWTokenProvider jwtTokenProvider,
            ProfileRepository profileRepository,
            com.example.desporto24.service.ChatTypingService typingService) {
        this.jwtTokenProvider = jwtTokenProvider;
        this.profileRepository = profileRepository;
        this.typingService = typingService;
    }

    private final ConcurrentHashMap<String, Set<WebSocketSession>> sessionsByUsername =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> usernameBySessionId =
            new ConcurrentHashMap<>();
    // Version observed at AUTH. A logout, reset, role change or suspension
    // increments the persisted version; old sockets must not receive events.
    private final ConcurrentHashMap<String, Long> versionBySessionId =
            new ConcurrentHashMap<>();

    // In-memory, socket-scoped abuse protection; never persisted.
    private final ConcurrentHashMap<String, Long> lastTypingAtBySocket = new ConcurrentHashMap<>();

    // Chat frames carry only AUTH and short typing signals. Reject oversized
    // frames before JSON parsing to cap per-connection memory/CPU exposure.
    private static final int MAX_CLIENT_FRAME_CHARS = 8192;

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        if (message.getPayloadLength() > MAX_CLIENT_FRAME_CHARS) {
            session.close(CloseStatus.TOO_BIG_TO_PROCESS);
            return;
        }
        JsonNode payload;
        try {
            payload = objectMapper.readTree(message.getPayload());
        } catch (com.fasterxml.jackson.core.JsonProcessingException malformed) {
            session.close(CloseStatus.BAD_DATA);
            return;
        }
        if (payload == null || !payload.isObject() || !payload.path("type").isTextual()) {
            session.close(CloseStatus.BAD_DATA);
            return;
        }
        String type = payload.path("type").asText("");

        if (!"AUTH".equals(type)) {
            String actor = usernameBySessionId.get(session.getId());
            if (actor == null || !isCurrentAuthenticatedSession(session)) {
                closeRevokedSession(session);
                return;
            }
            if ("CHAT_TYPING".equals(type)) handleTyping(session, actor, payload);
            return;
        }

        // One socket is bound to one account. Re-authentication on the same
        // connection must never leave this socket subscribed to two users.
        if (usernameBySessionId.containsKey(session.getId())) {
            session.close(CloseStatus.NOT_ACCEPTABLE.withReason("Reconnect to change account"));
            return;
        }
        String token = payload.path("token").asText("");
        authenticate(session, token);
    }


    /** Broadcast only authenticated, authorized, rate-limited ephemeral presence. */
    private void handleTyping(WebSocketSession origin, String actor, JsonNode payload) {
        if (payload.toString().length() > 256
                || !payload.path("active").isBoolean()) return;
        String kind = payload.path("kind").asText("");
        String id = payload.path("id").asText("");
        if (kind.length() > 16 || id.isBlank() || id.length() > 128) return;
        boolean active = payload.path("active").asBoolean();
        long now = System.currentTimeMillis();
        // At most one typing event per socket per second, including STOP.
        Long prev = lastTypingAtBySocket.put(origin.getId(), now);
        if (prev != null && now - prev < 1000) return;
        try {
            var audience = typingService.authorizedRecipients(actor, kind, id);
            String wire = objectMapper.createObjectNode()
                    .put("type", "CHAT_TYPING")
                    .set("typing", objectMapper.createObjectNode()
                            .put("kind", kind.toLowerCase(Locale.ROOT))
                            .put("conversationId", "direct".equalsIgnoreCase(kind)
                                    ? actor.toLowerCase(Locale.ROOT) : audience.conversationId())
                            .put("username", actor)
                            .put("active", active))
                    .toString();
            for (String username : audience.usernames()) {
                if (username.equalsIgnoreCase(actor)) continue;
                Set<WebSocketSession> sockets = sessionsByUsername.get(username);
                if (sockets == null) continue;
                for (WebSocketSession recipient : sockets) {
                    try { send(recipient, wire); } catch (IOException ignored) { }
                }
            }
        } catch (RuntimeException ignored) {
            // Fail closed: never disclose a conversation's existence or its users.
        }
    }

    private void authenticate(WebSocketSession session, String token) throws IOException {
        try {
            String username = jwtTokenProvider.getSubject(token);
            Profile profile = profileRepository.findUserByUsername(username).orElse(null);

            boolean profileActive = profile != null
                    && profile.getModerationSuspendedAt() == null
                    && !Boolean.FALSE.equals(profile.getNotLocked())
                    && !Boolean.FALSE.equals(profile.getEnabled());

            boolean currentTokenVersion = profile != null
                    && profile.getTokenVersion() == jwtTokenProvider.getTokenVersion(token);

            if (!profileActive
                    || !currentTokenVersion
                    || !jwtTokenProvider.isTokenValid(username, token)) {
                session.close(CloseStatus.NOT_ACCEPTABLE.withReason("Invalid token"));
                return;
            }

            usernameBySessionId.put(session.getId(), username);
            versionBySessionId.put(session.getId(), profile.getTokenVersion());
            sessionsByUsername
                    .computeIfAbsent(username, ignored -> new CopyOnWriteArraySet<>())
                    .add(session);

            send(session, objectMapper.createObjectNode()
                    .put("type", "AUTHENTICATED")
                    .put("username", username)
                    .toString());
        } catch (RuntimeException exception) {
            session.close(CloseStatus.NOT_ACCEPTABLE.withReason("Invalid token"));
        }
    }

    /**
     * A server-confirmed direct read cursor, sent only to the authenticated
     * original sender. The caller must revalidate friendship/blocks. This
     * socket event is emitted after the cursor transaction commits.
     */
    /** True when this user has at least one open realtime connection on this server. */
    public boolean isConnected(String username) {
        if (username == null) return false;
        for (var entry : sessionsByUsername.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(username)) {
                for (WebSocketSession socket : entry.getValue()) if (socket.isOpen()) return true;
            }
        }
        return false;
    }

    public void publishDirectReadReceipt(
            String senderUsername, String readerUsername, long lastReadMessageId) {
        if (senderUsername == null || readerUsername == null
                || senderUsername.equalsIgnoreCase(readerUsername)
                || lastReadMessageId <= 0) return;
        Set<WebSocketSession> sockets = sessionsByUsername.get(senderUsername);
        if (sockets == null || sockets.isEmpty()) return;
        try {
            String payload = objectMapper.createObjectNode()
                    .put("type", "CHAT_READ_RECEIPT")
                    .set("receipt", objectMapper.createObjectNode()
                            .put("peerUsername", readerUsername)
                            .put("lastReadMessageId", lastReadMessageId))
                    .toString();
            for (WebSocketSession socket : sockets) {
                if (!socket.isOpen()) continue;
                try { send(socket, payload); } catch (IOException ignored) { }
            }
        } catch (RuntimeException ignored) {
            // Polling the persisted GET remains the recovery path.
        }
    }

    /**
     * Own read events are private: the original reader already passed the
     * authenticated HTTP access check. Send only to their authenticated
     * WebSocket sessions (not to community topics or message recipients).
     */
    public void publishOwnInboxRead(
            String username, String kind, String conversationId, long lastReadMessageId) {
        if (username == null || username.isBlank()
                || !("direct".equals(kind) || "community".equals(kind)
                    || "session".equals(kind) || "private".equals(kind) || "team".equals(kind))
                || conversationId == null || conversationId.isBlank()
                || lastReadMessageId <= 0) return;
        Set<WebSocketSession> sockets = sessionsByUsername.get(username);
        if (sockets == null || sockets.isEmpty()) return;
        try {
            String payload = objectMapper.createObjectNode()
                    .put("type", "INBOX_OWN_READ_UPDATED")
                    .set("read", objectMapper.createObjectNode()
                            .put("kind", kind)
                            .put("conversationId", conversationId)
                            .put("lastReadMessageId", lastReadMessageId))
                    .toString();
            for (WebSocketSession socket : sockets) {
                if (!socket.isOpen()) continue;
                try { send(socket, payload); } catch (IOException ignored) { }
            }
        } catch (RuntimeException ignored) {
            // WebSocket failures never roll back the committed cursor.
        }
    }

    /**
     * Content-free feed invalidation. Never broadcast post IDs, actors,
     * like totals or private activity to other authenticated accounts.
     * Clients refresh only data they are authorized to read over HTTP.
     */
    /**
     * Content-free notification, dispatched only after a live mutation commits.
     * Clients fetch messages and moderation through their existing authorized
     * HTTP endpoints; no live IDs, blocked users or message content leak here.
     */
    public void publishPersonalLiveInvalidated() {
        final String payload = "{\"type\":\"PERSONAL_LIVE_INVALIDATED\"}";
        for (Set<WebSocketSession> sockets : sessionsByUsername.values()) {
            for (WebSocketSession socket : sockets) {
                try {
                    if (socket.isOpen() && isCurrentAuthenticatedSession(socket)) {
                        send(socket, payload);
                    }
                } catch (IOException | RuntimeException ignored) {
                    // A transient WebSocket failure cannot roll back a saved chat.
                }
            }
        }
    }

    public void publishSocialFeedInvalidated() {
        final String payload = "{\"type\":\"SOCIAL_FEED_INVALIDATED\"}";
        for (Set<WebSocketSession> sockets : sessionsByUsername.values()) {
            for (WebSocketSession socket : sockets) {
                try {
                    if (socket.isOpen() && isCurrentAuthenticatedSession(socket)) {
                        send(socket, payload);
                    }
                } catch (IOException | RuntimeException ignored) {
                    // A stale socket or transient profile lookup must never
                    // turn a committed like into an HTTP error.
                }
            }
        }
    }

    /**
     * Team messages are never sent in WebSocket payloads: only current active
     * members receive a conversation-scoped invalidation signal.
     */
    /** Private community feed update: no post data, delivered to current members only. */
    /** A small "something changed, reload" signal (no data) to these accounts' open sockets. */
    public void publishUserEvent(Set<String> recipients, String type) {
        if (recipients == null || recipients.isEmpty() || type == null || !type.matches("[A-Z_]{3,40}")) return;
        try {
            String payload = objectMapper.createObjectNode().put("type", type).toString();
            for (String username : recipients) {
                if (username == null) continue;
                Set<WebSocketSession> sockets = sessionsByUsername.get(username);
                if (sockets == null) continue;
                for (WebSocketSession socket : sockets) {
                    if (!socket.isOpen() || !isCurrentAuthenticatedSession(socket)) continue;
                    try { send(socket, payload); }
                    catch (IOException | RuntimeException ignored) { }
                }
            }
        } catch (RuntimeException ignored) {
            // A realtime hint must never fail the change that caused it.
        }
    }

    public void publishCommunityFeedInvalidated(Set<String> recipients, Long communityId) {
        if (recipients == null || recipients.isEmpty() || communityId == null || communityId <= 0) return;
        try {
            String payload = objectMapper.createObjectNode()
                    .put("type", "COMMUNITY_FEED_INVALIDATED")
                    .put("communityId", communityId)
                    .toString();
            for (String username : recipients) {
                Set<WebSocketSession> sockets = sessionsByUsername.get(username);
                if (sockets == null) continue;
                for (WebSocketSession socket : sockets) {
                    if (!socket.isOpen() || !isCurrentAuthenticatedSession(socket)) continue;
                    try { send(socket, payload); }
                    catch (IOException | RuntimeException ignored) { }
                }
            }
        } catch (RuntimeException ignored) {
            // Invalidations must never make a committed post fail.
        }
    }

    public void publishTeamContentInvalidated(Set<String> recipients, Long teamId, String kind) {
        if (recipients == null || recipients.isEmpty() || teamId == null || teamId <= 0
                || !("chat".equals(kind) || "feed".equals(kind))) return;
        try {
            String payload = objectMapper.createObjectNode()
                    .put("type", "TEAM_CONTENT_INVALIDATED")
                    .put("teamId", teamId)
                    .put("kind", kind)
                    .toString();
            for (String username : recipients) {
                Set<WebSocketSession> sockets = sessionsByUsername.get(username);
                if (sockets == null) continue;
                for (WebSocketSession socket : sockets) {
                    if (!socket.isOpen()) continue;
                    try { send(socket, payload); } catch (IOException ignored) { }
                }
            }
        } catch (RuntimeException ignored) {
            // Authorization is still required for every history fetch.
        }
    }

    public void publishChatMessage(String username, Chat chat) {
        Set<WebSocketSession> sessions = sessionsByUsername.get(username);
        if (sessions == null || sessions.isEmpty()) {
            return;
        }

        try {
            String payload = objectMapper.createObjectNode()
                    .put("type", "CHAT_MESSAGE")
                    .set("message", objectMapper.valueToTree(chat))
                    .toString();

            for (WebSocketSession session : sessions) {
                if (!session.isOpen()) {
                    continue;
                }
                try {
                    send(session, payload);
                } catch (IOException ignored) {
                    // The persisted chat message remains the source of truth.
                }
            }
        } catch (RuntimeException ignored) {
            // Realtime delivery must never roll back a persisted chat message.
        }
    }

    /** Private group notifications go only to the authenticated current members. */
    public void publishPrivateGroupEvent(Set<String> recipients, Long groupId, Object message) {
        if (recipients == null || recipients.isEmpty() || groupId == null) return;
        try {
            var payload = objectMapper.createObjectNode()
                    .put("type", message == null ? "PRIVATE_GROUP_UPDATED" : "PRIVATE_GROUP_MESSAGE")
                    .put("groupId", groupId);
            if (message != null) payload.set("message", objectMapper.valueToTree(message));
            var wire = payload.toString();
            for (String member : recipients) {
                var sockets = sessionsByUsername.get(member);
                if (sockets == null) continue;
                for (var socket : sockets) {
                    if (!socket.isOpen()) continue;
                    try { send(socket, wire); } catch (IOException ignored) { }
                }
            }
        } catch (RuntimeException ignored) {
            // Persisted group state wins; viewers can still poll on reconnect.
        }
    }

    public void publishSessionChatMessage(
            Set<String> usernames,
            SessionMessageResponse message) {
        if (usernames == null || usernames.isEmpty() || message == null) {
            return;
        }

        try {
            String payload = objectMapper.createObjectNode()
                    .put("type", "SESSION_CHAT_MESSAGE")
                    .set("message", objectMapper.valueToTree(message))
                    .toString();

            for (String username : usernames) {
                Set<WebSocketSession> sessions = sessionsByUsername.get(username);
                if (sessions == null || sessions.isEmpty()) {
                    continue;
                }

                for (WebSocketSession session : sessions) {
                    if (!session.isOpen()) {
                        continue;
                    }
                    try {
                        send(session, payload);
                    } catch (IOException ignored) {
                        // Persisted session chat remains the source of truth.
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // Realtime delivery must never roll back a persisted message.
        }
    }

    /**
     * Send to individual authenticated member sockets, never to a public
     * community topic. Newly removed members are not included in recipients.
     */
    public void publishCommunityChatMessage(
            Set<String> usernames, CommunityTimelineEntryResponse message) {
        if (usernames == null || usernames.isEmpty() || message == null) return;
        try {
            String payload = objectMapper.createObjectNode()
                    .put("type", "COMMUNITY_CHAT_MESSAGE")
                    .set("message", objectMapper.valueToTree(message))
                    .toString();
            for (String username : usernames) {
                Set<WebSocketSession> sessions = sessionsByUsername.get(username);
                if (sessions == null) continue;
                for (WebSocketSession session : sessions) {
                    if (!session.isOpen()) continue;
                    try {
                        send(session, payload);
                    } catch (IOException ignored) {
                        // History remains authoritative when a socket fails.
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // Never roll back a committed message because of realtime failure.
        }
    }

    public void publishChatReaction(Set<String> usernames, ChatReactionChangedEvent reaction) {
        if (usernames == null || usernames.isEmpty() || reaction == null) return;
        try {
            // Project only public reaction fields. The domain event also
            // holds private recipients for server-side fan-out.
            var details = objectMapper.createObjectNode()
                    .put("kind", reaction.kind())
                    .put("conversationId", reaction.conversationId())
                    .put("messageId", reaction.messageId())
                    .put("actorUsername", reaction.actorUsername());
            details.set("counts", objectMapper.valueToTree(reaction.counts()));
            if (reaction.emoji() == null) details.putNull("emoji");
            else details.put("emoji", reaction.emoji());
            String payload = objectMapper.createObjectNode()
                    .put("type", "CHAT_REACTION_CHANGED")
                    .set("reaction", details)
                    .toString();
            for (String username : usernames) {
                Set<WebSocketSession> sockets = sessionsByUsername.get(username);
                if (sockets == null) continue;
                for (WebSocketSession socket : sockets) {
                    if (!socket.isOpen()) continue;
                    try { send(socket, payload); } catch (IOException ignored) { }
                }
            }
        } catch (RuntimeException ignored) { }
    }

    public void publishChatPoll(Set<String> usernames, ChatPollChangedEvent poll) {
        if (usernames == null || usernames.isEmpty() || poll == null) return;
        try {
            var details = objectMapper.createObjectNode()
                    .put("kind", poll.kind())
                    .put("conversationId", poll.conversationId())
                    .put("messageId", poll.messageId())
                    .put("total", poll.total());
            details.set("counts", objectMapper.valueToTree(poll.counts()));
            if (poll.voters() != null) details.set("voters", objectMapper.valueToTree(poll.voters()));
            String payload = objectMapper.createObjectNode()
                    .put("type", "CHAT_POLL_CHANGED")
                    .set("poll", details)
                    .toString();
            for (String username : usernames) {
                Set<WebSocketSession> sockets = sessionsByUsername.get(username);
                if (sockets == null) continue;
                for (WebSocketSession socket : sockets) {
                    if (!socket.isOpen()) continue;
                    try { send(socket, payload); } catch (IOException ignored) { }
                }
            }
        } catch (RuntimeException ignored) { }
    }

    /** Server-side call state only: no LiveKit token or secret goes over the socket. */
    public void publishDirectCallEvent(String caller, String peer, String callId,
            String media, String state, String actor, java.time.Instant expiresAt) {
        if (caller == null || peer == null || callId == null) return;
        try {
            var details = objectMapper.createObjectNode()
                    .put("callId", callId)
                    .put("caller", caller)
                    .put("peer", peer)
                    .put("media", media)
                    .put("status", state)
                    .put("actor", actor)
                    .put("expiresAt", expiresAt.toString());
            String wire = objectMapper.createObjectNode()
                    .put("type", "DIRECT_CALL_EVENT")
                    .set("call", details).toString();
            for (String username : Set.of(caller, peer)) {
                Set<WebSocketSession> sockets = sessionsByUsername.get(username);
                if (sockets == null) continue;
                for (WebSocketSession socket : sockets) {
                    if (!socket.isOpen()) continue;
                    try { send(socket, wire); } catch (IOException ignored) { }
                }
            }
        } catch (RuntimeException ignored) {
            // An unavailable recipient cannot fail the authenticated HTTP request.
        }
    }

    /**
     * A roster update must only reach recipients with current authorization.
     * The call service resolves the ACL before invoking this targeted transport.
     */
    public void publishDirectCallEventTo(String recipient, String caller, String peer,
            String callId, String media, String state, String actor,
            java.time.Instant expiresAt) {
        if (recipient == null || caller == null || peer == null
                || callId == null || expiresAt == null) return;
        try {
            var details = objectMapper.createObjectNode()
                    .put("callId", callId)
                    .put("caller", caller)
                    .put("peer", peer)
                    .put("media", media)
                    .put("status", state)
                    .put("actor", actor)
                    .put("expiresAt", expiresAt.toString());
            String wire = objectMapper.createObjectNode()
                    .put("type", "DIRECT_CALL_EVENT")
                    .set("call", details).toString();
            Set<WebSocketSession> sockets = sessionsByUsername.get(recipient);
            if (sockets == null) return;
            for (WebSocketSession socket : sockets) {
                if (!socket.isOpen()) continue;
                try { send(socket, wire); } catch (IOException ignored) { }
            }
        } catch (RuntimeException ignored) {
            // An unavailable recipient cannot fail the authenticated HTTP request.
        }
    }

    /**
     * Guard both outgoing private events and incoming chat control frames.
     * Authentication at handshake time alone does not revoke already-open sockets
     * after account moderation, password reset, role changes or logout.
     * Fail closed on storage errors; never deliver private data on uncertainty.
     */
    private boolean isCurrentAuthenticatedSession(WebSocketSession session) {
        String username = usernameBySessionId.get(session.getId());
        Long authenticatedVersion = versionBySessionId.get(session.getId());
        if (username == null || authenticatedVersion == null) return false;
        try {
            return profileRepository.findUserByUsername(username)
                    .filter(profile -> profile.getModerationSuspendedAt() == null
                            && Boolean.TRUE.equals(profile.getEnabled())
                            && Boolean.TRUE.equals(profile.getNotLocked())
                            && profile.getTokenVersion() == authenticatedVersion)
                    .isPresent();
        } catch (RuntimeException failedLookup) {
            return false;
        }
    }

    private void closeRevokedSession(WebSocketSession session) throws IOException {
        // The Angular client treats 1003 as a terminal credential failure.
        // 1008 would cause a reconnect loop with the revoked token.
        afterConnectionClosed(session, CloseStatus.NOT_ACCEPTABLE);
        session.close(CloseStatus.NOT_ACCEPTABLE.withReason("Session expired"));
    }

    private void send(WebSocketSession session, String payload) throws IOException {
        synchronized (session) {
            if (!session.isOpen()) return;
            if (!isCurrentAuthenticatedSession(session)) {
                closeRevokedSession(session);
                return;
            }
            session.sendMessage(new TextMessage(payload));
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        lastTypingAtBySocket.remove(session.getId());
        versionBySessionId.remove(session.getId());
        String username = usernameBySessionId.remove(session.getId());
        if (username == null) {
            return;
        }

        Set<WebSocketSession> sessions = sessionsByUsername.get(username);
        if (sessions == null) {
            return;
        }

        sessions.remove(session);
        if (sessions.isEmpty()) {
            sessionsByUsername.remove(username, sessions);
        }
    }
}
