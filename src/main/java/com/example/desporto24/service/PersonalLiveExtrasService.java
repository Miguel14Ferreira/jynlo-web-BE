package com.example.desporto24.service;

import com.example.desporto24.model.Profile;
import com.example.desporto24.model.social.PersonalLiveEvent;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.social.PersonalLiveEventRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The live extras that only matter while a live runs: quick reactions floating over the video, how many people
 * are watching and an optional scoreboard the host updates. Kept in memory: they disappear with the live.
 */
@Service
@RequiredArgsConstructor
public class PersonalLiveExtrasService {

    public static final Set<String> REACTIONS = Set.of("❤️", "⚽", "🔥", "👏", "😂", "😮");
    static final Duration REACTION_WINDOW = Duration.ofSeconds(8);
    static final Duration VIEWER_WINDOW = Duration.ofSeconds(25);
    static final int MAX_REACTIONS_PER_LIVE = 60;

    public record Reaction(long id, String emoji, Instant at) {}
    public record Score(String nameA, String nameB, int a, int b) {}
    public record Extras(int viewers, Score score, List<Reaction> reactions) {}

    private final PersonalLiveEventRepository events;
    private final ProfileRepository profiles;
    private final UserBlockService blocks;

    private final Map<Long, Deque<Reaction>> reactions = new ConcurrentHashMap<>();
    private final Map<Long, Map<String, Instant>> watchers = new ConcurrentHashMap<>();
    private final Map<Long, Score> scores = new ConcurrentHashMap<>();
    private final AtomicLong ids = new AtomicLong();

    private Profile actor(String username) {
        return profiles.findUserByUsernameIgnoreCase(username)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
    }

    private PersonalLiveEvent visible(long id, Profile viewer) {
        PersonalLiveEvent event = events.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Direto indisponível"));
        if (event.getStatus() != PersonalLiveEvent.Status.LIVE || blocks.isBlockedBetween(viewer, event.getHost())) {
            forget(id);
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Direto indisponível");
        }
        return event;
    }

    /** Polled every couple of seconds by everyone watching: also counts them as viewers. */
    @Transactional(readOnly = true)
    public Extras extras(String username, long liveId) {
        Profile viewer = actor(username);
        PersonalLiveEvent event = visible(liveId, viewer);
        Instant now = Instant.now();
        Map<String, Instant> seen = watchers.computeIfAbsent(liveId, k -> new ConcurrentHashMap<>());
        if (!event.getHost().getId().equals(viewer.getId())) seen.put(viewer.getUsername().toLowerCase(Locale.ROOT), now);
        seen.values().removeIf(at -> at.isBefore(now.minus(VIEWER_WINDOW)));
        Deque<Reaction> recent = reactions.getOrDefault(liveId, new ConcurrentLinkedDeque<>());
        recent.removeIf(r -> r.at().isBefore(now.minus(REACTION_WINDOW)));
        return new Extras(seen.size(), scores.get(liveId), List.copyOf(recent));
    }

    public Reaction react(String username, long liveId, String emoji) {
        Profile viewer = actor(username);
        visible(liveId, viewer);
        if (emoji == null || !REACTIONS.contains(emoji)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Reação inválida");
        }
        Deque<Reaction> recent = reactions.computeIfAbsent(liveId, k -> new ConcurrentLinkedDeque<>());
        Reaction reaction = new Reaction(ids.incrementAndGet(), emoji, Instant.now());
        recent.addLast(reaction);
        while (recent.size() > MAX_REACTIONS_PER_LIVE) recent.pollFirst();
        return reaction;
    }

    /** Host only: show, change or hide (null) the scoreboard. */
    public Score setScore(String username, long liveId, Score score) {
        Profile host = actor(username);
        PersonalLiveEvent event = visible(liveId, host);
        if (!event.getHost().getId().equals(host.getId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Apenas o apresentador pode mudar o resultado");
        }
        if (score == null) { scores.remove(liveId); return null; }
        Score clean = new Score(label(score.nameA(), "Equipa A"), label(score.nameB(), "Equipa B"),
                Math.max(0, Math.min(999, score.a())), Math.max(0, Math.min(999, score.b())));
        scores.put(liveId, clean);
        return clean;
    }

    static String label(String value, String fallback) {
        String v = value == null ? "" : value.strip();
        if (v.isEmpty()) return fallback;
        return v.length() > 24 ? v.substring(0, 24) : v;
    }

    public void forget(long liveId) {
        reactions.remove(liveId);
        watchers.remove(liveId);
        scores.remove(liveId);
    }
}
