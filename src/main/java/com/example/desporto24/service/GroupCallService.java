package com.example.desporto24.service;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.example.desporto24.repository.ProfileRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Calls in group conversations (communities, games, teams, private groups). One open call per conversation:
 * the first member starts it, other members join and leave when they like, and it ends when the last one leaves.
 * Nobody is rung; the conversation shows that a call is on. Members keep their place with a heartbeat.
 */
@Service
@RequiredArgsConstructor
public class GroupCallService {
    static final int MAX_PARTICIPANTS = 8;
    static final Duration HEARTBEAT_GRACE = Duration.ofSeconds(75);
    static final Duration MAX_CALL = Duration.ofHours(3);
    private static final Duration TOKEN_LIFETIME = Duration.ofMinutes(10);

    private final InboxSummaryService inbox;
    private final ProfileRepository profiles;

    @Value("${LIVEKIT_URL:}")
    private String serverUrl;
    @Value("${LIVEKIT_API_KEY:}")
    private String apiKey;
    @Value("${LIVEKIT_API_SECRET:}")
    private String apiSecret;

    private final ConcurrentHashMap<String, Call> calls = new ConcurrentHashMap<>();

    static final class Call {
        final UUID id = UUID.randomUUID();
        final String room;
        final String media;
        final String startedBy;
        final Instant startedAt;
        final LinkedHashMap<String, Instant> members = new LinkedHashMap<>();
        Call(String media, String startedBy, Instant now) {
            this.room = "jynlo-group-" + id;
            this.media = media;
            this.startedBy = startedBy;
            this.startedAt = now;
        }
    }

    public record Member(String username, String identity) {}
    public record Status(boolean active, String media, int participants, String startedBy, Instant startedAt,
                         java.util.List<Member> members) {}
    public record Session(UUID callId, String media, String serverUrl, String token, Instant expiresAt, int participants) {}

    public boolean available() {
        return serverUrl != null && serverUrl.startsWith("wss://") && apiKey != null && !apiKey.isBlank()
                && apiSecret != null && !apiSecret.isBlank();
    }

    public synchronized Status status(String actor, String kind, String id) {
        String key = access(actor, kind, id);
        Call call = live(key, Instant.now());
        return call == null ? new Status(false, null, 0, null, null, java.util.List.of())
                : new Status(true, call.media, call.members.size(), call.startedBy, call.startedAt, members(call));
    }

    /** Starts the conversation's call, or joins the one already on. */
    public synchronized Session join(String actor, String kind, String id, String media) {
        if (!available()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Calling not configured");
        if (!"voice".equals(media) && !"video".equals(media))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid call");
        String key = access(actor, kind, id);
        Instant now = Instant.now();
        Call call = live(key, now);
        if (call == null) {
            call = new Call(media, actor, now);
            calls.put(key, call);
        }
        String me = actor.toLowerCase(Locale.ROOT);
        if (!call.members.containsKey(me) && call.members.size() >= MAX_PARTICIPANTS)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A chamada já tem " + MAX_PARTICIPANTS + " pessoas");
        call.members.put(me, now);
        return new Session(call.id, call.media, serverUrl, token(actor, call, now), now.plus(TOKEN_LIFETIME), call.members.size());
    }

    public synchronized Status heartbeat(String actor, String kind, String id) {
        String key = access(actor, kind, id);
        Instant now = Instant.now();
        Call call = live(key, now);
        String me = actor.toLowerCase(Locale.ROOT);
        if (call != null && call.members.containsKey(me)) call.members.put(me, now);
        return call == null ? new Status(false, null, 0, null, null, java.util.List.of())
                : new Status(true, call.media, call.members.size(), call.startedBy, call.startedAt, members(call));
    }

    public synchronized void leave(String actor, String kind, String id) {
        String key = access(actor, kind, id);
        Call call = calls.get(key);
        if (call == null) return;
        call.members.remove(actor.toLowerCase(Locale.ROOT));
        if (call.members.isEmpty()) calls.remove(key);
    }

    /** The call still running for this conversation, after dropping members whose heartbeat stopped. */
    private Call live(String key, Instant now) {
        Call call = calls.get(key);
        if (call == null) return null;
        call.members.entrySet().removeIf(e -> e.getValue().plus(HEARTBEAT_GRACE).isBefore(now));
        if (call.members.isEmpty() || call.startedAt.plus(MAX_CALL).isBefore(now)) {
            calls.remove(key);
            return null;
        }
        return call;
    }

    /** Who is in the call, with the opaque LiveKit identity, so the call screen can name each tile. */
    private java.util.List<Member> members(Call call) {
        return call.members.keySet().stream()
                .map(u -> profiles.findUserByUsernameIgnoreCase(u)
                        .map(p -> new Member(p.getUsername(), "jynlo-user-" + p.getId())).orElse(null))
                .filter(java.util.Objects::nonNull).toList();
    }

    private String access(String actor, String kind, String id) {
        if (actor == null || actor.isBlank() || kind == null || id == null || id.isBlank() || id.length() > 64)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid call");
        String k = kind.toLowerCase(Locale.ROOT);
        if (!k.equals("community") && !k.equals("session") && !k.equals("team") && !k.equals("private"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid call");
        try {
            inbox.requireConversationAccess(actor, k, id);
        } catch (RuntimeException denied) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "No access");
        }
        return k + ":" + id;
    }

    private String token(String actor, Call call, Instant now) {
        var profile = profiles.findUserByUsernameIgnoreCase(actor)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN));
        // Opaque identity, as in direct calls: no usernames or names are sent to LiveKit.
        String identity = "jynlo-user-" + profile.getId();
        return JWT.create()
                .withIssuer(apiKey)
                .withSubject(identity)
                .withIssuedAt(Date.from(now))
                .withNotBefore(Date.from(now.minusSeconds(5)))
                .withExpiresAt(Date.from(now.plus(TOKEN_LIFETIME)))
                .withClaim("video", Map.of("roomJoin", true, "room", call.room,
                        "canPublish", true, "canSubscribe", true, "canPublishData", false))
                .sign(Algorithm.HMAC256(apiSecret));
    }
}
