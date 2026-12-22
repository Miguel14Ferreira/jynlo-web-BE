package com.example.desporto24.service;

import com.example.desporto24.enumeration.AttendanceStatus;
import com.example.desporto24.enumeration.CommunityMatchResult;
import com.example.desporto24.enumeration.CommunityRole;
import com.example.desporto24.enumeration.ParticipantState;
import com.example.desporto24.enumeration.SessionStatus;
import com.example.desporto24.model.Profile;
import com.example.desporto24.model.Session;
import com.example.desporto24.model.community.CommunityRound;
import com.example.desporto24.model.dto.community.CommunityRoundEntryRequest;
import com.example.desporto24.model.dto.community.CommunityRoundResponse;
import com.example.desporto24.model.dto.community.CommunitySessionResultRequest;
import com.example.desporto24.model.dto.community.CreateCommunityRoundRequest;
import com.example.desporto24.model.session.SessionParticipant;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.SessionRepository;
import com.example.desporto24.repository.community.CommunityMemberRepository;
import com.example.desporto24.repository.community.CommunityRepository;
import com.example.desporto24.repository.community.CommunityRoundRepository;
import com.example.desporto24.repository.session.SessionParticipantRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class CommunitySessionResultService {
    private final CommunityRepository communities;
    private final CommunityMemberRepository memberships;
    private final ProfileRepository profiles;
    private final SessionRepository sessions;
    private final SessionParticipantRepository participants;
    private final CommunityRoundRepository rounds;
    private final CommunityCompetitionService competition;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.repository.community.CommunityRoundEntryRepository roundEntries;

    /** Optional so tests can build the service without them: players from the WhatsApp link. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.repository.session.SessionGuestRequestRepository guestRequests;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.repository.community.CommunityPlayerRepository communityPlayers;

    /** Optional: the players' MVP vote, copied to a round recorded after the vote closed. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private SessionMvpService mvpVotes;

    private void applySettledMvp(Session session) {
        if (mvpVotes != null && session != null && session.getMvpSettledAt() != null) {
            mvpVotes.applyToCommunityRound(session);
        }
    }

    private List<com.example.desporto24.model.session.SessionGuestRequest> approvedGuests(Long sessionId) {
        if (guestRequests == null) return List.of();
        return guestRequests.findBySessionIdAndStatusOrderByCreatedAtAsc(sessionId,
                com.example.desporto24.model.session.SessionGuestRequest.State.APPROVED);
    }

    /**
     * The table name of a player who confirmed through the WhatsApp link. Someone who picked a name
     * from the table keeps it; a new name becomes a new player of this community's table.
     */
    /** Table row of an account that played a season game without being a member. */
    private com.example.desporto24.model.community.CommunityPlayer tablePlayerForAccount(
            com.example.desporto24.model.community.Community community, Profile profile) {
        if (communityPlayers == null) throw new IllegalStateException("Jogadores da classificação indisponíveis");
        var existing = communityPlayers.findByCommunityIdAndProfileId(community.getId(), profile.getId());
        if (existing.isPresent()) return existing.get();
        String base = profile.getNickname() != null && !profile.getNickname().isBlank()
                ? profile.getNickname().trim() : profile.getUsername();
        String display = base;
        if (communityPlayers.findByCommunityIdAndNormalizedName(community.getId(), display.toLowerCase(Locale.ROOT)).isPresent())
            display = base + " (@" + profile.getUsername() + ")";
        if (display.length() > 120) display = display.substring(0, 120);
        return communityPlayers.saveAndFlush(com.example.desporto24.model.community.CommunityPlayer.builder()
                .community(community).displayName(display).normalizedName(display.toLowerCase(Locale.ROOT))
                .profile(profile).createdAt(Instant.now()).build());
    }

    /** "Jogaram pessoas de fora": accounts in this game that are not members, for the admins to invite or not. */
    @Transactional(readOnly = true)
    public List<String> outsiders(Long communityId, Long sessionId, String actorUsername) {
        roster(communityId, sessionId, actorUsername);
        return participants.findBySessionIdAndStateOrderByJoinedAtAsc(sessionId, ParticipantState.ACTIVE).stream()
                .map(SessionParticipant::getProfile)
                .filter(p -> p != null && p.getUsername() != null
                        && memberships.findByCommunityIdAndProfileId(communityId, p.getId()).isEmpty())
                .map(Profile::getUsername).toList();
    }

    private com.example.desporto24.model.community.CommunityPlayer tablePlayerFor(
            com.example.desporto24.model.community.Community community,
            com.example.desporto24.model.session.SessionGuestRequest guest) {
        if (guest.getCommunityPlayer() != null) return guest.getCommunityPlayer();
        if (communityPlayers == null) throw new IllegalStateException("Jogadores da classificação indisponíveis");
        String display = guest.getDisplayName() == null ? "" : guest.getDisplayName().trim();
        if (display.isEmpty()) throw new IllegalArgumentException("Jogador convidado sem nome");
        if (display.length() > 120) display = display.substring(0, 120);
        String normalized = display.toLowerCase(Locale.ROOT);
        var existing = communityPlayers.findByCommunityIdAndNormalizedName(community.getId(), normalized);
        if (existing.isPresent()) return existing.get();
        return communityPlayers.saveAndFlush(com.example.desporto24.model.community.CommunityPlayer.builder()
                .community(community)
                .displayName(display)
                .normalizedName(normalized)
                .createdAt(Instant.now())
                .build());
    }

    /** Roster for admins: the generic session roster API intentionally requires
     * session participation, but community admins may not have joined this match.
     */
    @Transactional(readOnly = true)
    public List<com.example.desporto24.model.dto.session.SessionParticipantResponse> roster(
            Long communityId, Long sessionId, String actorUsername) {
        Profile actor = profiles.findUserByUsernameIgnoreCase(actorUsername)
                .orElseThrow(() -> new AccessDeniedException("Utilizador desconhecido"));
        var membership = memberships.findByCommunityIdAndProfileId(communityId, actor.getId())
                .orElseThrow(() -> new AccessDeniedException("Não pertences a esta comunidade"));
        if (membership.getRole() != CommunityRole.OWNER && membership.getRole() != CommunityRole.ADMIN)
            throw new AccessDeniedException("Só a administração pode registar resultados");
        var community = communities.findById(communityId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Comunidade inexistente"));
        if (!community.isRankingsEnabled())
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A classificação não está ativa");
        if (sessions.findById(sessionId)
                .filter(s -> s.getCommunity() != null && communityId.equals(s.getCommunity().getId())
                        || s.getSeasonCompetition() != null
                        && communityId.equals(s.getSeasonCompetition().getCommunity().getId()))
                .isEmpty())
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Sessão fora desta comunidade");
        var accounts = participants.findBySessionIdAndStateOrderByJoinedAtAsc(sessionId, ParticipantState.ACTIVE)
                .stream()
                .map(p -> new com.example.desporto24.model.dto.session.SessionParticipantResponse(
                        p.getId(), p.getProfile().getUsername(),
                        p.getAttendanceStatus(), p.getJoinedAt(), p.getTeamCode()));
        var guests = approvedGuests(sessionId).stream()
                .map(g -> new com.example.desporto24.model.dto.session.SessionParticipantResponse(
                        null, "guest:" + g.getId(), null, g.getCreatedAt(), g.getTeamCode(), null,
                        g.getDisplayName(), true));
        return java.util.stream.Stream.concat(accounts, guests).toList();
    }

    /** Feature negotiation prevents older servers from silently dropping
     * optional player statistics while still accepting a W/D/L round.
     * Apply the same administrator and community checks as roster access.
     */
    /**
     * format: TEAMS (A/B/empate), RACE (finishing order with optional time), PLACEMENT (final
     * placing of an individual judged/scored/measured sport) or NONE (activities: nobody wins).
     * race is true for RACE and PLACEMENT, for clients that only know the ordered entry.
     */
    public record ResultCapabilities(boolean footballGoalsAssists, boolean footballFinalScore, int version,
                                     boolean race, String format) {}

    static String format(Session session) {
        String sport = session == null ? null : session.getSport();
        if (CommunityRoundEventType.isRaceEvent(sport, null)) return "RACE";
        if (CommunityRoundEventType.isPlacementSport(sport)) return "PLACEMENT";
        if (CommunityRoundEventType.isActivitySport(sport)) return "NONE";
        return "TEAMS";
    }

    /** Race and individual sports are recorded as an order of places, not team A against B. */
    static boolean isRace(Session session) {
        String format = format(session);
        return "RACE".equals(format) || "PLACEMENT".equals(format);
    }

    @Transactional(readOnly = true)
    public ResultCapabilities capabilities(Long communityId, Long sessionId, String actorUsername) {
        roster(communityId, sessionId, actorUsername);
        var session = sessions.findById(sessionId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Sessão não encontrada"));
        boolean football = "Futebol".equalsIgnoreCase(session.getSport());
        return new ResultCapabilities(football, football, 1, isRace(session), format(session));
    }

    @Transactional(readOnly = true)
    public List<Long> recordedSessionIds(Long communityId, String actorUsername) {
        Profile actor = profiles.findUserByUsernameIgnoreCase(actorUsername)
                .orElseThrow(() -> new AccessDeniedException("Utilizador desconhecido"));
        var membership = memberships.findByCommunityIdAndProfileId(communityId, actor.getId())
                .orElseThrow(() -> new AccessDeniedException("Não pertences a esta comunidade"));
        if (membership.getRole() != CommunityRole.OWNER && membership.getRole() != CommunityRole.ADMIN)
            throw new AccessDeniedException("Só a administração pode consultar resultados por sessão");
        return rounds.findRecordedSessionIds(communityId);
    }

    /** The result already recorded for a game, to prefill "Editar jornada". Empty when there is none. */
    public record RecordedPlayer(String username, String name, String team, int goals, int assists,
                                 Integer position, java.math.BigDecimal elapsedSeconds) {}
    public record Recorded(Long roundId, String outcome, Integer scoreA, Integer scoreB, List<RecordedPlayer> players) {}

    @Transactional(readOnly = true)
    public java.util.Optional<Recorded> recorded(Long communityId, Long sessionId, String actorUsername) {
        Profile actor = profiles.findUserByUsernameIgnoreCase(actorUsername)
                .orElseThrow(() -> new AccessDeniedException("Utilizador desconhecido"));
        var membership = memberships.findByCommunityIdAndProfileId(communityId, actor.getId())
                .orElseThrow(() -> new AccessDeniedException("Não pertences a esta comunidade"));
        if (membership.getRole() != CommunityRole.OWNER && membership.getRole() != CommunityRole.ADMIN) {
            throw new AccessDeniedException("Só a administração pode editar os resultados das sessões");
        }
        return rounds.findBySourceSessionId(sessionId)
                .filter(round -> round.getCommunity() != null && communityId.equals(round.getCommunity().getId()))
                .map(round -> {
                    List<RecordedPlayer> players = new java.util.ArrayList<>();
                    String outcome = "DRAW";
                    for (var entry : roundEntries.findByRoundIdOrderByIdAsc(round.getId())) {
                        String team = entry.getTeam();
                        if ("A".equals(team) && entry.getResult() != null) {
                            outcome = switch (entry.getResult().name()) { case "WIN" -> "A"; case "LOSS" -> "B"; default -> "DRAW"; };
                        }
                        String username = entry.getProfile() == null ? null : entry.getProfile().getUsername();
                        String name = entry.getCommunityPlayer() == null ? username : entry.getCommunityPlayer().getDisplayName();
                        players.add(new RecordedPlayer(username, name, team, entry.getGoals(), entry.getAssists(),
                                entry.getFinishPosition(), entry.getElapsedSeconds()));
                    }
                    if (CommunityRoundEventType.isRaceEvent(round.getSport(), round.getEventType())) {
                        outcome = "RACE";
                        players.sort(java.util.Comparator.comparing(RecordedPlayer::position,
                                java.util.Comparator.nullsLast(Integer::compare)));
                    }
                    return new Recorded(round.getId(), outcome, round.getTeamScoreA(), round.getTeamScoreB(), players);
                });
    }

    /** "Editar jornada" for a game: replaces its recorded round in one transaction. */
    @Transactional
    public CommunityRoundResponse replace(Long communityId, Long sessionId, String actorUsername,
                                          CommunitySessionResultRequest input) {
        rounds.findBySourceSessionId(sessionId)
                .filter(round -> round.getCommunity() != null && communityId.equals(round.getCommunity().getId()))
                .ifPresent(round -> {
                    competition.deleteRound(communityId, round.getId(), actorUsername);
                    rounds.flush();
                });
        return record(communityId, sessionId, actorUsername, input);
    }

    /** A completed session has one independently editable, season-bound competition round.
     * Locking the session row serializes two simultaneous confirmations. The database
     * also enforces unique source_session_id in case another path is introduced later.
     */
    @Transactional
    public CommunityRoundResponse record(Long communityId, Long sessionId,
                                         String actorUsername, CommunitySessionResultRequest input) {
        var community = communities.findById(communityId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Comunidade inexistente"));
        Profile actor = profiles.findUserByUsernameIgnoreCase(actorUsername)
                .orElseThrow(() -> new AccessDeniedException("Utilizador desconhecido"));
        var membership = memberships.findByCommunityIdAndProfileId(communityId, actor.getId())
                .orElseThrow(() -> new AccessDeniedException("Não pertences a esta comunidade"));
        if (membership.getRole() != CommunityRole.OWNER && membership.getRole() != CommunityRole.ADMIN) {
            throw new AccessDeniedException("Só a administração pode validar os resultados das sessões");
        }
        if (!community.isRankingsEnabled()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A classificação não está ativa nesta comunidade");
        }
        Session session = sessions.lockForCommunityResult(communityId, sessionId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Sessão indisponível nesta comunidade"));
        if (session.getSeasonCompetition() != null
                && (!session.getSeasonCompetition().isActive()
                    || !communityId.equals(session.getSeasonCompetition().getCommunity().getId()))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "A época deste jogo já não está ativa nesta comunidade");
        }
        if (session.getStatus() == SessionStatus.CANCELLED ||
                session.getGameDate() == null ||
                !session.getGameDate().toInstant().isBefore(Instant.now())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Só é possível registar resultados de sessões realizadas e não canceladas");
        }
        if (rounds.existsByCommunityIdAndSourceSessionId(communityId, sessionId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Esta sessão já tem uma jornada registada");
        }
        List<SessionParticipant> eligible = participants.findBySessionIdAndStateOrderByJoinedAtAsc(
                sessionId, ParticipantState.ACTIVE);
        // Only sessions created with the new policy enforce an automatic minimum.
        // Historical sessions have no persisted minimum and retain their prior rules.
        if (session.getMinParticipants() != null) {
            int totalConfirmed = com.example.desporto24.service.SessionCapacity.totalConfirmed(
                    session, participants.countBySessionIdAndState(sessionId, ParticipantState.ACTIVE));
            int minRequired = com.example.desporto24.service.SessionMinimumPlayers.required(session);
            if (totalConfirmed < minRequired) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Esta sessão não atingiu o mínimo de " + minRequired +
                        " jogadores para validar resultados");
            }
        }
        Map<String, com.example.desporto24.model.session.SessionGuestRequest> guestsByKey = new HashMap<>();
        for (var guest : approvedGuests(sessionId)) guestsByKey.put("guest:" + guest.getId(), guest);
        Map<String, SessionParticipant> eligibleByName = new HashMap<>();
        for (var participant : eligible) {
            if (participant.getAttendanceStatus() != AttendanceStatus.NO_SHOW &&
                    participant.getAttendanceStatus() != AttendanceStatus.LATE_CANCELLED) {
                eligibleByName.put(participant.getProfile().getUsername().toLowerCase(Locale.ROOT),
                        participant);
            }
        }
        if ("NONE".equals(format(session))) {
            throw new IllegalArgumentException("Esta atividade não tem vencedores, por isso não há resultado a registar");
        }
        if (isRace(session)) {
            return recordRace(community, communityId, sessionId, actorUsername, session, input,
                    eligibleByName, guestsByKey);
        }
        if (input == null || input.outcome() == null || input.players() == null ||
                input.players().size() < 2 || input.players().size() > 100) {
            throw new IllegalArgumentException("Seleciona pelo menos dois participantes e indica o resultado");
        }
        boolean hasScoreA = input.scoreA() != null, hasScoreB = input.scoreB() != null;
        if (hasScoreA != hasScoreB)
            throw new IllegalArgumentException("Preenche o marcador das duas equipas ou deixa ambos vazios");
        if (hasScoreA) {
            if (!"Futebol".equalsIgnoreCase(session.getSport()))
                throw new IllegalArgumentException("Este marcador oficial só está disponível para Futebol");
            if (input.scoreA() < 0 || input.scoreA() > 99
                    || input.scoreB() < 0 || input.scoreB() > 99)
                throw new IllegalArgumentException("Marcador oficial deve estar entre 0 e 99");
            CommunitySessionResultRequest.Outcome derived = input.scoreA().equals(input.scoreB())
                    ? CommunitySessionResultRequest.Outcome.DRAW
                    : input.scoreA() > input.scoreB()
                        ? CommunitySessionResultRequest.Outcome.A
                        : CommunitySessionResultRequest.Outcome.B;
            if (derived != input.outcome())
                throw new IllegalArgumentException("O vencedor selecionado não corresponde ao marcador");
        }
        Set<String> unique = new HashSet<>();
        int teamA = 0;
        int teamB = 0;
        var entries = new java.util.ArrayList<CommunityRoundEntryRequest>();
        for (var player : input.players()) {
            if (player == null || player.username() == null || player.team() == null)
                throw new IllegalArgumentException("Cada participante precisa de uma equipa");
            String key = player.username().trim().toLowerCase(Locale.ROOT);
            SessionParticipant registered = eligibleByName.get(key);
            var guest = guestsByKey.get(key);
            if ((registered == null && guest == null) || !unique.add(key)) {
                throw new IllegalArgumentException(
                        "Só os inscritos ativos e não repetidos podem contar para esta jornada");
            }
            if (player.team() == CommunitySessionResultRequest.Team.A) teamA++; else teamB++;
            // Individual scoring is explicitly reported; it must never be invented
            // from a team victory. Other sports retain the existing W/D/L contract.
            if ((player.goals() != null || player.assists() != null)
                    && !"Futebol".equalsIgnoreCase(session.getSport())) {
                throw new IllegalArgumentException(
                        "Golos e assistências individuais só estão disponíveis para Futebol");
            }
            if (player.goals() != null && (player.goals() < 0 || player.goals() > 99)
                    || player.assists() != null && (player.assists() < 0 || player.assists() > 99)) {
                throw new IllegalArgumentException("Cada estatística deve estar entre 0 e 99");
            }
            CommunityMatchResult result = input.outcome() == CommunitySessionResultRequest.Outcome.DRAW
                    ? CommunityMatchResult.DRAW
                    : player.team().name().equals(input.outcome().name())
                        ? CommunityMatchResult.WIN : CommunityMatchResult.LOSS;
            // Null means unreported, preserved as the historical zero in
            // standings. Explicit numeric values are trusted only after validation.
            // Without an account the player still counts: their name in the table moves, like an Excel import.
            // An account from outside the community (open season game) counts too, under its own table row.
            String entryKey = registered == null
                    ? CommunityCompetitionService.TABLE_PLAYER_PREFIX + tablePlayerFor(community, guest).getId()
                    : communityPlayers == null
                        || memberships.findByCommunityIdAndProfileId(communityId, registered.getProfile().getId()).isPresent()
                    ? registered.getProfile().getUsername()
                    : CommunityCompetitionService.TABLE_PLAYER_PREFIX + tablePlayerForAccount(community, registered.getProfile()).getId();
            entries.add(new CommunityRoundEntryRequest(
                    entryKey, player.team().name(),
                    result, player.goals() == null ? 0 : player.goals(),
                    player.assists() == null ? 0 : player.assists(), false, false));
        }
        if (teamA == 0 || teamB == 0)
            throw new IllegalArgumentException("Seleciona jogadores para as duas equipas");

        var response = competition.createRoundFromGame(communityId, actorUsername,
                hasScoreA ? new CreateCommunityRoundRequest(
                        "Sessão #" + sessionId, session.getGameDate().toInstant(),
                        entries, session.getSport(), null, null, "FOOTBALL_FINAL", null,
                        null, null,
                        new com.example.desporto24.model.dto.community.CommunityTeamFinalScore(
                                input.scoreA(), input.scoreB()))
                        : new CreateCommunityRoundRequest(
                        "Sessão #" + sessionId, session.getGameDate().toInstant(),
                        entries, session.getSport()));
        CommunityRound round = rounds.findById(response.id())
                .orElseThrow(() -> new IllegalStateException("Jornada não guardada"));
        round.setSourceSessionId(sessionId);
        rounds.saveAndFlush(round);
        applySettledMvp(session);
        return response;
    }

    /** Account or table key for a participant; the same rule as team results. */
    private String entryKeyFor(com.example.desporto24.model.community.Community community, Long communityId,
                               SessionParticipant registered,
                               com.example.desporto24.model.session.SessionGuestRequest guest) {
        return registered == null
                ? CommunityCompetitionService.TABLE_PLAYER_PREFIX + tablePlayerFor(community, guest).getId()
                : communityPlayers == null
                    || memberships.findByCommunityIdAndProfileId(communityId, registered.getProfile().getId()).isPresent()
                ? registered.getProfile().getUsername()
                : CommunityCompetitionService.TABLE_PLAYER_PREFIX + tablePlayerForAccount(community, registered.getProfile()).getId();
    }

    /** Race sports: each finisher gets a unique position (1 = first); points come from the season's place rule. */
    private CommunityRoundResponse recordRace(com.example.desporto24.model.community.Community community,
            Long communityId, Long sessionId, String actorUsername, Session session,
            CommunitySessionResultRequest input, Map<String, SessionParticipant> eligibleByName,
            Map<String, com.example.desporto24.model.session.SessionGuestRequest> guestsByKey) {
        if (input == null || input.players() == null || input.players().isEmpty() || input.players().size() > 100) {
            throw new IllegalArgumentException("Indica a ordem de chegada de quem participou");
        }
        if (input.scoreA() != null || input.scoreB() != null) {
            throw new IllegalArgumentException("Uma prova não tem marcador de equipas");
        }
        Set<String> unique = new HashSet<>();
        Set<Integer> positions = new HashSet<>();
        var entries = new java.util.ArrayList<CommunityRoundEntryRequest>();
        for (var player : input.players()) {
            if (player == null || player.username() == null || player.position() == null || player.position() < 1)
                throw new IllegalArgumentException("Cada participante precisa da sua posição de chegada");
            if (player.goals() != null || player.assists() != null)
                throw new IllegalArgumentException("Uma prova não tem golos nem assistências");
            if (!positions.add(player.position()))
                throw new IllegalArgumentException("As posições de chegada têm de ser únicas");
            String key = player.username().trim().toLowerCase(Locale.ROOT);
            SessionParticipant registered = eligibleByName.get(key);
            var guest = guestsByKey.get(key);
            if ((registered == null && guest == null) || !unique.add(key)) {
                throw new IllegalArgumentException(
                        "Só os inscritos ativos e não repetidos podem contar para esta prova");
            }
            entries.add(new CommunityRoundEntryRequest(
                    entryKeyFor(community, communityId, registered, guest), null,
                    CommunityMatchResult.DRAW, 0, 0, false, false,
                    player.position(), player.elapsedSeconds(), null, null, null));
        }
        boolean placement = "PLACEMENT".equals(format(session));
        if (placement && input.players().stream().anyMatch(p -> p != null && p.elapsedSeconds() != null)) {
            throw new IllegalArgumentException("Nesta modalidade regista-se só a classificação final, sem tempos");
        }
        var response = competition.createRoundFromGame(communityId, actorUsername,
                new CreateCommunityRoundRequest("Sessão #" + sessionId, session.getGameDate().toInstant(),
                        entries, session.getSport(), null, null,
                        placement ? CommunityRoundEventType.PLACEMENT : null, null, null, null, null));
        CommunityRound round = rounds.findById(response.id())
                .orElseThrow(() -> new IllegalStateException("Jornada não guardada"));
        round.setSourceSessionId(sessionId);
        rounds.saveAndFlush(round);
        applySettledMvp(session);
        return response;
    }
}
