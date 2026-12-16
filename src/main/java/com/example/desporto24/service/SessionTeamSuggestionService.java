package com.example.desporto24.service;

import com.example.desporto24.enumeration.CommunityMatchResult;
import com.example.desporto24.enumeration.ParticipantState;
import com.example.desporto24.exception.SessionNotFound;
import com.example.desporto24.exception.UserNotFoundException;
import com.example.desporto24.model.Profile;
import com.example.desporto24.model.Session;
import com.example.desporto24.model.community.CommunityRoundEntry;
import com.example.desporto24.model.dto.session.SessionTeamPlayerResponse;
import com.example.desporto24.model.dto.session.ConfirmRandomSessionTeamsRequest;
import com.example.desporto24.model.dto.session.SessionTeamSuggestionResponse;
import com.example.desporto24.model.session.SessionParticipant;
import com.example.desporto24.model.session.SessionGuestRequest;
import com.example.desporto24.model.community.CommunityPlayer;
import com.example.desporto24.repository.session.SessionGuestRequestRepository;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.SessionRepository;
import com.example.desporto24.repository.community.CommunityRoundEntryRepository;
import com.example.desporto24.repository.community.CommunitySeasonRepository;
import com.example.desporto24.repository.community.CommunityStandingsArchiveRepository;
import com.example.desporto24.repository.session.SessionParticipantRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.HashSet;
import java.util.Collections;
import java.security.SecureRandom;

import static com.example.desporto24.constant.UserImplConstant.NO_USER_FOUND_BY_USERNAME;

@Service
@RequiredArgsConstructor
public class SessionTeamSuggestionService {

    private final SessionRepository sessionRepository;
    private final ProfileRepository profileRepository;
    private final SessionParticipantRepository participantRepository;
    private final CommunityRoundEntryRepository roundEntryRepository;
    private final CommunitySeasonRepository seasonRepository;
    private final CommunityStandingsArchiveRepository standingsArchiveRepository;
    private final CommunityExcelTeamBalancer excelBalancer;
    private final SessionGuestRequestRepository guestRequests;
    private final SessionGuestTeamBalancer guestBalancer;
    /** Optional so unit tests that build the service by hand keep working. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private SessionNotificationService sessionNotifications;

    /** Optional so tests can build the service without it: names from the table linked to an account. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.repository.community.CommunityHistoricalPlayerLinkRepository historicalLinks;

    static final int MIN_PLAYERS_FOR_TEAMS = 4;

    @Transactional
    public SessionTeamSuggestionResponse confirm(Long sessionId, String username) {
        return confirm(sessionId, username, "FORM");
    }

    @Transactional
    public SessionTeamSuggestionResponse confirm(Long sessionId, String username, String source) {
        return confirm(sessionId, username, source, null);
    }

    @Transactional
    public SessionTeamSuggestionResponse confirm(Long sessionId, String username, String source,
                                                   ConfirmRandomSessionTeamsRequest assignment) {
        // Serialise confirmation with joins, departures, removals and waitlist promotions.
        // Otherwise a confirmed assignment can be based on a stale participant roster.
        sessionRepository.findByIdForUpdate(sessionId)
                .orElseThrow(() -> new SessionNotFound("Session not found"));
        SessionTeamSuggestionResponse suggestion = suggest(sessionId, username, source);
        if (("RANDOM".equals(source) || "MANUAL".equals(source))) {
            if (assignment == null || assignment.teamA() == null || assignment.teamB() == null) {
                throw new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.BAD_REQUEST, "Indica as equipas sorteadas para confirmar");
            }
            Map<String, SessionTeamPlayerResponse> eligible = new HashMap<>();
            suggestion.teamA().forEach(p -> eligible.put(p.username(), p));
            suggestion.teamB().forEach(p -> eligible.put(p.username(), p));
            List<String> selected = new ArrayList<>(assignment.teamA());
            selected.addAll(assignment.teamB());
            if (selected.size() != eligible.size() || new HashSet<>(selected).size() != eligible.size()
                    || !eligible.keySet().containsAll(selected)
                    || Math.abs(assignment.teamA().size() - assignment.teamB().size()) > 1) {
                throw new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.CONFLICT, "O sorteio já não corresponde aos participantes atuais");
            }
            suggestion = new SessionTeamSuggestionResponse(
                    assignment.teamA().stream().map(eligible::get).toList(),
                    assignment.teamB().stream().map(eligible::get).toList(),
                    0, 0, 0, selected.size());
        }

        List<SessionParticipant> participants = participantRepository
                .findBySessionIdAndStateOrderByJoinedAtAsc(sessionId, ParticipantState.ACTIVE);

        Map<String, String> teamByUsername = new HashMap<>();
        suggestion.teamA().forEach(player -> teamByUsername.put(player.username(), "A"));
        suggestion.teamB().forEach(player -> teamByUsername.put(player.username(), "B"));

        Map<String, String> previousTeams = new HashMap<>();
        for (SessionParticipant participant : participants) {
            if (participant.getProfile() != null && participant.getTeamCode() != null) {
                previousTeams.put(participant.getProfile().getUsername(), participant.getTeamCode());
            }
            participant.setTeamCode(teamByUsername.get(participant.getProfile().getUsername()));
        }
        participantRepository.saveAll(participants);
        if (sessionNotifications != null) {
            sessionRepository.findById(sessionId).ifPresent(session ->
                    sessionNotifications.notifyTeamsReady(session, teamByUsername, previousTeams));
        }
        List<SessionGuestRequest> approved=guestRequests
                .findBySessionIdAndStatusOrderByCreatedAtAsc(sessionId,
                    SessionGuestRequest.State.APPROVED);
        Map<String,String> assigned=new HashMap<>();
        suggestion.teamA().stream().filter(SessionTeamPlayerResponse::guest)
                .forEach(p->assigned.put(p.username(),"A"));
        suggestion.teamB().stream().filter(SessionTeamPlayerResponse::guest)
                .forEach(p->assigned.put(p.username(),"B"));
        for(SessionGuestRequest g:approved){
            g.setTeamCode(assigned.get("guest:"+g.getId()));
        }
        if(!approved.isEmpty())guestRequests.saveAll(approved);
        return suggestion;
    }

    /**
     * "Top 5 vs Bottom 5": the same strength as the balanced teams, but the better half of the
     * players against the other half. With an odd number the extra player joins the weaker team.
     */
    static SessionTeamSuggestionResponse topVersusBottom(SessionTeamSuggestionResponse balanced) {
        List<SessionTeamPlayerResponse> everyone = new ArrayList<>(balanced.teamA());
        everyone.addAll(balanced.teamB());
        everyone.sort(java.util.Comparator.comparingDouble(SessionTeamPlayerResponse::strengthScore).reversed()
                .thenComparing(SessionTeamPlayerResponse::username));
        int top = everyone.size() / 2;
        List<SessionTeamPlayerResponse> a = List.copyOf(everyone.subList(0, top));
        List<SessionTeamPlayerResponse> b = List.copyOf(everyone.subList(top, everyone.size()));
        double scoreA = a.stream().mapToDouble(SessionTeamPlayerResponse::strengthScore).sum();
        double scoreB = b.stream().mapToDouble(SessionTeamPlayerResponse::strengthScore).sum();
        return new SessionTeamSuggestionResponse(a, b, Math.round(scoreA * 100) / 100.0,
                Math.round(scoreB * 100) / 100.0, balanced.playersWithStats(), balanced.totalPlayers());
    }

    @Transactional(readOnly = true)
    public SessionTeamSuggestionResponse suggest(Long sessionId, String username) {
        return suggest(sessionId, username, "FORM");
    }

    @Transactional(readOnly = true)
    public SessionTeamSuggestionResponse suggest(Long sessionId, String username, String source) {
        if ("TOP_BOTTOM".equals(source)) {
            return topVersusBottom(suggest(sessionId, username, "AUTO"));
        }
        if (!"AUTO".equals(source) && !"FORM".equals(source) && !"EXCEL_POINTS".equals(source) && !"RANDOM".equals(source) && !"MANUAL".equals(source)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.BAD_REQUEST, "Origem de classificação inválida");
        }
        Session session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new SessionNotFound("Session not found"));
        Profile actor = profileRepository.findUserByUsername(username)
                .orElseThrow(() -> new UserNotFoundException(NO_USER_FOUND_BY_USERNAME));

        if (session.getProfile() == null || !session.getProfile().getId().equals(actor.getId())) {
            throw new AccessDeniedException("Só o criador pode gerar equipas");
        }
        if (TeamBalancingSportPolicy.rankingCommunity(session) == null
                && !"RANDOM".equals(source) && !"MANUAL".equals(source)) {
            throw new IllegalStateException("É necessária uma comunidade para equilibrar por classificação");
        }

        boolean anyoneMayPlay = "RANDOM".equals(source) || "MANUAL".equals(source);
        int approvedGuests = (int) guestRequests.countBySessionIdAndStatus(sessionId, SessionGuestRequest.State.APPROVED);
        if (!TeamBalancingSportPolicy.isEligible(session, anyoneMayPlay)
                && !(!anyoneMayPlay && TeamBalancingSportPolicy.isEligibleWithGuests(session, approvedGuests))) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.CONFLICT,
                    "A modalidade ou o número de participantes não permite duas equipas equilibradas");
        }

        List<SessionParticipant> participants = participantRepository
                .findBySessionIdAndStateOrderByJoinedAtAsc(sessionId, ParticipantState.ACTIVE);

        List<SessionGuestRequest> guests=guestRequests
                .findBySessionIdAndStatusOrderByCreatedAtAsc(sessionId,SessionGuestRequest.State.APPROVED);
        int maxParticipants = session.getMaxParticipants() == null ? 0 : session.getMaxParticipants();
        int external=session.getExternalConfirmedParticipants()==null?0:
                session.getExternalConfirmedParticipants();
        // Teams can be made before the game fills up (from 4 identified players); whoever joins later
        // stays without a team until the organiser makes the teams again.
        int identified=participants.size()+guests.size();
        if (identified<MIN_PLAYERS_FOR_TEAMS || identified>maxParticipants || external!=guests.size()) {
            throw new IllegalStateException("São precisos pelo menos 4 jogadores confirmados e identificados para fazer equipas");
        }
        if ("RANDOM".equals(source) || "MANUAL".equals(source)) {
            List<SessionTeamPlayerResponse> shuffled = new ArrayList<>();
            Map<Long, String> names = communityNames(session);
            for (SessionParticipant p : participants) {
                String handle = p.getProfile().getUsername();
                shuffled.add(new SessionTeamPlayerResponse(handle, 0, false, 0, 0, 0, 0,
                        names.getOrDefault(p.getProfile().getId(), handle), false));
            }
            for (SessionGuestRequest g : guests) {
                shuffled.add(new SessionTeamPlayerResponse("guest:" + g.getId(), 0, false, 0, 0, 0, 0,
                        g.getDisplayName(), true));
            }
            if ("RANDOM".equals(source)) Collections.shuffle(shuffled, new SecureRandom());
            int midpoint = (shuffled.size() + 1) / 2;
            return new SessionTeamSuggestionResponse(List.copyOf(shuffled.subList(0, midpoint)),
                    List.copyOf(shuffled.subList(midpoint, shuffled.size())), 0, 0, 0, shuffled.size());
        }
        // Automatically use the selected community's active season, falling back to
        // an existing imported ranking only when that season has no recorded results.
        // Never mix historic rounds into the active season's player strength.
        Long communityId = TeamBalancingSportPolicy.rankingCommunity(session).getId();
        var activeSeason = seasonRepository.findByCommunityIdAndActiveTrueOrderByCreatedAtDesc(communityId)
                .stream().filter(season -> season.getSport() == null
                        || season.getSport().equalsIgnoreCase(session.getSport()))
                .findFirst();
        List<CommunityRoundEntry> seasonEntries = activeSeason
                .map(season -> roundEntryRepository.findByRoundSeasonIdOrderByRoundPlayedAtAscRoundIdAscIdAsc(season.getId()))
                .orElseGet(List::of);
        String rankingSource = source;
        if ("AUTO".equals(source)) {
            if (!seasonEntries.isEmpty()) {
                // The season table also knows players invited through the WhatsApp link.
                rankingSource = "FORM";
            } else if (standingsArchiveRepository.findFirstByCommunityIdAndEntryTypeOrderByCreatedAtDescIdDesc(
                    communityId, "INDIVIDUAL").isPresent()) {
                rankingSource = "EXCEL_POINTS";
            } else {
                throw new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.CONFLICT,
                        "A comunidade ainda não tem classificações disponíveis para equilibrar equipas");
            }
        }
        if (!guests.isEmpty() && !"FORM".equals(rankingSource)) {
            if (!"EXCEL_POINTS".equals(rankingSource)) {
                throw new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.CONFLICT,
                        "Para convidados usa Fazer equipas com base na classificação Excel");
            }
            return guestBalancer.suggest(session,participants,guests);
        }
        if ("EXCEL_POINTS".equals(rankingSource)) {
            return excelBalancer.suggest(session, participants);
        }

        Map<Long, PlayerStats> statsByProfile = new HashMap<>();
        Map<Long, PlayerStats> statsByCommunityPlayer = new HashMap<>();
        for (CommunityRoundEntry entry : seasonEntries) {
            if (entry.getCommunityPlayer() != null && entry.getCommunityPlayer().getId() != null) {
                statsByCommunityPlayer.computeIfAbsent(entry.getCommunityPlayer().getId(),
                        ignored -> new PlayerStats()).add(entry);
            }
            Profile profile = entry.getProfile() != null
                    ? entry.getProfile()
                    : entry.getCommunityPlayer() == null ? null : entry.getCommunityPlayer().getProfile();
            if (profile == null) {
                continue;
            }
            statsByProfile.computeIfAbsent(profile.getId(), ignored -> new PlayerStats()).add(entry);
        }

        List<PlayerSeed> seeds = new ArrayList<>();
        double knownScoreTotal = 0.0;
        int knownCount = 0;

        // A name from the table that the player linked to their account ("Ferreirinha" → @TMF14) is their form too.
        Map<Long, List<Long>> aliasPlayersByProfile = new HashMap<>();
        // The name the group knows the member by in this community ("Ferreirinha" for @TMF14).
        Map<Long, String> communityNameByProfile = new HashMap<>();
        if (historicalLinks != null) {
            for (var link : historicalLinks.findByCommunityIdAndStatus(communityId, "ACCEPTED")) {
                if (link.getProfile() == null || link.getPlayer() == null) continue;
                aliasPlayersByProfile.computeIfAbsent(link.getProfile().getId(), ignored -> new ArrayList<>())
                        .add(link.getPlayer().getId());
                String name = link.getPlayer().getDisplayName();
                if (name != null && !name.isBlank()) communityNameByProfile.putIfAbsent(link.getProfile().getId(), name.strip());
            }
        }
        for (SessionParticipant participant : participants) {
            PlayerStats stats = statsByProfile.get(participant.getProfile().getId());
            for (Long aliasId : aliasPlayersByProfile.getOrDefault(participant.getProfile().getId(), List.of())) {
                PlayerStats alias = statsByCommunityPlayer.get(aliasId);
                if (alias == null) continue;
                stats = stats == null ? alias : stats.merge(alias);
            }
            String handle = participant.getProfile().getUsername();
            String shown = communityNameByProfile.getOrDefault(participant.getProfile().getId(), handle);
            if (stats != null && stats.games > 0) {
                double score = stats.strength();
                knownScoreTotal += score;
                knownCount++;
                seeds.add(new PlayerSeed(handle, shown, false, stats, score, true));
            } else {
                seeds.add(new PlayerSeed(handle, shown, false, null, 0.0, false));
            }
        }
        for (SessionGuestRequest guest : guests) {
            CommunityPlayer player = guest.getCommunityPlayer();
            PlayerStats stats = player == null ? null
                    : player.getId() != null && statsByCommunityPlayer.containsKey(player.getId())
                    ? statsByCommunityPlayer.get(player.getId())
                    : player.getProfile() == null ? null : statsByProfile.get(player.getProfile().getId());
            String key = "guest:" + guest.getId();
            if (stats != null && stats.games > 0) {
                double score = stats.strength();
                knownScoreTotal += score;
                knownCount++;
                seeds.add(new PlayerSeed(key, guest.getDisplayName(), true, stats, score, true));
            } else {
                seeds.add(new PlayerSeed(key, guest.getDisplayName(), true, null, 0.0, false));
            }
        }

        double neutralScore = knownCount == 0 ? 0.0 : knownScoreTotal / knownCount;
        List<PlayerSeed> normalized = seeds.stream()
                .map(seed -> seed.statsAvailable
                        ? seed
                        : new PlayerSeed(seed.key, seed.displayName, seed.guest, null, neutralScore, false))
                .sorted(Comparator.comparingDouble(PlayerSeed::score).reversed())
                .toList();

        List<SessionTeamPlayerResponse> teamA = new ArrayList<>();
        List<SessionTeamPlayerResponse> teamB = new ArrayList<>();
        double scoreA = 0.0;
        double scoreB = 0.0;

        for (PlayerSeed seed : normalized) {
            boolean addToA;
            if (teamA.size() < teamB.size()) {
                addToA = true;
            } else if (teamB.size() < teamA.size()) {
                addToA = false;
            } else {
                addToA = scoreA <= scoreB;
            }

            SessionTeamPlayerResponse response = toResponse(seed);
            if (addToA) {
                teamA.add(response);
                scoreA += seed.score;
            } else {
                teamB.add(response);
                scoreB += seed.score;
            }
        }

        return new SessionTeamSuggestionResponse(
                List.copyOf(teamA),
                List.copyOf(teamB),
                round(scoreA),
                round(scoreB),
                knownCount,
                participants.size() + guests.size()
        );
    }

    private SessionTeamPlayerResponse toResponse(PlayerSeed seed) {
        PlayerStats stats = seed.stats;
        return new SessionTeamPlayerResponse(
                seed.key,
                round(seed.score),
                seed.statsAvailable,
                stats == null ? 0 : stats.games,
                stats == null ? 0 : stats.wins,
                stats == null ? 0 : stats.goals,
                stats == null ? 0 : stats.assists,
                seed.displayName,
                seed.guest
        );
    }

    private double round(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private record PlayerSeed(
            String key,
            String displayName,
            boolean guest,
            PlayerStats stats,
            double score,
            boolean statsAvailable
    ) {
    }

    private static final class PlayerStats {
        private int games;
        private int wins;
        private int draws;
        private int goals;
        private int assists;
        private int mvps;
        private int cleanSheets;

        private PlayerStats merge(PlayerStats other) {
            PlayerStats sum = new PlayerStats();
            sum.games = games + other.games; sum.wins = wins + other.wins; sum.draws = draws + other.draws;
            sum.goals = goals + other.goals; sum.assists = assists + other.assists;
            sum.mvps = mvps + other.mvps; sum.cleanSheets = cleanSheets + other.cleanSheets;
            return sum;
        }

        private void add(CommunityRoundEntry entry) {
            games++;
            if (entry.getResult() == CommunityMatchResult.WIN) {
                wins++;
            } else if (entry.getResult() == CommunityMatchResult.DRAW) {
                draws++;
            }
            goals += entry.getGoals();
            assists += entry.getAssists();
            if (entry.isMvp()) {
                mvps++;
            }
            if (entry.isCleanSheet()) {
                cleanSheets++;
            }
        }

        private double strength() {
            if (games == 0) {
                return 0.0;
            }
            double weighted = (wins * 3.0)
                    + draws
                    + (goals * 0.5)
                    + (assists * 0.35)
                    + mvps
                    + (cleanSheets * 0.25);
            return weighted / games;
        }
    }

    /** The name each member has in this community's ranking ("Ferreirinha" for @TMF14). */
    private Map<Long, String> communityNames(Session session) {
        Map<Long, String> names = new HashMap<>();
        if (historicalLinks == null) return names;
        Long communityId;
        try {
            var community = TeamBalancingSportPolicy.rankingCommunity(session);
            communityId = community == null ? null : community.getId();
        } catch (RuntimeException ignored) {
            return names;
        }
        if (communityId == null) return names;
        for (var link : historicalLinks.findByCommunityIdAndStatus(communityId, "ACCEPTED")) {
            if (link.getProfile() == null || link.getPlayer() == null) continue;
            String name = link.getPlayer().getDisplayName();
            if (name != null && !name.isBlank()) names.putIfAbsent(link.getProfile().getId(), name.strip());
        }
        return names;
    }
}
