package com.example.desporto24.websocket;

import com.example.desporto24.model.Profile;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.service.SessionGuestRequestService;
import com.example.desporto24.service.interfaces.SessionService;
import com.example.desporto24.utility.JWTokenProvider;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * Live «who is going» for one game: a content-free {"type":"SESSION_CHANGED","sessionId":N} signal
 * whenever its players or guests change. Clients reload through their normal HTTP endpoints, which
 * keep doing the authorization. Watching needs the same right as reading the game:
 * the invitation link token (people without an account), a signed-in account that can open the game,
 * or nothing at all for public games.
 */
@Component
public class SessionLiveGateway extends TextWebSocketHandler {
    static final int MAX_FRAME_CHARS = 2048;
    static final int MAX_WATCHES_PER_SOCKET = 4;

    private static volatile SessionLiveGateway instance;

    private final JWTokenProvider jwt;
    private final ProfileRepository profiles;
    private final SessionService sessions;
    private final SessionGuestRequestService guests;
    private final ObjectMapper mapper = new ObjectMapper();
    final ConcurrentHashMap<Long, Set<WebSocketSession>> watchers = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Set<Long>> watchedBySocket = new ConcurrentHashMap<>();

    public SessionLiveGateway(JWTokenProvider jwt, ProfileRepository profiles,
                              @Lazy SessionService sessions, @Lazy SessionGuestRequestService guests) {
        this.jwt = jwt;
        this.profiles = profiles;
        this.sessions = sessions;
        this.guests = guests;
        instance = this;
    }

    /** Called by the entity listener: signals after the transaction commits, so clients read the new data. */
    public static void changed(Long sessionId) {
        SessionLiveGateway gateway = instance;
        if (gateway == null || sessionId == null) return;
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { gateway.publish(sessionId); }
            });
        } else {
            gateway.publish(sessionId);
        }
    }

    void publish(Long sessionId) {
        Set<WebSocketSession> sockets = watchers.get(sessionId);
        if (sockets == null || sockets.isEmpty()) return;
        String wire = "{\"type\":\"SESSION_CHANGED\",\"sessionId\":" + sessionId + "}";
        for (WebSocketSession socket : sockets) {
            try { send(socket, wire); } catch (IOException | RuntimeException ignored) { /* a broken socket never fails a save */ }
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession socket, TextMessage message) throws Exception {
        if (message.getPayloadLength() > MAX_FRAME_CHARS) { socket.close(CloseStatus.TOO_BIG_TO_PROCESS); return; }
        JsonNode payload;
        try { payload = mapper.readTree(message.getPayload()); }
        catch (com.fasterxml.jackson.core.JsonProcessingException malformed) { socket.close(CloseStatus.BAD_DATA); return; }
        if (payload == null || !payload.isObject() || !"WATCH".equals(payload.path("type").asText(""))
                || !payload.path("sessionId").canConvertToLong()) {
            socket.close(CloseStatus.BAD_DATA);
            return;
        }
        long sessionId = payload.path("sessionId").asLong();
        Set<Long> mine = watchedBySocket.computeIfAbsent(socket.getId(), id -> new CopyOnWriteArraySet<>());
        if (!mine.contains(sessionId) && mine.size() >= MAX_WATCHES_PER_SOCKET) {
            send(socket, "{\"type\":\"WATCH_REFUSED\",\"sessionId\":" + sessionId + "}");
            return;
        }
        if (!mayRead(sessionId, payload.path("guestToken").asText(""), payload.path("token").asText(""))) {
            send(socket, "{\"type\":\"WATCH_REFUSED\",\"sessionId\":" + sessionId + "}");
            return;
        }
        mine.add(sessionId);
        watchers.computeIfAbsent(sessionId, id -> new CopyOnWriteArraySet<>()).add(socket);
        send(socket, "{\"type\":\"WATCHING\",\"sessionId\":" + sessionId + "}");
    }

    /** Same rules as the HTTP reads; fails closed on any error. */
    boolean mayRead(long sessionId, String guestToken, String accountToken) {
        try {
            if (!guestToken.isBlank()) { guests.preview(sessionId, guestToken); return true; }
            if (!accountToken.isBlank()) {
                String username = jwt.getSubject(accountToken);
                Profile profile = profiles.findUserByUsername(username).orElse(null);
                if (profile == null || profile.getModerationSuspendedAt() != null
                        || !Boolean.TRUE.equals(profile.getEnabled()) || Boolean.FALSE.equals(profile.getNotLocked())
                        || profile.getTokenVersion() != jwt.getTokenVersion(accountToken)
                        || !jwt.isTokenValid(username, accountToken)) return false;
                sessions.getById(sessionId, username);
                return true;
            }
            sessions.publicPreview(sessionId);
            return true;
        } catch (RuntimeException denied) {
            return false;
        }
    }

    private void send(WebSocketSession socket, String wire) throws IOException {
        synchronized (socket) {
            if (socket.isOpen()) socket.sendMessage(new TextMessage(wire));
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession socket, CloseStatus status) {
        Set<Long> mine = watchedBySocket.remove(socket.getId());
        if (mine == null) return;
        for (Long sessionId : mine) {
            Set<WebSocketSession> sockets = watchers.get(sessionId);
            if (sockets == null) continue;
            sockets.remove(socket);
            if (sockets.isEmpty()) watchers.remove(sessionId, sockets);
        }
    }
}
