package com.example.desporto24.service;

import com.example.desporto24.enumeration.AttendanceStatus;
import com.example.desporto24.enumeration.ParticipantState;
import com.example.desporto24.enumeration.SessionAudience;
import com.example.desporto24.enumeration.SessionStatus;
import com.example.desporto24.model.Profile;
import com.example.desporto24.model.Session;
import com.example.desporto24.model.community.CommunityRound;
import com.example.desporto24.model.community.CommunityRoundEntry;
import com.example.desporto24.model.session.SessionParticipant;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.community.CommunityMemberRepository;
import com.example.desporto24.repository.community.CommunityRoundEntryRepository;
import com.example.desporto24.repository.community.CommunityRoundRepository;
import com.example.desporto24.repository.session.SessionParticipantRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.*;

/**
 * A player's games on their profile: upcoming ones and the ones they played,
 * with the registered result when there is one. Private and community-only
 * games only show to people who were in them (or are in that community).
 */
@Service
@RequiredArgsConstructor
public class ProfileGamesService {
    static final int MAX_PLAYED = 50;
    static final int MAX_UPCOMING = 20;
    /** «Recinto de Teste Jynlo (não reservar)»: games there are tests and never count on a profile. */
    static final Set<Long> TEST_VENUE_IDS = Set.of(7104L);

    static boolean isTestGame(Session s) {
        return s.getVenue() != null && s.getVenue().getId() != null && TEST_VENUE_IDS.contains(s.getVenue().getId());
    }

    private final ProfileRepository profiles;
    private final SessionParticipantRepository participants;
    private final CommunityMemberRepository members;
    private final CommunityRoundRepository rounds;
    private final CommunityRoundEntryRepository roundEntries;

    /** result: WIN, DRAW or LOSS for this player; team: A or B; scores only when the game registered them. */
    public record GameRow(Long sessionId, String sport, Instant gameDate, String place, String status,
                          Integer scoreA, Integer scoreB, String team, String result) {}
    public record ProfileGames(boolean hidden, boolean own, boolean showGames, List<GameRow> upcoming, List<GameRow> played) {}

    @Transactional(readOnly = true)
    public ProfileGames games(String username, String viewerName) {
        Profile target = profiles.findUserByUsernameIgnoreCase(username)
                .filter(p -> Boolean.TRUE.equals(p.getEnabled()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Perfil não encontrado"));
        Profile viewer = viewerName == null ? null : profiles.findUserByUsernameIgnoreCase(viewerName).orElse(null);
        boolean own = viewer != null && viewer.getId().equals(target.getId());
        boolean show = !Boolean.FALSE.equals(target.getShowGamesOnProfile());
        if (!own && !show) return new ProfileGames(true, false, false, List.of(), List.of());

        Instant now = Instant.now();
        List<GameRow> upcoming = participants.findByProfileIdAndStateOrderByJoinedAtAsc(target.getId(), ParticipantState.ACTIVE).stream()
                .map(SessionParticipant::getSession)
                .filter(Objects::nonNull)
                .filter(s -> s.getGameDate() != null && s.getGameDate().toInstant().isAfter(now))
                .filter(s -> s.getStatus() != SessionStatus.CANCELLED && !Boolean.FALSE.equals(s.getEnabled()))
                .filter(s -> !isTestGame(s))
                .filter(s -> own || visibleTo(s, viewer))
                .sorted(Comparator.comparing(Session::getGameDate))
                .limit(MAX_UPCOMING)
                .map(s -> row(s, null))
                .toList();
        List<GameRow> played = playedSessions(target.getId(), participants, now).stream()
                .filter(s -> own || visibleTo(s, viewer))
                .sorted(Comparator.comparing(Session::getGameDate, Comparator.nullsLast(Comparator.reverseOrder())))
                .limit(MAX_PLAYED)
                .map(s -> row(s, target))
                .toList();
        return new ProfileGames(false, own, show, upcoming, played);
    }

    /**
     * Games a player played: past, not cancelled, and they were in it. Attendance is optional for organisers,
     * so an unmarked game counts as played; only «faltou» or a late cancellation leaves it out.
     * Shared with the profile's «Jogos» count so the number and the list always agree.
     */
    public static List<Session> playedSessions(Long profileId, SessionParticipantRepository participants, Instant now) {
        Map<Long, Session> byId = new LinkedHashMap<>();
        java.util.function.Consumer<SessionParticipant> add = p -> {
            Session s = p.getSession();
            if (s == null || s.getGameDate() == null || !s.getGameDate().toInstant().isBefore(now)) return;
            if (s.getStatus() == SessionStatus.CANCELLED || Boolean.FALSE.equals(s.getEnabled())) return;
            if (isTestGame(s)) return;
            AttendanceStatus a = p.getAttendanceStatus();
            if (a == AttendanceStatus.NO_SHOW || a == AttendanceStatus.LATE_CANCELLED) return;
            byId.putIfAbsent(s.getId(), s);
        };
        participants.findByProfileIdAndStateOrderByJoinedAtAsc(profileId, ParticipantState.ACTIVE).forEach(add);
        participants.findByProfileIdAndAttendanceStatusOrderByAttendanceRecordedAtDesc(profileId, AttendanceStatus.ATTENDED).forEach(add);
        // Only games that really happened.
        return byId.values().stream().filter(s -> happened(s, participants)).collect(java.util.stream.Collectors.toCollection(ArrayList::new));
    }

    /**
     * A game happened when the organiser said so, or nobody said otherwise and it had its players:
     * at least its minimum (and never fewer than 2), counting friends confirmed outside the app.
     */
    static boolean happened(Session s, SessionParticipantRepository participants) {
        if (s.getOutcome() == com.example.desporto24.enumeration.SessionOutcome.OCCURRED) return true;
        if (s.getOutcome() == com.example.desporto24.enumeration.SessionOutcome.NOT_OCCURRED) return false;
        long players = participants.findBySessionIdAndStateOrderByJoinedAtAsc(s.getId(), ParticipantState.ACTIVE).stream()
                .filter(p -> p.getAttendanceStatus() != AttendanceStatus.NO_SHOW && p.getAttendanceStatus() != AttendanceStatus.LATE_CANCELLED)
                .count() + Math.max(0, s.getExternalConfirmedParticipants() == null ? 0 : s.getExternalConfirmedParticipants());
        int minimum = Math.max(2, s.getMinParticipants() == null ? 2 : s.getMinParticipants());
        return players >= minimum;
    }

    @Transactional
    public boolean setShowGames(String username, boolean show) {
        Profile me = profiles.findUserByUsernameIgnoreCase(username)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Perfil não encontrado"));
        me.setShowGamesOnProfile(show);
        profiles.save(me);
        return show;
    }

    /** Public games show to everyone; private or community-only ones only to who was there or is in that community. */
    boolean visibleTo(Session s, Profile viewer) {
        boolean restricted = Boolean.TRUE.equals(s.getPrivateGame()) || s.getAudience() == SessionAudience.COMMUNITY_ONLY;
        if (!restricted) return true;
        if (viewer == null) return false;
        boolean wasThere = participants.findBySessionIdAndStateOrderByJoinedAtAsc(s.getId(), ParticipantState.ACTIVE).stream()
                .anyMatch(p -> p.getProfile() != null && viewer.getId().equals(p.getProfile().getId()))
                || participants.findBySessionIdAndAttendanceStatusOrderByJoinedAtAsc(s.getId(), AttendanceStatus.ATTENDED).stream()
                .anyMatch(p -> p.getProfile() != null && viewer.getId().equals(p.getProfile().getId()));
        if (wasThere) return true;
        return s.getCommunity() != null && members.existsByCommunityIdAndProfileId(s.getCommunity().getId(), viewer.getId());
    }

    private GameRow row(Session s, Profile player) {
        String place = s.getVenue() != null && s.getVenue().getName() != null ? s.getVenue().getName() : s.getCity();
        Integer scoreA = null, scoreB = null;
        String team = null, result = null;
        if (player != null) {
            Optional<CommunityRound> round = rounds.findBySourceSessionId(s.getId());
            if (round.isPresent()) {
                scoreA = round.get().getTeamScoreA();
                scoreB = round.get().getTeamScoreB();
                for (CommunityRoundEntry e : roundEntries.findByRoundIdOrderByIdAsc(round.get().getId())) {
                    if (e.getProfile() != null && player.getId().equals(e.getProfile().getId())) {
                        team = e.getTeam();
                        result = e.getResult() == null ? null : e.getResult().name();
                        break;
                    }
                }
            }
        }
        return new GameRow(s.getId(), s.getSport(), s.getGameDate() == null ? null : s.getGameDate().toInstant(), place,
                s.getStatus() == null ? null : s.getStatus().name(), scoreA, scoreB, team, result);
    }
}
