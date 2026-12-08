package com.example.desporto24.service;

import com.example.desporto24.model.ConversationPreference;
import com.example.desporto24.repository.ConversationPreferenceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * WhatsApp-style list choices per user and conversation. They only change how the
 * conversation is listed for that user (and, for "apagar para mim", which past
 * messages that user sees); nothing changes for the other participants.
 */
@Service
@RequiredArgsConstructor
public class ConversationPreferenceService {
    public static final int MAX_PINNED = 3;
    private final ConversationPreferenceRepository repository;

    public record Preference(String kind, String id, Instant pinnedAt, Instant archivedAt,
                             Instant clearedAt, boolean markedUnread) {}
    /** Null fields are left unchanged. cleared=true deletes the conversation for this user. */
    public record Change(String kind, String id, Boolean pinned, Boolean archived,
                         Boolean cleared, Boolean markedUnread) {}

    private static String user(String username) {
        return username.toLowerCase(Locale.ROOT);
    }

    private static Preference view(ConversationPreference row) {
        return new Preference(row.getConversationKind(), row.getConversationKey(), row.getPinnedAt(),
                row.getArchivedAt(), row.getClearedAt(), row.isMarkedUnread());
    }

    @Transactional(readOnly = true)
    public List<Preference> list(String username) {
        return repository.findByUsername(user(username)).stream().map(ConversationPreferenceService::view).toList();
    }

    @Transactional(readOnly = true)
    public Optional<Instant> clearedAt(String username, String kind, String key) {
        if (username == null || key == null) return Optional.empty();
        return repository.findByUsernameAndConversationKindAndConversationKey(
                user(username), kind, key.toLowerCase(Locale.ROOT)).map(ConversationPreference::getClearedAt);
    }

    @Transactional
    public Preference update(String username, Change change) {
        if (change == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid conversation");
        String kind = ConversationNotificationMuteService.kind(change.kind());
        String key = ConversationNotificationMuteService.key(kind, change.id());
        if (Boolean.TRUE.equals(change.cleared()) && !"direct".equals(kind))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Só podes apagar conversas privadas.");
        String actor = user(username);
        ConversationPreference row = repository.findByUsernameAndConversationKindAndConversationKey(actor, kind, key)
                .orElseGet(() -> {
                    ConversationPreference fresh = new ConversationPreference();
                    fresh.setUsername(actor);
                    fresh.setConversationKind(kind);
                    fresh.setConversationKey(key);
                    return fresh;
                });
        Instant now = Instant.now();
        if (Boolean.TRUE.equals(change.cleared())) {
            row.setClearedAt(now);
            row.setPinnedAt(null);
            row.setArchivedAt(null);
            row.setMarkedUnread(false);
        }
        if (change.pinned() != null) {
            if (change.pinned() && row.getPinnedAt() == null) {
                if (repository.countByUsernameAndPinnedAtIsNotNull(actor) >= MAX_PINNED)
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "Só podes fixar até 3 conversas.");
                row.setPinnedAt(now);
                row.setArchivedAt(null);
            } else if (!change.pinned()) {
                row.setPinnedAt(null);
            }
        }
        if (change.archived() != null) {
            row.setArchivedAt(change.archived() ? now : null);
            if (change.archived()) row.setPinnedAt(null);
        }
        if (change.markedUnread() != null) row.setMarkedUnread(change.markedUnread());
        return view(repository.save(row));
    }

    /** Opening a conversation clears a manual "não lida" mark. */
    @Transactional
    public void clearUnreadMark(String username, String rawKind, String rawId) {
        try {
            String kind = ConversationNotificationMuteService.kind(rawKind);
            String key = ConversationNotificationMuteService.key(kind, rawId);
            repository.findByUsernameAndConversationKindAndConversationKey(user(username), kind, key)
                    .filter(ConversationPreference::isMarkedUnread)
                    .ifPresent(row -> { row.setMarkedUnread(false); repository.save(row); });
        } catch (ResponseStatusException ignored) {
            // Invalid ids are already rejected by the read endpoint itself.
        }
    }
}
