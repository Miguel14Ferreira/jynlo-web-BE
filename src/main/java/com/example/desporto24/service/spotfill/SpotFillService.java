package com.example.desporto24.service.spotfill;

import com.example.desporto24.enumeration.ParticipantState;
import com.example.desporto24.enumeration.SessionAudience;
import com.example.desporto24.enumeration.SessionStatus;
import com.example.desporto24.model.Profile;
import com.example.desporto24.model.Session;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.SessionRepository;
import com.example.desporto24.repository.session.SessionOrganizerExclusionRepository;
import com.example.desporto24.repository.session.SessionParticipantRepository;
import com.example.desporto24.repository.session.SessionWaitlistRepository;
import com.example.desporto24.service.SessionNotificationService;
import com.example.desporto24.service.SessionReminderService;
import com.example.desporto24.service.nearby.NearbyAlertStore;
import com.example.desporto24.service.SessionCapacity;
import com.example.desporto24.websocket.CommunityChatRecipientResolver;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.text.Normalizer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * «Falta um»: when a game has a free spot (someone left, or it is short of its minimum the day before),
 * Jynlo looks for a replacement on its own, in waves, until the spot is taken:
 * 1. at once: the organiser's contacts (mutual follows) and the members of the game's community;
 * 2. after 20 minutes: people nearby who turned on «Novos jogos perto de ti» (public games only).
 * The first to join gets the spot (normal join rules, so paid games still need payment).
 * Never: the organiser, people already going or waiting, people blocked or excluded by the organiser,
 * suspended accounts; at most 3 of these alerts per person per day, one per game; not within 1 hour of the start.
 * The organiser can turn it off per game.
 */
@Slf4j
@Service
public class SpotFillService {
    static final Duration TOO_LATE = Duration.ofHours(1);
    static final Duration MAX_AHEAD = Duration.ofDays(7);
    static final Duration WAVE_GAP = Duration.ofMinutes(20);
    static final Duration MIN_CHECK_FROM = Duration.ofHours(3);
    static final Duration MIN_CHECK_TO = Duration.ofHours(24);
    static final int DAILY_LIMIT = 3;
    static final int PER_WAVE = 40;
    static final int NEARBY_RADIUS_KM = 100;
    private static final double KM_PER_DEGREE = 111.32;

    private final JdbcTemplate jdbc;
    private final SessionRepository sessions;
    private final SessionParticipantRepository participants;
    private final SessionWaitlistRepository waitlist;
    private final ProfileRepository profiles;
    private final SessionNotificationService notifications;
    private final TransactionTemplate tx;
    private final String mode;
    @Autowired(required = false) private SessionOrganizerExclusionRepository exclusions;
    @Autowired(required = false) private CommunityChatRecipientResolver communityMembers;
    @Autowired(required = false) private NearbyAlertStore nearby;
    @Autowired(required = false) private com.example.desporto24.repository.moderation.UserBlockRepository blocks;
    Clock clock = Clock.systemUTC();

    public SpotFillService(JdbcTemplate jdbc, SessionRepository sessions, SessionParticipantRepository participants,
                           SessionWaitlistRepository waitlist, ProfileRepository profiles,
                           SessionNotificationService notifications, PlatformTransactionManager transactionManager,
                           @Value("${jynlo.spot-fill.mode:on}") String mode) {
        this.jdbc = jdbc;
        this.sessions = sessions;
        this.participants = participants;
        this.waitlist = waitlist;
        this.profiles = profiles;
        this.notifications = notifications;
        this.tx = new TransactionTemplate(transactionManager);
        this.mode = mode == null ? "on" : mode.strip().toLowerCase(Locale.ROOT);
    }

    // ---- Organiser switch ------------------------------------------------------

    public boolean enabled(long sessionId) {
        Integer off = jdbc.queryForObject("SELECT COUNT(*) FROM desporto24.session_auto_fill_off WHERE session_id = ?", Integer.class, sessionId);
        return off == null || off == 0;
    }

    public boolean setEnabled(String actor, long sessionId, boolean on) {
        Session session = sessions.findById(sessionId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Jogo não encontrado."));
        if (session.getProfile() == null || !session.getProfile().getUsername().equalsIgnoreCase(actor)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Só o organizador pode mudar isto.");
        }
        if (on) jdbc.update("DELETE FROM desporto24.session_auto_fill_off WHERE session_id = ?", sessionId);
        else {
            jdbc.update("INSERT INTO desporto24.session_auto_fill_off (session_id) VALUES (?) ON CONFLICT DO NOTHING", sessionId);
            jdbc.update("UPDATE desporto24.session_spot_search SET finished_at = ? WHERE session_id = ? AND finished_at IS NULL",
                    Timestamp.from(clock.instant()), sessionId);
        }
        return on;
    }

    // ---- Triggers ---------------------------------------------------------------

    /** Someone left (after the waitlist was tried): start looking if a spot is still free. @return true if looking. */
    public boolean onPlayerLeft(Session session) {
        if ("off".equals(mode) || session == null || session.getId() == null) return false;
        Instant now = clock.instant();
        if (!eligible(session, now) || freeSpots(session) <= 0) return false;
        int started = jdbc.update("""
                INSERT INTO desporto24.session_spot_search (session_id, reason, started_at, wave) VALUES (?, 'LEFT', ?, 0)
                ON CONFLICT (session_id) DO UPDATE SET finished_at = NULL, wave = 0, last_wave_at = NULL, started_at = EXCLUDED.started_at
                """, session.getId(), Timestamp.from(now));
        return started > 0;
    }

    @Scheduled(fixedDelayString = "${jynlo.spot-fill.check-ms:120000}", initialDelayString = "${jynlo.spot-fill.initial-delay-ms:150000}")
    public void tick() {
        if ("off".equals(mode)) return;
        Instant now = clock.instant();
        try { startShortGames(now); } catch (RuntimeException e) { log.warn("Spot fill (short games) failed", e); }
        List<Long> active = jdbc.queryForList(
                "SELECT session_id FROM desporto24.session_spot_search WHERE finished_at IS NULL ORDER BY started_at LIMIT 50", Long.class);
        for (Long id : active) {
            try { tx.executeWithoutResult(s -> advance(id, clock.instant())); }
            catch (RuntimeException e) { log.warn("Spot fill failed for session {}", id, e); }
        }
    }

    /** Games short of their minimum, 3–24 hours before the start. */
    void startShortGames(Instant now) {
        List<Long> ids = jdbc.queryForList("""
                SELECT s.id FROM desporto24.session s
                WHERE s.status = 'OPEN' AND (s.enabled IS NULL OR s.enabled) AND s.min_participants IS NOT NULL
                  AND s.game_date BETWEEN ? AND ?
                  AND NOT EXISTS (SELECT 1 FROM desporto24.session_spot_search x WHERE x.session_id = s.id)
                  AND NOT EXISTS (SELECT 1 FROM desporto24.session_auto_fill_off o WHERE o.session_id = s.id)
                LIMIT 50""", Long.class, Timestamp.from(now.plus(MIN_CHECK_FROM)), Timestamp.from(now.plus(MIN_CHECK_TO)));
        for (Long id : ids) {
            Session s = sessions.findById(id).orElse(null);
            if (s == null || !eligible(s, now)) continue;
            long active = participants.countBySessionIdAndState(id, ParticipantState.ACTIVE);
            if (SessionCapacity.totalConfirmed(s, active) >= s.getMinParticipants() || freeSpots(s) <= 0) continue;
            jdbc.update("INSERT INTO desporto24.session_spot_search (session_id, reason, started_at, wave) VALUES (?, 'SHORT', ?, 0) ON CONFLICT DO NOTHING",
                    id, Timestamp.from(now));
        }
    }

    void advance(long sessionId, Instant now) {
        Map<String, Object> row = jdbc.queryForMap("SELECT wave, last_wave_at FROM desporto24.session_spot_search WHERE session_id = ?", sessionId);
        int wave = ((Number) row.get("wave")).intValue();
        Timestamp last = (Timestamp) row.get("last_wave_at");
        Session session = sessions.findById(sessionId).orElse(null);
        if (session == null || !eligible(session, now) || !enabled(sessionId) || freeSpots(session) <= 0) { finish(sessionId, now); return; }
        boolean publicGame = publicGame(session);
        if (wave >= (publicGame ? 2 : 1)) { finish(sessionId, now); return; }
        if (wave == 1 && last != null && last.toInstant().plus(WAVE_GAP).isAfter(now)) return;
        List<Profile> recipients = wave == 0 ? circle(session, now) : nearbyPeople(session, now);
        int sent = 0;
        int free = freeSpots(session);
        String[] text = text(session, free, now);
        for (Profile p : recipients) {
            if (sent >= PER_WAVE) break;
            if (!"dry-run".equals(mode)) {
                int inserted = jdbc.update("INSERT INTO desporto24.session_spot_offer (session_id, profile_id, sent_at) VALUES (?, ?, ?) ON CONFLICT DO NOTHING",
                        sessionId, p.getId(), Timestamp.from(now));
                if (inserted == 0) continue;
                notifications.notifySpotOpen(session, p, text[0], text[1]);
            }
            sent++;
        }
        jdbc.update("UPDATE desporto24.session_spot_search SET wave = ?, last_wave_at = ? WHERE session_id = ?", wave + 1, Timestamp.from(now), sessionId);
        log.info("spot_fill session={} wave={} recipients={} mode={}", sessionId, wave + 1, sent, mode);
    }

    // ---- Who ---------------------------------------------------------------------

    /** Wave 1: the organiser's contacts (mutual follows) and the game's community members. */
    List<Profile> circle(Session session, Instant now) {
        Set<Long> ids = new LinkedHashSet<>();
        Profile organiser = session.getProfile();
        if (organiser != null && organiser.getId() != null) {
            ids.addAll(jdbc.queryForList("""
                    SELECT a.following_id FROM desporto24.profile_follow a
                    JOIN desporto24.profile_follow b ON b.follower_id = a.following_id AND b.following_id = a.follower_id
                    WHERE a.follower_id = ? LIMIT 300""", Long.class, organiser.getId()));
        }
        List<Profile> out = new ArrayList<>();
        Set<Long> excluded = excludedIds(session);
        for (Long id : ids) {
            if (excluded.contains(id)) continue;
            profiles.findById(id).filter(p -> allowed(p, session, now)).ifPresent(out::add);
        }
        if (session.getCommunity() != null && communityMembers != null) {
            try {
                for (String username : communityMembers.currentRecipients(session.getCommunity().getId())) {
                    profiles.findUserByUsernameIgnoreCase(username)
                            .filter(p -> !excluded.contains(p.getId()) && out.stream().noneMatch(o -> o.getId().equals(p.getId())))
                            .filter(p -> allowed(p, session, now)).ifPresent(out::add);
                }
            } catch (RuntimeException ignored) { }
        }
        return out;
    }

    /** Wave 2 (public games): people nearby who asked for new-game alerts, for this sport. */
    List<Profile> nearbyPeople(Session session, Instant now) {
        if (nearby == null || session.getLatitude() == null || session.getLongitude() == null) return List.of();
        double lat = session.getLatitude(), lng = session.getLongitude();
        double dLat = NEARBY_RADIUS_KM / KM_PER_DEGREE;
        double dLng = NEARBY_RADIUS_KM / (KM_PER_DEGREE * Math.max(0.01, Math.cos(Math.toRadians(lat))));
        String sport = normalize(session.getSport());
        Set<Long> excluded = excludedIds(session);
        List<Profile> out = new ArrayList<>();
        for (NearbyAlertStore.Candidate c : nearby.candidatesInBox(lat - dLat, lat + dLat, lng - dLng, lng + dLng)) {
            if (excluded.contains(c.profileId())) continue;
            if (distanceKm(lat, lng, c.latitude(), c.longitude()) > c.radiusKm()) continue;
            if (!c.sports().isEmpty() && c.sports().stream().map(SpotFillService::normalize).noneMatch(sport::equals)) continue;
            profiles.findById(c.profileId()).filter(p -> allowed(p, session, now)).ifPresent(out::add);
        }
        return out;
    }

    private Set<Long> excludedIds(Session session) {
        Set<Long> ids = new HashSet<>();
        if (session.getProfile() != null) ids.add(session.getProfile().getId());
        participants.findBySessionIdAndStateOrderByJoinedAtAsc(session.getId(), ParticipantState.ACTIVE).stream()
                .map(p -> p.getProfile() == null ? null : p.getProfile().getId()).filter(Objects::nonNull).forEach(ids::add);
        waitlist.findBySessionIdOrderByPriorityTierAscCreatedAtAsc(session.getId()).stream()
                .map(w -> w.getProfile() == null ? null : w.getProfile().getId()).filter(Objects::nonNull).forEach(ids::add);
        return ids;
    }

    private boolean allowed(Profile p, Session session, Instant now) {
        if (p == null || p.getId() == null || p.getUsername() == null || p.getUsername().isBlank()) return false;
        if (!Boolean.TRUE.equals(p.getEnabled()) || Boolean.FALSE.equals(p.getNotLocked()) || p.getModerationSuspendedAt() != null) return false;
        if (p.isReviewAccount()) return false;
        Long organiserId = session.getProfile() == null ? null : session.getProfile().getId();
        if (organiserId != null) {
            if (blocks != null && blocks.existsBetween(organiserId, p.getId())) return false;
            if (exclusions != null && exclusions.existsByOrganizerIdAndExcludedId(organiserId, p.getId())) return false;
        }
        Integer recent = jdbc.queryForObject("SELECT COUNT(*) FROM desporto24.session_spot_offer WHERE profile_id = ? AND sent_at > ?",
                Integer.class, p.getId(), Timestamp.from(now.minus(Duration.ofHours(24))));
        return recent == null || recent < DAILY_LIMIT;
    }

    // ---- Rules -------------------------------------------------------------------

    static boolean eligible(Session session, Instant now) {
        if (session.getStatus() != SessionStatus.OPEN || Boolean.FALSE.equals(session.getEnabled()) || session.getGameDate() == null) return false;
        Instant start = session.getGameDate().toInstant();
        return start.isAfter(now.plus(TOO_LATE)) && !start.isAfter(now.plus(MAX_AHEAD));
    }

    static boolean publicGame(Session session) {
        boolean publicAudience = session.getAudience() == SessionAudience.PUBLIC
                || (session.getAudience() == null && session.getCommunity() == null);
        return publicAudience && !Boolean.TRUE.equals(session.getPrivateGame())
                && (session.getPasswordHash() == null || session.getPasswordHash().isBlank());
    }

    int freeSpots(Session session) {
        Integer max = session.getMaxParticipants();
        if (max == null || max <= 0) return 0;
        long active = participants.countBySessionIdAndState(session.getId(), ParticipantState.ACTIVE);
        return Math.max(0, max - SessionCapacity.totalConfirmed(session, active));
    }

    String[] text(Session session, int free, Instant now) {
        String sport = session.getSport() == null || session.getSport().isBlank() ? "jogo" : session.getSport().strip();
        String city = session.getCity() == null || session.getCity().isBlank() ? "" : " em " + session.getCity().strip();
        String when = SessionReminderService.whenLabel(session.getGameDate().toInstant(), now);
        String missing = free <= 1 ? "Falta 1" : "Faltam " + free;
        return new String[]{missing + " no jogo de " + sport.toLowerCase(Locale.ROOT),
                sport + city + ", " + when.substring(0, 1).toLowerCase(Locale.ROOT) + when.substring(1)
                        + ". O primeiro a entrar fica com o lugar."};
    }

    private void finish(long sessionId, Instant now) {
        jdbc.update("UPDATE desporto24.session_spot_search SET finished_at = ? WHERE session_id = ? AND finished_at IS NULL",
                Timestamp.from(now), sessionId);
    }

    static double distanceKm(double lat1, double lng1, double lat2, double lng2) {
        double dLat = Math.toRadians(lat2 - lat1), dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return 6371.0 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    static String normalize(String value) {
        if (value == null) return "";
        return Normalizer.normalize(value.strip(), Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }
}
