package com.example.desporto24.service;

import com.example.desporto24.enumeration.AttendanceStatus;
import com.example.desporto24.enumeration.ParticipantState;
import com.example.desporto24.enumeration.SessionProblemType;
import com.example.desporto24.enumeration.SessionStatus;
import com.example.desporto24.exception.SessionNotFound;
import com.example.desporto24.exception.UserNotFoundException;
import com.example.desporto24.model.Profile;
import com.example.desporto24.model.Session;
import com.example.desporto24.model.community.CommunityRoundEntry;
import com.example.desporto24.model.dto.session.SessionMvpResponse;
import com.example.desporto24.model.dto.session.SessionMvpResponse.Candidate;
import com.example.desporto24.model.session.SessionMvpVote;
import com.example.desporto24.model.session.SessionParticipant;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.SessionRepository;
import com.example.desporto24.repository.community.CommunityRoundEntryRepository;
import com.example.desporto24.repository.community.CommunityRoundRepository;
import com.example.desporto24.repository.session.SessionMvpVoteRepository;
import com.example.desporto24.repository.session.SessionParticipantRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Optional MVP vote after a game, offered like a tip prompt: players may vote or say «Agora não».
 * <ul>
 *   <li>Opens 2 hours after the start (same as the post-game rating) and closes 24 hours later.</li>
 *   <li>Voters and candidates: registered players still in the game and not marked absent;
 *       nobody votes for themselves. Needs at least 3 such players.</li>
 *   <li>Winner: the single most voted player with at least 2 votes. A tie has no single MVP.</li>
 *   <li>For a community game, the winner fills the round's existing MVP field, unless an
 *       administrator already marked one (their choice wins).</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SessionMvpService {

    static final Duration OPENS_AFTER_START = Duration.ofHours(2);
    static final Duration WINDOW = Duration.ofHours(24);
    static final int MIN_PLAYERS = 3;
    static final int MIN_WINNING_VOTES = 2;

    private final SessionRepository sessionRepository;
    private final ProfileRepository profileRepository;
    private final SessionParticipantRepository participantRepository;
    private final SessionMvpVoteRepository voteRepository;

    @Autowired(required = false)
    private CommunityRoundRepository roundRepository;
    @Autowired(required = false)
    private CommunityRoundEntryRepository roundEntryRepository;

    @Transactional(readOnly = true)
    public SessionMvpResponse view(Long sessionId, String username) {
        Session session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new SessionNotFound("Session not found"));
        return view(session, profile(username), Instant.now());
    }

    /** The most recent game this person can still vote on and has not answered, if any. */
    @Transactional(readOnly = true)
    public Optional<SessionMvpResponse> pending(String username) {
        Profile me = profile(username);
        Instant now = Instant.now();
        List<SessionParticipant> mine = participantRepository.findByProfileAndStateWithGameBetween(
                me.getId(), ParticipantState.ACTIVE,
                Date.from(now.minus(OPENS_AFTER_START).minus(WINDOW)),
                Date.from(now.minus(OPENS_AFTER_START)));
        List<Session> candidates = mine.stream()
                .filter(p -> p.getAttendanceStatus() != AttendanceStatus.NO_SHOW)
                .map(SessionParticipant::getSession)
                .filter(s -> eligibleGame(s))
                .sorted(Comparator.comparing(Session::getGameDate).reversed())
                .toList();
        if (candidates.isEmpty()) return Optional.empty();
        Set<Long> answered = new HashSet<>(voteRepository.answeredSessionIds(
                candidates.stream().map(Session::getId).toList(), me.getId()));
        for (Session session : candidates) {
            if (answered.contains(session.getId())) continue;
            SessionMvpResponse view = view(session, me, now);
            if (view.canVote() && !view.answered()) return Optional.of(view);
        }
        return Optional.empty();
    }

    @Transactional
    public SessionMvpResponse vote(Long sessionId, String username, String candidateUsername) {
        if (candidateUsername == null || candidateUsername.isBlank()) {
            throw new IllegalArgumentException("Escolhe um jogador");
        }
        Session session = lockOpen(sessionId);
        Profile me = profile(username);
        List<Profile> players = players(session);
        requireVoter(players, me);
        Profile candidate = players.stream()
                .filter(p -> p.getUsername() != null && p.getUsername().equalsIgnoreCase(candidateUsername.trim()))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Só podes votar em quem jogou"));
        if (Objects.equals(candidate.getId(), me.getId())) {
            throw new IllegalArgumentException("Não podes votar em ti");
        }
        save(session, me, candidate);
        return view(session, me, Instant.now());
    }

    /** «Agora não»: the prompt stops showing. A vote already given is kept. */
    @Transactional
    public SessionMvpResponse skip(Long sessionId, String username) {
        Session session = lockOpen(sessionId);
        Profile me = profile(username);
        requireVoter(players(session), me);
        if (voteRepository.findBySessionIdAndVoterId(session.getId(), me.getId()).isEmpty()) {
            save(session, me, null);
        }
        return view(session, me, Instant.now());
    }

    /** Close a finished vote once: copy a clear winner to the community round, if there is one. */
    @Transactional
    public void settle(Long sessionId, Instant now) {
        Session session = sessionRepository.findByIdForUpdate(sessionId).orElse(null);
        if (session == null || session.getMvpSettledAt() != null || session.getGameDate() == null
                || now.isBefore(closesAt(session))) {
            return;
        }
        applyToCommunityRound(session);
        session.setMvpSettledAt(now);
        sessionRepository.save(session);
    }

    /**
     * Fill the MVP of the community round recorded from this game, when the vote closed with a
     * clear winner and no administrator marked an MVP. Safe to call more than once.
     */
    @Transactional
    public void applyToCommunityRound(Session session) {
        if (roundRepository == null || roundEntryRepository == null || session == null) return;
        Long winner = winnerId(session.getId());
        if (winner == null) return;
        roundRepository.findBySourceSessionId(session.getId()).ifPresent(round -> {
            List<CommunityRoundEntry> entries = roundEntryRepository.findByRoundIdOrderByIdAsc(round.getId());
            if (entries.stream().anyMatch(CommunityRoundEntry::isMvp)) return;
            entries.stream()
                    .filter(e -> winner.equals(profileIdOf(e)))
                    .findFirst()
                    .ifPresent(e -> {
                        e.setMvp(true);
                        roundEntryRepository.save(e);
                        log.info("JYNLO_MVP_APPLIED session={} round={}", session.getId(), round.getId());
                    });
        });
    }

    // ---------------------------------------------------------------------------------------

    private SessionMvpResponse view(Session session, Profile me, Instant now) {
        if (!eligibleGame(session)) return SessionMvpResponse.unavailable(session.getId());
        List<Profile> players = players(session);
        boolean organiser = session.getProfile() != null && Objects.equals(session.getProfile().getId(), me.getId());
        boolean player = players.stream().anyMatch(p -> Objects.equals(p.getId(), me.getId()));
        if ((!player && !organiser) || players.size() < MIN_PLAYERS) {
            return SessionMvpResponse.unavailable(session.getId());
        }
        Instant start = session.getGameDate().toInstant();
        Instant closes = closesAt(session);
        Instant gameDate = start;
        if (now.isBefore(start.plus(OPENS_AFTER_START))) {
            return new SessionMvpResponse(session.getId(), session.getSport(), gameDate, "NOT_YET", closes,
                    false, false, null, List.of(), null, List.of());
        }
        if (now.isBefore(closes)) {
            Optional<SessionMvpVote> mine = voteRepository.findBySessionIdAndVoterId(session.getId(), me.getId());
            String choice = mine.map(SessionMvpVote::getCandidate).map(Profile::getUsername).orElse(null);
            List<Candidate> options = player
                    ? players.stream().filter(p -> !Objects.equals(p.getId(), me.getId())).map(this::candidate).toList()
                    : List.of();
            return new SessionMvpResponse(session.getId(), session.getSport(), gameDate, "OPEN", closes,
                    player, mine.isPresent(), choice, options, null, List.of());
        }
        List<Object[]> tally = voteRepository.tally(session.getId());
        long total = tally.stream().mapToLong(r -> ((Number) r[1]).longValue()).sum();
        long best = tally.stream().mapToLong(r -> ((Number) r[1]).longValue()).max().orElse(0);
        List<Candidate> winners = best < MIN_WINNING_VOTES ? List.of() : tally.stream()
                .filter(r -> ((Number) r[1]).longValue() == best)
                .map(r -> (Long) r[0])
                .map(id -> players.stream().filter(p -> Objects.equals(p.getId(), id)).findFirst()
                        .orElseGet(() -> profileRepository.findById(id).orElse(null)))
                .filter(Objects::nonNull)
                .map(this::candidate)
                .sorted(Comparator.comparing(Candidate::name, String.CASE_INSENSITIVE_ORDER))
                .toList();
        return new SessionMvpResponse(session.getId(), session.getSport(), gameDate, "CLOSED", closes,
                false, false, null, List.of(), total, winners);
    }

    /** The single most voted player with at least two votes; null for a tie or too few votes. */
    Long winnerId(Long sessionId) {
        List<Object[]> tally = voteRepository.tally(sessionId);
        long best = tally.stream().mapToLong(r -> ((Number) r[1]).longValue()).max().orElse(0);
        if (best < MIN_WINNING_VOTES) return null;
        List<Long> top = tally.stream().filter(r -> ((Number) r[1]).longValue() == best)
                .map(r -> (Long) r[0]).toList();
        return top.size() == 1 ? top.get(0) : null;
    }

    private Session lockOpen(Long sessionId) {
        Session session = sessionRepository.findByIdForUpdate(sessionId)
                .orElseThrow(() -> new SessionNotFound("Session not found"));
        Instant now = Instant.now();
        if (!eligibleGame(session) || now.isBefore(session.getGameDate().toInstant().plus(OPENS_AFTER_START))
                || !now.isBefore(closesAt(session))) {
            throw new IllegalStateException("A votação do MVP não está aberta para este jogo");
        }
        return session;
    }

    private void requireVoter(List<Profile> players, Profile me) {
        if (players.size() < MIN_PLAYERS) {
            throw new IllegalStateException("A votação do MVP não está aberta para este jogo");
        }
        if (players.stream().noneMatch(p -> Objects.equals(p.getId(), me.getId()))) {
            throw new AccessDeniedException("Só quem jogou pode votar no MVP");
        }
    }

    private void save(Session session, Profile voter, Profile candidate) {
        Instant now = Instant.now();
        SessionMvpVote vote = voteRepository.findBySessionIdAndVoterId(session.getId(), voter.getId())
                .orElseGet(() -> SessionMvpVote.builder().session(session).voter(voter).createdAt(now).build());
        vote.setCandidate(candidate);
        vote.setUpdatedAt(now);
        voteRepository.save(vote);
    }

    /** Registered players still in the game and not marked absent, in sign-up order. */
    private List<Profile> players(Session session) {
        return participantRepository.findBySessionIdAndStateOrderByJoinedAtAsc(session.getId(), ParticipantState.ACTIVE)
                .stream()
                .filter(p -> p.getAttendanceStatus() != AttendanceStatus.NO_SHOW)
                .map(SessionParticipant::getProfile)
                .filter(Objects::nonNull)
                .toList();
    }

    static boolean eligibleGame(Session session) {
        return session != null
                && session.getGameDate() != null
                && session.getStatus() != SessionStatus.CANCELLED
                && session.getProblemType() != SessionProblemType.NOT_OCCURRED
                && !Boolean.FALSE.equals(session.getEnabled());
    }

    static Instant closesAt(Session session) {
        return session.getGameDate().toInstant().plus(OPENS_AFTER_START).plus(WINDOW);
    }

    private Candidate candidate(Profile p) {
        String name = p.getFullName() != null && !p.getFullName().isBlank() ? p.getFullName().trim() : p.getUsername();
        return new Candidate(p.getUsername(), name, p.getProfilePicUrl());
    }

    private static Long profileIdOf(CommunityRoundEntry entry) {
        if (entry.getProfile() != null) return entry.getProfile().getId();
        if (entry.getCommunityPlayer() != null && entry.getCommunityPlayer().getProfile() != null) {
            return entry.getCommunityPlayer().getProfile().getId();
        }
        return null;
    }

    private Profile profile(String username) {
        return profileRepository.findUserByUsernameIgnoreCase(username)
                .orElseThrow(() -> new UserNotFoundException("User not found"));
    }
}
