package com.example.desporto24.service.impl;

import com.example.desporto24.constant.SportsCatalog;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import com.example.desporto24.enumeration.AttendanceStatus;
import com.example.desporto24.enumeration.ParticipantState;
import com.example.desporto24.enumeration.JoinState;
import com.example.desporto24.enumeration.SessionStatus;
import com.example.desporto24.enumeration.SessionAudience;
import com.example.desporto24.enumeration.SessionRecurrence;
import com.example.desporto24.enumeration.SessionOutcome;
import com.example.desporto24.enumeration.SessionProblemType;
import com.example.desporto24.exception.SessionNotFound;
import com.example.desporto24.exception.UserNotFoundException;
import com.example.desporto24.model.Profile;
import com.example.desporto24.model.community.Community;
import com.example.desporto24.model.venue.Venue;
import com.example.desporto24.model.Session;
import com.example.desporto24.model.session.SessionCommunityShare;
import com.example.desporto24.repository.session.SessionCommunityShareRepository;
import com.example.desporto24.model.dto.session.CreateSessionRequest;
import com.example.desporto24.model.dto.session.MySessionsResponse;
import com.example.desporto24.model.dto.session.JoinSessionRequest;
import com.example.desporto24.model.dto.session.JoinSessionResponse;
import com.example.desporto24.model.dto.session.SessionDetailResponse;
import com.example.desporto24.model.dto.session.SessionPublicPreviewResponse;
import com.example.desporto24.model.dto.session.SessionSearchCriteria;
import com.example.desporto24.model.dto.session.SessionSummaryResponse;
import com.example.desporto24.model.dto.session.SessionParticipantResponse;
import com.example.desporto24.model.session.SessionParticipant;
import com.example.desporto24.model.session.SessionWaitlist;
import com.example.desporto24.model.session.SessionInvite;
import com.example.desporto24.enumeration.SessionInviteStatus;
import com.example.desporto24.repository.session.SessionInviteRepository;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.SessionRepository;
import com.example.desporto24.repository.community.CommunityMemberRepository;
import com.example.desporto24.repository.community.CommunitySeasonRepository;
import com.example.desporto24.repository.community.CommunityRepository;
import com.example.desporto24.repository.venue.VenueRepository;
import com.example.desporto24.repository.session.SessionParticipantRepository;
import com.example.desporto24.repository.session.SessionOrganizerExclusionRepository;
import com.example.desporto24.repository.session.SessionWaitlistRepository;
import com.example.desporto24.security.PasswordHashService;
import com.example.desporto24.service.SessionDistanceCalculator;
import com.example.desporto24.service.SessionDiscoveryLocationGrid;
import com.example.desporto24.service.SessionViewMapper;
import com.example.desporto24.service.SessionCapacity;
import com.example.desporto24.service.SessionNotificationService;
import com.example.desporto24.service.PilotEventService;
import com.example.desporto24.service.ReliabilityService;
import com.example.desporto24.service.WaitlistPromotionService;
import com.example.desporto24.service.interfaces.SessionService;
import com.example.desporto24.storage.MediaStorage;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.UUID;

import static com.example.desporto24.constant.UserImplConstant.NO_USER_FOUND_BY_USERNAME;

@Service
@RequiredArgsConstructor
public class SessionServiceImpl implements SessionService {
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.repository.community.CommunityHistoricalPlayerLinkRepository participantHistoricalLinks;


    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(SessionServiceImpl.class);
    private final SessionRepository sessionRepository;
    /** In-app payments go back to the players when the game is cancelled. Lazy: payments depend on sessions. */
    @Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private com.example.desporto24.service.payment.OnlinePaymentService onlinePayments;
    private final ProfileRepository profileRepository;
    private final CommunityRepository communityRepository;
    private final CommunityMemberRepository communityMemberRepository;
    private final CommunitySeasonRepository communitySeasonRepository;
    private final SessionCommunityShareRepository sessionCommunityShareRepository;
    private final VenueRepository venueRepository;
    private final SessionParticipantRepository participantRepository;
    private final com.example.desporto24.repository.session.SessionGuestRequestRepository sessionGuestRequests;
    @Autowired(required = false)
    private JdbcTemplate sportSuggestionJdbc;
    private final SessionOrganizerExclusionRepository exclusionRepository;
    /** Optional so tests can build the service without it: "Alguém faltou?" community blocks. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.service.CommunityPlayerBlockService communityPlayerBlocks;
    private final SessionWaitlistRepository waitlistRepository;
    private final SessionViewMapper sessionViewMapper;
    private final SessionDistanceCalculator distanceCalculator;
    private final PasswordHashService passwordHashService;
    private final BCryptPasswordEncoder passwordEncoder;
    private final WaitlistPromotionService waitlistPromotionService;
    private final ReliabilityService reliabilityService;
    private final SessionNotificationService sessionNotificationService;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.service.spotfill.SpotFillService spotFill;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private org.springframework.context.ApplicationEventPublisher teamRebuildEvents;
    private final PilotEventService pilotEventService;

    @Autowired(required = false)
    private MediaStorage mediaStorage;

    @Autowired(required = false)
    private com.example.desporto24.service.CommunitySessionAnnouncementService communitySessionAnnouncements;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.service.CallUpOpeningAnnouncer callUpOpeningAnnouncer;

    @Autowired(required = false)
    private com.example.desporto24.service.VenueMapLinkService venueMapLinkService;

    /** Places public games that only have a city at that city's centre on the (approximate) map. */
    @Autowired(required = false)
    private com.example.desporto24.service.CityCentreService cityCentres;

    /** Invitation verification is deliberately scoped to its named recipient. */
    @Autowired(required = false)
    private SessionInviteRepository directInviteRepository;

    /**
     * Enforce the community owner's choice server-side on all creation paths:
     * direct, multi-community, multipart and recurring series.
     */
    private void requireCanCreateCommunitySession(Community community, Profile creator) {
        var member = communityMemberRepository
                .findByCommunityIdAndProfileId(community.getId(), creator.getId())
                .orElseThrow(() -> new AccessDeniedException(
                        "Só membros da comunidade podem criar sessões associadas"));
        if (!community.isMembersCanCreateSessions()
                && member.getRole() != com.example.desporto24.enumeration.CommunityRole.ADMIN
                && member.getRole() != com.example.desporto24.enumeration.CommunityRole.OWNER) {
            throw new AccessDeniedException(
                    "Apenas administradores podem criar sessões nesta comunidade");
        }
    }

    /** Exact sport token match, accepting both imported venue separators. */
    static boolean venueSupportsSport(String venueSports, String sport) {
        return venueSports == null || venueSports.isBlank()
                || java.util.Arrays.stream(venueSports.split("[;,]"))
                        .map(String::trim)
                        .anyMatch(sport::equalsIgnoreCase);
    }

    @Override
    @Transactional
    public SessionDetailResponse create(CreateSessionRequest request, String username) {
        return create(request, null, username);
    }

    @Override
    @Transactional
    public SessionDetailResponse create(CreateSessionRequest request, MultipartFile photo, String username) {
        Profile creator = profileRepository.findUserByUsername(username)
                .orElseThrow(() -> new UserNotFoundException(NO_USER_FOUND_BY_USERNAME));
        // Owing a game paid in the app holds back creating games until it is paid.
        if (unpaidGuard != null) unpaidGuard.ifAvailable(g -> g.requireNothingOwedToCreate(username));

        Community linkedCommunity = null;
        if (request.communityId() != null) {
            linkedCommunity = communityRepository.findById(request.communityId())
                    .orElseThrow(() -> new IllegalArgumentException("Comunidade não encontrada"));

            requireCanCreateCommunitySession(linkedCommunity, creator);
        }

        // Publish one shared, members-only session across selected communities.
        // Every game in a recurring series shares its own memberships and attendance.
        List<Long> shareIds = request.communityShareIds() == null
                ? List.of() : request.communityShareIds();
        if (shareIds.size() > 5 || shareIds.stream().anyMatch(id -> id == null || id <= 0)
                || new LinkedHashSet<>(shareIds).size() != shareIds.size()) {
            throw new IllegalArgumentException("Seleciona até 5 comunidades distintas");
        }
        if (!shareIds.isEmpty() && (request.communityId() != null || request.privateGame())) {
            throw new IllegalArgumentException(
                    "As sessões partilhadas entre comunidades não utilizam palavra-passe");
        }
        List<Community> sharedCommunities = shareIds.isEmpty() ? List.of()
                : communityRepository.findAllById(shareIds);
        if (sharedCommunities.size() != shareIds.size()) {
            throw new IllegalArgumentException("Uma das comunidades selecionadas não existe");
        }
        for (Community community : sharedCommunities) {
            requireCanCreateCommunitySession(community, creator);
        }

        // A game counts for a season ONLY when exactly one community is selected.
        // Never let a client choose one standings destination from multiple groups.
        Long soleCommunityId = linkedCommunity != null ? linkedCommunity.getId()
                : shareIds.size() == 1 ? shareIds.get(0) : null;
        Long standingsCommunityId = request.seasonCompetitionCommunityId();
        if (standingsCommunityId != null && !standingsCommunityId.equals(soleCommunityId)) {
            throw new IllegalArgumentException(
                    "Um jogo de época só pode pertencer a uma única comunidade");
        }
        if (standingsCommunityId == null && request.confirmActivateRankings()) {
            throw new IllegalArgumentException(
                    "A ativação das classificações exige a opção de jogo de época");
        }

        com.example.desporto24.model.community.CommunitySeason seasonCompetition = null;
        if (standingsCommunityId != null) {
            // Community membership was already verified for both direct and shared games.
            // Every member may enable rankings and start the default season, with consent.
            Community destination = linkedCommunity != null ? linkedCommunity
                    : sharedCommunities.get(0);
            if (!destination.isRankingsEnabled()) {
                if (!request.confirmActivateRankings()) {
                    throw new IllegalArgumentException(
                            "Confirma a ativação das classificações e estatísticas");
                }
                destination.setRankingsEnabled(true);
                communityRepository.save(destination);
            }
            // Communities can run one season per sport: count the game in the
            // season for its sport, or in the shared season, never fail on several.
            String seasonSport = request.sport() == null ? null : request.sport().trim();
            var activeSeasons = communitySeasonRepository
                    .findByCommunityIdAndActiveTrueOrderByCreatedAtDesc(standingsCommunityId);
            var existingSeason = com.example.desporto24.service.CommunitySessionSeasonSelector
                    .pick(activeSeasons, seasonSport);
            if (existingSeason.isPresent()) {
                seasonCompetition = existingSeason.get();
            } else {
                java.time.ZonedDateTime localDate = request.gameDate()
                        .atZone(java.time.ZoneId.of("Europe/Lisbon"));
                boolean tagged = com.example.desporto24.service.CommunitySessionSeasonSelector
                        .needsSportSeason(activeSeasons) && seasonSport != null && !seasonSport.isBlank();
                seasonCompetition = communitySeasonRepository.save(
                        com.example.desporto24.model.community.CommunitySeason.builder()
                                .community(destination)
                                .name("Época " + localDate.getYear() + (tagged ? " · " + seasonSport : ""))
                                .sport(tagged ? seasonSport : null)
                                .startsAt(Instant.now())
                                .createdAt(Instant.now())
                                .active(true)
                                .build());
            }
        }

        String sport = request.sport() == null ? "" : request.sport().trim();
        if (!SportsCatalog.isAllowedSessionSport(sport)) {
            throw new IllegalArgumentException("Desporto inválido");
        }
        boolean customSport = !SportsCatalog.ALLOWED.contains(sport);
        if (customSport && (request.communityId() != null || !shareIds.isEmpty()
                || request.seasonCompetitionCommunityId() != null || request.venueId() != null
                || request.confirmActivateRankings() || request.playFormat() != null
                    && request.playFormat() != com.example.desporto24.enumeration.SessionPlayFormat.INDIVIDUAL)) {
            throw new IllegalArgumentException(
                    "As modalidades sugeridas só podem ser usadas em sessões independentes, sem recinto oficial ou classificação");
        }
        // Reject incompatible formats before recurring sessions are persisted.
        com.example.desporto24.service.SessionPlayFormatPolicy.resolve(sport, request.playFormat());

        Venue linkedVenue = null;
        if (request.venueId() != null) {
            linkedVenue = venueRepository.findById(request.venueId())
                    .orElseThrow(() -> new IllegalArgumentException("Recinto não encontrado"));
            String venueSports = linkedVenue.getSports();
            if (!venueSupportsSport(venueSports, sport)) {
                throw new IllegalArgumentException("Modalidade não disponível neste recinto");
            }
        }

        if (!request.gameDate().isAfter(Instant.now())) {
            throw new IllegalArgumentException("Session date must be in the future");
        }
        // Private games are invite-only: the organizer shares the invitation link or
        // invites people directly. A password is only kept for older clients.
        if (request.privateGame() && request.password() != null && !request.password().isBlank()
                && request.password().strip().length() < 4) {
            throw new IllegalArgumentException("Private sessions require a password");
        }

        // The organiser already occupies an active place and must not be counted again.
        int externalConfirmed = request.externalConfirmedParticipants() == null
                ? 0 : request.externalConfirmedParticipants();
        if (externalConfirmed < 0 || externalConfirmed > 99
                || request.maxParticipants() == null
                || externalConfirmed >= request.maxParticipants()) {
            throw new IllegalArgumentException(
                    "External confirmed participants must leave a place for the organiser");
        }

        SessionRecurrence recurrence = request.recurrence() == null
                ? SessionRecurrence.NONE
                : request.recurrence();
        // Preflight every weekly slot and call-up time *before* saving anything.
        // The planner also rejects oversized batches, collisions and past slots.
        var planned = com.example.desporto24.service.CommunitySessionSchedule
                .expand(request, Instant.now());
        // Independent organisers can repeat a game too ("futsal every Tuesday"),
        // with a shorter horizon than communities: about three months of games.
        if (recurrence != SessionRecurrence.NONE && linkedCommunity == null && sharedCommunities.isEmpty()
                && planned.size() > MAX_INDEPENDENT_RECURRING_SESSIONS) {
            throw new IllegalArgumentException(
                    "Sessões independentes podem repetir-se até " + MAX_INDEPENDENT_RECURRING_SESSIONS
                            + " vezes. Para mais, cria uma comunidade.");
        }

        var openingMode = request.registrationOpeningMode() == null
                ? com.example.desporto24.enumeration.RegistrationOpeningMode.IMMEDIATE
                : request.registrationOpeningMode();
        if (openingMode != com.example.desporto24.enumeration.RegistrationOpeningMode.IMMEDIATE
                && linkedCommunity == null && sharedCommunities.isEmpty()) {
            throw new IllegalArgumentException("Só sessões de comunidades podem ter convocatórias");
        }
        if (openingMode == com.example.desporto24.enumeration.RegistrationOpeningMode.SCHEDULED
                && (request.registrationOpensAt() == null
                    || !request.registrationOpensAt().isAfter(Instant.now())
                    || !request.registrationOpensAt().isBefore(request.gameDate()))) {
            throw new IllegalArgumentException("A abertura tem de ser futura e anterior ao jogo");
        }

        // Community call-ups may be launched by an organiser who isn't playing.
        boolean organiserPlays = !Boolean.FALSE.equals(request.organiserPlays())
                || (linkedCommunity == null && sharedCommunities.isEmpty());

        String recurrenceSeriesId = recurrence == SessionRecurrence.NONE
                ? null
                : UUID.randomUUID().toString();

        Session firstSaved = null;
        for (var occurrence : planned) {
            Session saved = saveCreatedSession(
                    request,
                    photo,
                    creator,
                    linkedCommunity,
                    // A season game "aberto a outros jogadores" still counts for the season but anyone can join.
                    !sharedCommunities.isEmpty()
                            && !(Boolean.TRUE.equals(request.openToEveryone()) && seasonCompetition != null),
                    linkedVenue,
                    seasonCompetition,
                    sport,
                    occurrence.kickoff(),
                    recurrenceSeriesId,
                    openingMode,
                    occurrence.registrationOpensAt(),
                    organiserPlays
            );
            if (firstSaved == null) firstSaved = saved;
            // Every occurrence is visible in each selected community, not just
            // the first game of a recurring series.
            for (Community community : sharedCommunities) {
                sessionCommunityShareRepository.save(new SessionCommunityShare(saved, community));
            }
        }

        // Tell the members once per creation, even for a recurring series.
        // Invite-only games are never announced: only people with the link or a direct invite see them.
        if (communitySessionAnnouncements != null && firstSaved != null
                && !Boolean.TRUE.equals(firstSaved.getPrivateGame())) {
            List<Community> audience = new java.util.ArrayList<>(sharedCommunities);
            if (linkedCommunity != null) audience.add(0, linkedCommunity);
            if (!audience.isEmpty()) {
                communitySessionAnnouncements.announce(firstSaved, creator, audience,
                        recurrence != SessionRecurrence.NONE, Instant.now());
            }
        }

        if (customSport && sportSuggestionJdbc != null) {
            String normalized = java.text.Normalizer.normalize(sport, java.text.Normalizer.Form.NFD)
                    .replaceAll("\\p{M}", "").toLowerCase(java.util.Locale.ROOT);
            sportSuggestionJdbc.update("""
                    INSERT INTO custom_sport_suggestion
                      (name, normalized_name, usage_count, status, first_requested_at, last_requested_at)
                    VALUES (?, ?, 1, 'PENDING', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                    ON CONFLICT (normalized_name) DO UPDATE SET
                      usage_count = custom_sport_suggestion.usage_count + 1,
                      last_requested_at = CURRENT_TIMESTAMP
                    """, sport, normalized);
        }
        return sessionViewMapper.toDetail(firstSaved, creator);
    }

    private Session saveCreatedSession(
            CreateSessionRequest request,
            MultipartFile photo,
            Profile creator,
            Community linkedCommunity,
            boolean memberOnlyCrosspost,
            Venue linkedVenue,
            com.example.desporto24.model.community.CommunitySeason seasonCompetition,
            String sport,
            Instant gameDate,
            String recurrenceSeriesId,
            com.example.desporto24.enumeration.RegistrationOpeningMode openingMode,
            Instant registrationOpensAt,
            boolean organiserPlays) {
        Instant now = Instant.now();
        Session session = new Session();
        session.setProfile(creator);
        session.setUserId(creator.getUserId());
        session.setSport(sport);
        if (request.airsoftGameType() != null && !"Airsoft".equals(sport)) {
            throw new IllegalArgumentException("O tipo de jogo Airsoft só é permitido em sessões de Airsoft");
        }
        session.setAirsoftGameType(request.airsoftGameType());
        session.setPlayFormat(com.example.desporto24.service.SessionPlayFormatPolicy
                .resolve(sport, request.playFormat()));
        session.setSkillLevel(request.skillLevel());
        session.setGameDate(Date.from(gameDate));
        session.setCity(linkedVenue == null
                ? com.example.desporto24.service.CityCentreService.portugueseName(request.city())
                : linkedVenue.getCity());
        session.setAddress(linkedVenue == null ? request.address() : linkedVenue.getAddress());
        session.setGoogleMapsUrl(com.example.desporto24.service.SessionGoogleMapsLink.normalize(request.googleMapsUrl()));
        session.setGoogleMapsPinVerified(session.getGoogleMapsUrl() != null
                && request.latitude() != null && request.longitude() != null);
        String overview = request.description();
        if (overview != null && (overview.length() > 1000
                || overview.codePoints().anyMatch(cp -> Character.isISOControl(cp)
                        && cp != '\n' && cp != '\r' && cp != '\t'))) {
            throw new IllegalArgumentException("Descrição da sessão inválida");
        }
        session.setDescription(overview == null || overview.isBlank() ? null : overview.trim());
        String arrivalNote = request.meetingPointInstructions();
        session.setMeetingPointInstructions(arrivalNote == null || arrivalNote.isBlank()
                ? null : arrivalNote.trim());
        session.setMaxParticipants(request.maxParticipants());
        session.setMinParticipants(com.example.desporto24.service.SessionMinimumPlayers.validate(
                request.minParticipants(), request.sport(), request.maxParticipants()));
        session.setExternalConfirmedParticipants(
                request.externalConfirmedParticipants() == null ? 0 : request.externalConfirmedParticipants());
        session.setPriceAmount(request.priceAmount() == null ? BigDecimal.ZERO : request.priceAmount());
        // Store test robots (Google Play pre-launch) may create games: they stay private, so they never
        // show up in «Jogar», suggestions or nearby alerts for real people. The robot can still open its own game.
        session.setPrivateGame(creator.isReviewAccount() ? Boolean.TRUE : request.privateGame());
        session.setPasswordHash(request.privateGame() && request.password() != null && !request.password().isBlank()
                ? passwordHashService.encode(request.password()) : null);
        session.setLatitude(
                linkedVenue != null && linkedVenue.getLatitude() != null
                        ? linkedVenue.getLatitude()
                        : request.latitude()
        );
        session.setLongitude(
                linkedVenue != null && linkedVenue.getLongitude() != null
                        ? linkedVenue.getLongitude()
                        : request.longitude()
        );
        session.setStatus(SessionCapacity.remainingPlaces(session, organiserPlays ? 1 : 0) == 0
                ? SessionStatus.FULL : SessionStatus.OPEN);
        session.setEnabled(true);
        session.setCreated_at(Date.from(now));
        session.setUpdatedAt(now);
        session.setCommunity(linkedCommunity);
        session.setAudience(Boolean.TRUE.equals(request.openToEveryone()) && seasonCompetition != null
                ? SessionAudience.PUBLIC
                : linkedCommunity == null && !memberOnlyCrosspost
                ? SessionAudience.PUBLIC : SessionAudience.COMMUNITY_ONLY);
        session.setVenue(linkedVenue);
        session.setSeasonCompetition(seasonCompetition);
        session.setRecurrenceSeriesId(recurrenceSeriesId);
        session.setRegistrationOpeningMode(openingMode);
        session.setRegistrationOpensAt(registrationOpensAt);

        Session saved = sessionRepository.save(session);

        if (organiserPlays) participantRepository.save(SessionParticipant.builder()
                .session(saved)
                .profile(creator)
                .state(ParticipantState.ACTIVE)
                .attendanceStatus(AttendanceStatus.PENDING)
                .joinedAt(now)
                .build());

        if (photo != null && !photo.isEmpty()) {
            if (mediaStorage == null) {
                throw new IllegalStateException("Media storage is not configured");
            }
            var uri = mediaStorage.store(
                    "sessions/" + saved.getId() + "/" + UUID.randomUUID(),
                    photo
            );
            saved.setGamePhoto(uri.toString());
            saved = sessionRepository.save(saved);
        }

        pilotEventService.recordSessionCreated(creator, saved.getId());
        return saved;
    }

    @Override
    @Transactional(readOnly = true)
    public SessionPublicPreviewResponse publicPreview(Long sessionId) {
        Session session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new SessionNotFound("Session not found"));

        // Never expose private sessions or sessions restricted to a community.
        boolean publicAudience = session.getAudience() == SessionAudience.PUBLIC
                || (session.getAudience() == null && session.getCommunity() == null);
        if (!publicAudience
                || Boolean.TRUE.equals(session.getPrivateGame())
                || Boolean.FALSE.equals(session.getEnabled())
                // Visitors without an account never see games at adults-only venues.
                || (session.getVenue() != null && session.getVenue().isAdultsOnly())) {
            throw new SessionNotFound("Session not found");
        }

        return new SessionPublicPreviewResponse(
                session.getId(),
                session.getSport(),
                session.getCity(),
                session.getGameDate() == null ? null : session.getGameDate().toInstant(),
                session.getMaxParticipants(),
                SessionCapacity.totalConfirmed(session,
                        participantRepository.countBySessionIdAndState(
                                session.getId(), ParticipantState.ACTIVE)),
                session.getPriceAmount(),
                session.getStatus(),
                session.getGamePhoto(),
                null, null, null, null, null, null, null,
                approxZone(session) == null ? null : approxZone(session).latitude(),
                approxZone(session) == null ? null : approxZone(session).longitude());
    }

    /** The coarse zone of a game (same grid as the «Jogar» map), never its exact place. */
    private com.example.desporto24.service.SessionDiscoveryLocationGrid.ApproximatePoint approxZone(Session session) {
        Double lat = session.getLatitude(), lon = session.getLongitude();
        if ((lat == null || lon == null) && session.getVenue() != null) {
            lat = session.getVenue().getLatitude(); lon = session.getVenue().getLongitude();
        }
        if ((lat == null || lon == null) && cityCentres != null && session.getCity() != null) {
            var centre = cityCentres.centreOf(session.getCity()).orElse(null);
            if (centre != null) { lat = centre.latitude(); lon = centre.longitude(); }
        }
        if (lat == null || lon == null || !Double.isFinite(lat) || !Double.isFinite(lon)) return null;
        return com.example.desporto24.service.SessionDiscoveryLocationGrid.approximate(lat, lon);
    }

    private boolean canAccessCommunitySession(Session session, Profile viewer) {
        // Old sessions may predate SessionAudience. A linked community
        // without an explicit PUBLIC audience is still members-only.
        if (session.getAudience() == SessionAudience.COMMUNITY_ONLY
                && session.getCommunity() == null) {
            // Membership of ANY selected community grants access, not a public link.
            if (sessionCommunityShareRepository.isMemberOfSharedCommunity(
                    session.getId(), viewer.getId())) return true;
            // Keep an existing participant's details accessible if the user
            // has since left the community; do not grant a new registration.
            return participantRepository.existsBySessionIdAndProfileIdAndState(
                    session.getId(), viewer.getId(), ParticipantState.ACTIVE)
                    || waitlistRepository.findBySessionIdAndProfileId(
                            session.getId(), viewer.getId()).isPresent();
        }
        if (session.getCommunity() == null
                || session.getAudience() == SessionAudience.PUBLIC) {
            return true;
        }
        if (communityMemberRepository.existsByCommunityIdAndProfileId(
                session.getCommunity().getId(), viewer.getId())) return true;
        // Changing a public session back to community-only cannot strand people
        // who already joined or were waitlisted while it was publicly open.
        // This does not grant new outside users the ability to enroll.
        return participantRepository.existsBySessionIdAndProfileIdAndState(
                    session.getId(), viewer.getId(), ParticipantState.ACTIVE)
                || waitlistRepository.findBySessionIdAndProfileId(session.getId(), viewer.getId())
                    .isPresent();
    }

    private boolean hasPendingDirectInvitation(Session session, Profile viewer) {
        return directInviteRepository != null
                && directInviteRepository.findBySessionIdAndInviteeIdAndStatus(
                        session.getId(), viewer.getId(), SessionInviteStatus.PENDING).isPresent();
    }

    private void requireCommunitySessionAccess(Session session, Profile viewer) {
        if (!canAccessCommunitySession(session, viewer)
                && !hasPendingDirectInvitation(session, viewer)) {
            throw new AccessDeniedException("Esta sessão está reservada à comunidade");
        }
    }

    @Override
    @Transactional(readOnly = true)
    public SessionDetailResponse getById(Long sessionId, String username) {
        Session session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new SessionNotFound("Session not found"));
        Profile viewer = profileRepository.findUserByUsername(username)
                .orElseThrow(() -> new UserNotFoundException(NO_USER_FOUND_BY_USERNAME));
        requireCommunitySessionAccess(session, viewer);
        return sessionViewMapper.toDetail(session, viewer);
    }

    @Override
    @Transactional(readOnly = true)
    public List<SessionSummaryResponse> series(Long sessionId, String username) {
        Session session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new SessionNotFound("Session not found"));
        Profile viewer = profileRepository.findUserByUsername(username)
                .orElseThrow(() -> new UserNotFoundException(NO_USER_FOUND_BY_USERNAME));

        requireCommunitySessionAccess(session, viewer);

        if (session.getRecurrenceSeriesId() == null || session.getRecurrenceSeriesId().isBlank()) {
            return List.of(sessionViewMapper.toSummary(session, null, viewer));
        }

        List<Session> seriesSessions = sessionRepository
                .findByRecurrenceSeriesIdOrderByGameDateAsc(session.getRecurrenceSeriesId());
        Set<Long> sessionIds = seriesSessions.stream()
                .map(Session::getId)
                .collect(Collectors.toSet());

        Map<Long, Long> participantCounts = participantRepository
                .countBySessionIdsAndState(sessionIds, ParticipantState.ACTIVE)
                .stream()
                .collect(Collectors.toMap(row -> (Long) row[0], row -> (Long) row[1]));
        Set<Long> joinedSessionIds = participantRepository
                .findSessionIdsByProfileAndState(sessionIds, viewer.getId(), ParticipantState.ACTIVE);
        Set<Long> waitlistedSessionIds = waitlistRepository
                .findSessionIdsByProfile(sessionIds, viewer.getId());

        return seriesSessions.stream()
                .filter(item -> canAccessCommunitySession(item, viewer))
                .map(item -> sessionViewMapper.toSummary(
                        item, null, participantCounts, joinedSessionIds, waitlistedSessionIds))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<SessionSummaryResponse> discover(SessionSearchCriteria criteria) {
        return discoverSessions(criteria, null);
    }

    @Override
    @Transactional
    public List<SessionSummaryResponse> discover(SessionSearchCriteria criteria, String username) {
        Profile viewer = username == null || username.isBlank()
                ? null : profileRepository.findUserByUsername(username).orElse(null);
        List<SessionSummaryResponse> result = discoverSessions(criteria, viewer);

        if (viewer != null) {
            pilotEventService.recordSessionSearched(viewer);
        }

        return result;
    }

    static final int MAX_INDEPENDENT_RECURRING_SESSIONS = 12;

    /**
     * An independent weekly game shows once in Explore: its next occurrence that
     * still matches the filters. The rest of the series is one tap away.
     */
    public static List<SessionSummaryResponse> nextOfEachIndependentSeries(List<SessionSummaryResponse> views) {
        Map<String, SessionSummaryResponse> earliest = new java.util.HashMap<>();
        for (SessionSummaryResponse view : views) {
            String series = view.recurrenceSeriesId();
            if (series == null || series.isBlank() || view.communityId() != null) continue;
            earliest.merge(series, view, (a, b) -> b.gameDate() != null && a.gameDate() != null
                    && b.gameDate().isBefore(a.gameDate()) ? b : a);
        }
        return views.stream()
                .filter(view -> view.recurrenceSeriesId() == null || view.recurrenceSeriesId().isBlank()
                        || view.communityId() != null || earliest.get(view.recurrenceSeriesId()) == view)
                .toList();
    }

    private List<SessionSummaryResponse> discoverSessions(SessionSearchCriteria criteria, Profile viewer) {
        String sport = criteria.sport() == null ? "" : criteria.sport().trim().toLowerCase(Locale.ROOT);
        String city = criteria.city() == null ? "" : criteria.city().trim().toLowerCase(Locale.ROOT);
        String query = criteria.query() == null ? "" : criteria.query().trim().toLowerCase(Locale.ROOT);
        List<Session> filteredCandidates = sessionRepository.discoverCandidates(
                List.of(SessionStatus.OPEN, SessionStatus.FULL),
                new Date(),
                sport,
                city,
                query,
                criteria.from() == null ? null : Date.from(criteria.from()),
                criteria.to() == null ? null : Date.from(criteria.to()),
                criteria.privateGame(),
                Boolean.TRUE.equals(criteria.freeOnly()),
                criteria.minPrice(),
                criteria.maxPrice());

        double effectiveRadius = criteria.radiusKm() == null ? 25.0 : criteria.radiusKm();
        boolean hasCoordinates = criteria.latitude() != null && criteria.longitude() != null;

        Set<Long> sessionIds = filteredCandidates.stream()
                .map(Session::getId)
                .collect(Collectors.toSet());
        Map<Long, Long> participantCounts = sessionIds.isEmpty()
                ? Map.of()
                : participantRepository.countBySessionIdsAndState(sessionIds, ParticipantState.ACTIVE)
                        .stream()
                        .collect(Collectors.toMap(row -> (Long) row[0], row -> (Long) row[1]));
        Set<Long> joinedSessionIds = viewer == null || sessionIds.isEmpty()
                ? Set.of()
                : participantRepository.findSessionIdsByProfileAndState(
                        sessionIds, viewer.getId(), ParticipantState.ACTIVE);
        Set<Long> waitlistedSessionIds = viewer == null || sessionIds.isEmpty()
                ? Set.of()
                : waitlistRepository.findSessionIdsByProfile(sessionIds, viewer.getId());

        boolean viewerIsAdult = viewer != null && com.example.desporto24.service.AdultVenueAccess
                .isAdult(viewer.getDateOfBirth(), java.time.LocalDate.now());
        List<SessionSummaryResponse> matching = filteredCandidates.stream()
                // Games at adults-only venues (snooker, darts, bars…) are hidden from visitors.
                .filter(s -> viewerIsAdult || s.getVenue() == null || !s.getVenue().isAdultsOnly())
                // Private games never appear in Explorar except to their organizer and players.
                .filter(s -> !Boolean.TRUE.equals(s.getPrivateGame())
                        || (viewer != null && ((s.getProfile() != null && viewer.getId().equals(s.getProfile().getId()))
                            || joinedSessionIds.contains(s.getId()))))
                .map(s -> toDiscoveryView(
                        s, criteria, hasCoordinates, participantCounts, joinedSessionIds, waitlistedSessionIds))
                .filter(v -> !hasCoordinates
                        || (v.distanceKm() != null && v.distanceKm() <= effectiveRadius))
                .filter(v -> !"available".equalsIgnoreCase(criteria.availability())
                        || v.participantCount() < v.maxParticipants())
                // A level filter also shows sessions open to all levels (no level set).
                .filter(v -> criteria.skillLevel() == null || v.skillLevel() == null
                        || v.skillLevel() == criteria.skillLevel())
                .toList();
        return nextOfEachIndependentSeries(matching).stream()
                .sorted(discoveryComparator(criteria.sort()))
                .toList();
    }

    private BigDecimal effectivePrice(Session session) {
        return session.getPriceAmount() == null ? BigDecimal.ZERO : session.getPriceAmount();
    }

    private SessionSummaryResponse toDiscoveryView(
            Session session,
            SessionSearchCriteria criteria,
            boolean hasCoordinates,
            Map<Long, Long> participantCounts,
            Set<Long> joinedSessionIds,
            Set<Long> waitlistedSessionIds) {
        // Radius and distance use the existing stable coarse grid for ALL
        // sessions, including private ones, so repeated probes cannot locate
        // their exact position. Map pins remain PUBLIC-only.
        boolean publicSession = !Boolean.TRUE.equals(session.getPrivateGame())
                && (session.getAudience() == SessionAudience.PUBLIC
                    || (session.getAudience() == null && session.getCommunity() == null));
        Double latitude = session.getLatitude();
        Double longitude = session.getLongitude();
        if ((latitude == null || longitude == null)
                && session.getVenue() != null) {
            latitude = session.getVenue().getLatitude();
            longitude = session.getVenue().getLongitude();
        }
        if ((latitude == null || longitude == null) && cityCentres != null
                && session.getCity() != null && !session.getCity().isBlank()) {
            var centre = cityCentres.centreOf(session.getCity());
            if (centre.isPresent()) {
                latitude = centre.get().latitude();
                longitude = centre.get().longitude();
            }
        }
        SessionDiscoveryLocationGrid.ApproximatePoint coarsePoint = null;
        if (latitude != null && longitude != null
                && Double.isFinite(latitude) && Double.isFinite(longitude)
                && Math.abs(latitude) <= 90 && Math.abs(longitude) <= 180) {
            coarsePoint = SessionDiscoveryLocationGrid.approximate(latitude, longitude);
        }
        Double distanceKm = null;
        if (hasCoordinates && coarsePoint != null) {
            distanceKm = distanceCalculator.kilometres(
                    criteria.latitude(), criteria.longitude(),
                    coarsePoint.latitude(), coarsePoint.longitude());
        }
        SessionSummaryResponse summary = sessionViewMapper.toSummary(
                session, distanceKm, participantCounts, joinedSessionIds, waitlistedSessionIds);
        return !publicSession || coarsePoint == null ? summary
                : summary.withPublicMapPosition(coarsePoint.latitude(), coarsePoint.longitude());
    }

    private Comparator<SessionSummaryResponse> discoveryComparator(String sort) {
        if (sort == null || sort.isBlank() || "distance".equalsIgnoreCase(sort)) {
            return Comparator.comparing(
                    SessionSummaryResponse::distanceKm,
                    Comparator.nullsLast(Double::compareTo)
            ).thenComparing(SessionSummaryResponse::gameDate);
        }
        if ("vacancies".equalsIgnoreCase(sort)) {
            return Comparator.comparingInt(
                    (SessionSummaryResponse s) -> s.maxParticipants() - s.participantCount()
            ).reversed().thenComparing(SessionSummaryResponse::gameDate);
        }
        if ("price".equalsIgnoreCase(sort)) {
            return Comparator.comparing(SessionSummaryResponse::priceAmount)
                    .thenComparing(SessionSummaryResponse::gameDate);
        }
        return Comparator.comparing(SessionSummaryResponse::gameDate);
    }


    @Override
    @Transactional(readOnly = true)
    public List<SessionParticipantResponse> participants(Long sessionId, String username) {
        Session session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new SessionNotFound("Session not found"));
        Profile actor = profileRepository.findUserByUsername(username)
                .orElseThrow(() -> new UserNotFoundException(NO_USER_FOUND_BY_USERNAME));

        boolean isCreator = session.getProfile() != null
                && session.getProfile().getId().equals(actor.getId());
        boolean isActiveParticipant = participantRepository
                .existsBySessionIdAndProfileIdAndState(
                        sessionId,
                        actor.getId(),
                        ParticipantState.ACTIVE
                );

        if (!isCreator && !isActiveParticipant) {
            throw new AccessDeniedException(
                    "Só participantes da sessão podem ver quem vai participar"
            );
        }

        // The name each member has in the community ranking ("Ferreirinha" for @TMF14).
        java.util.Map<Long, String> communityNames = new java.util.HashMap<>();
        var rankingCommunity = com.example.desporto24.service.TeamBalancingSportPolicy.rankingCommunity(session);
        if (participantHistoricalLinks != null && rankingCommunity != null) {
            for (var link : participantHistoricalLinks.findByCommunityIdAndStatus(rankingCommunity.getId(), "ACCEPTED")) {
                if (link.getProfile() == null || link.getPlayer() == null) continue;
                String name = link.getPlayer().getDisplayName();
                if (name != null && !name.isBlank()) communityNames.putIfAbsent(link.getProfile().getId(), name.strip());
            }
        }
        return participantRepository
                .findBySessionIdAndStateOrderByJoinedAtAsc(sessionId, ParticipantState.ACTIVE)
                .stream()
                .map(participant -> new SessionParticipantResponse(
                        participant.getId(),
                        participant.getProfile().getUsername(),
                        participant.getAttendanceStatus(),
                        participant.getJoinedAt(),
                        participant.getTeamCode(),
                        participant.getProfile().getProfilePicUrl(),
                        communityNames.getOrDefault(participant.getProfile().getId(),
                                participant.getProfile().getUsername()),
                        false
                ))
                .toList();
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private org.springframework.beans.factory.ObjectProvider<com.example.desporto24.service.SessionPaymentService> unpaidGuard;

    @Override
    @Transactional
    public JoinSessionResponse join(Long sessionId, JoinSessionRequest request, String username) {
        return joinInternal(sessionId, request, username, null, null);
    }

    @Override
    @Transactional
    public JoinSessionResponse joinWithGuestToken(Long sessionId, String token, String username) {
        return joinInternal(sessionId, new JoinSessionRequest(null), username, token, null);
    }

    @Override
    @Transactional
    public JoinSessionResponse joinWithInvitation(Long sessionId, Long inviteId, String username) {
        return joinInternal(sessionId, new JoinSessionRequest(null), username, null, inviteId);
    }

    private JoinSessionResponse joinInternal(
            Long sessionId, JoinSessionRequest request, String username, String guestToken, Long inviteId) {
        Session session = sessionRepository.findByIdForUpdate(sessionId)
                .orElseThrow(() -> new SessionNotFound("Session not found"));
        Profile profile = profileRepository.findUserByUsername(username)
                .orElseThrow(() -> new UserNotFoundException(NO_USER_FOUND_BY_USERNAME));

        assertJoinable(session);
        // Owing a game paid in the app to this organiser or community holds back the sign-up.
        if (unpaidGuard != null) unpaidGuard.ifAvailable(g -> g.requireNothingOwed(sessionId, username));
        // Only a recipient-bound, still-pending invite can waive session-only
        // access restrictions. Regular joins and guest-link joins are unchanged.
        boolean directInvitation = inviteId != null;
        if (directInvitation) {
            if (directInviteRepository == null) throw new AccessDeniedException("Convite indisponível");
            SessionInvite invite = directInviteRepository.findById(inviteId)
                    .orElseThrow(() -> new AccessDeniedException("Convite indisponível"));
            if (!invite.getSession().getId().equals(sessionId)
                    || !invite.getInvitee().getId().equals(profile.getId())
                    || invite.getStatus() != SessionInviteStatus.PENDING) {
                throw new AccessDeniedException("Este convite não te pertence ou já foi respondido");
            }
        }
        if (!directInvitation && guestToken == null && session.getAudience() == SessionAudience.COMMUNITY_ONLY
                && session.getCommunity() == null
                && !sessionCommunityShareRepository.isMemberOfSharedCommunity(
                        sessionId, profile.getId())) {
            throw new AccessDeniedException("Esta sessão está reservada aos membros das comunidades");
        }
        if (!directInvitation) {
            if (guestToken == null) requireCommunitySessionAccess(session, profile);
            else requireValidGuestToken(session, guestToken);
        }
        if (!com.example.desporto24.service.SessionRegistrationOpening.isOpen(session, Instant.now())) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.CONFLICT,
                    "A convocatória ainda não abriu");
        }
        Instant joinAt = Instant.now();
        reliabilityService.requireJoinAllowed(profile, joinAt);

        if (participantRepository.existsBySessionIdAndProfileIdAndState(
                sessionId, profile.getId(), ParticipantState.ACTIVE)) {
            return new JoinSessionResponse(JoinState.PARTICIPANT, null);
        }
        if (exclusionRepository.existsByOrganizerIdAndExcludedId(
                session.getProfile().getId(), profile.getId())) {
            throw new AccessDeniedException("O organizador não aceita novas inscrições deste jogador");
        }
        if (communityPlayerBlocks != null) {
            var blockCommunity = com.example.desporto24.service.TeamBalancingSportPolicy.rankingCommunity(session);
            communityPlayerBlocks.requireAccountAllowed(blockCommunity == null ? null : blockCommunity.getId(), profile.getId());
        }

        var existingWaitlist = waitlistRepository.findBySessionIdAndProfileId(sessionId, profile.getId());
        if (existingWaitlist.isPresent()) {
            return new JoinSessionResponse(
                    JoinState.WAITLISTED,
                    waitlistPosition(sessionId, existingWaitlist.get().getId())
            );
        }

        if (Boolean.TRUE.equals(session.getPrivateGame()) && !directInvitation && guestToken == null) {
            // Invite-only: a direct invitation or the organizer's link (checked above).
            // Older password games still accept their password.
            String supplied = request == null ? null : request.password();
            if (session.getPasswordHash() == null)
                throw new AccessDeniedException("Este jogo é só por convite. Pede o link ao organizador.");
            if (supplied == null || !passwordEncoder.matches(supplied, session.getPasswordHash())) {
                throw new BadCredentialsException("Invalid session password");
            }
        }

        // A newly opened seat cannot be claimed ahead of an existing waitlist.
        // This happens under the same session row lock as joins and capacity edits.
        // Ineligible waiting players are skipped by promoteNext without losing their place.
        boolean promotedFromWaitlist = false;
        while (SessionCapacity.remainingPlaces(session,
                participantRepository.countBySessionIdAndState(
                        sessionId, ParticipantState.ACTIVE)) > 0
                && !waitlistRepository.findBySessionIdOrderByPriorityTierAscCreatedAtAsc(
                        sessionId).isEmpty()) {
            if (waitlistPromotionService.promoteNext(session, joinAt).isEmpty()) {
                break;
            }
            promotedFromWaitlist = true;
        }
        if (promotedFromWaitlist) {
            invalidateConfirmedTeams(sessionId);
        }

        long activeParticipants = participantRepository.countBySessionIdAndState(
                sessionId, ParticipantState.ACTIVE);

        if (SessionCapacity.remainingPlaces(session, activeParticipants) > 0) {
            SessionParticipant participant = participantRepository
                    .findBySessionIdAndProfileId(sessionId, profile.getId())
                    .orElseGet(SessionParticipant::new);
            participant.setSession(session);
            participant.setProfile(profile);
            participant.setState(ParticipantState.ACTIVE);
            participant.setAttendanceStatus(AttendanceStatus.PENDING);
            participant.setJoinedAt(Instant.now());
            participant.setExitedAt(null);
            participant.setAttendanceReportedBy(null);
            participant.setAttendanceRecordedAt(null);
            participantRepository.save(participant);
            invalidateConfirmedTeams(sessionId);
            pilotEventService.recordSessionJoined(profile, sessionId);

            long newCount = activeParticipants + 1;
            session.setStatus(SessionCapacity.remainingPlaces(session, newCount) == 0
                    ? SessionStatus.FULL : SessionStatus.OPEN);
            session.setUpdatedAt(Instant.now());
            sessionRepository.save(session);
            return new JoinSessionResponse(JoinState.PARTICIPANT, null);
        }

        SessionWaitlist waitlistEntry = waitlistRepository.save(SessionWaitlist.builder()
                .session(session)
                .profile(profile)
                .priorityTier(reliabilityService.priorityTier(profile, joinAt))
                .createdAt(joinAt)
                .build());

        session.setStatus(SessionStatus.FULL);
        session.setUpdatedAt(Instant.now());
        sessionRepository.save(session);

        return new JoinSessionResponse(
                JoinState.WAITLISTED,
                waitlistPosition(sessionId, waitlistEntry.getId())
        );
    }

    /**
     * Edit a single future session while keeping registrations, venue identity,
     * community and season relationships unchanged.
     */
    @Override
    @Transactional
    public SessionDetailResponse updateDetails(Long sessionId, String sport, Instant gameDate,
            int maxParticipants, int minParticipants, BigDecimal priceAmount,
            String city, String address, String meetingPointInstructions, String description, String username) {
        Session session = sessionRepository.findByIdForUpdate(sessionId)
                .orElseThrow(() -> new SessionNotFound("Session not found"));
        Profile actor = profileRepository.findUserByUsername(username)
                .orElseThrow(() -> new UserNotFoundException(NO_USER_FOUND_BY_USERNAME));
        requireCreator(session, actor);
        Instant now = Instant.now();
        if ((session.getStatus() != SessionStatus.OPEN && session.getStatus() != SessionStatus.FULL)
                || session.getGameDate() == null
                || !session.getGameDate().toInstant().isAfter(now)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.CONFLICT,
                    "Só podes editar uma sessão ativa antes do início");
        }
        if (gameDate == null || !gameDate.isAfter(now)) {
            throw new IllegalArgumentException("A nova data deve ser futura");
        }
        if (!gameDate.equals(session.getGameDate().toInstant())) {
            if (session.getRecurrenceSeriesId() != null) {
                throw new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.CONFLICT,
                        "Não é possível mudar a data de uma sessão recorrente isoladamente");
            }
            if (session.getRegistrationOpensAt() != null
                    && !session.getRegistrationOpensAt().isBefore(gameDate)) {
                throw new IllegalArgumentException("A abertura das inscrições deve ser anterior à sessão");
            }
        }
        String selectedSport = sport == null ? "" : sport.trim();
        if (!SportsCatalog.isAllowedSessionSport(selectedSport)) {
            throw new IllegalArgumentException("Modalidade inválida");
        }
        if (!SportsCatalog.ALLOWED.contains(selectedSport) && (session.getCommunity() != null
                || session.getVenue() != null || session.getSeasonCompetition() != null
                || sessionCommunityShareRepository.existsBySession_Id(sessionId))) {
            throw new IllegalArgumentException("Modalidades sugeridas só são permitidas em sessões independentes");
        }
        boolean sportChanged = !selectedSport.equals(session.getSport());
        if (sportChanged) {
            long activeCount = participantRepository.countBySessionIdAndState(
                    sessionId, ParticipantState.ACTIVE);
            if (activeCount != 1
                    || SessionCapacity.totalConfirmed(session, activeCount) != 1
                    || !waitlistRepository.findBySessionIdOrderByPriorityTierAscCreatedAtAsc(sessionId).isEmpty()
                    || session.getCommunity() != null || session.getSeasonCompetition() != null
                    || sessionCommunityShareRepository.existsBySession_Id(sessionId)
                    || session.getVenue() != null || session.getRecurrenceSeriesId() != null) {
                throw new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.CONFLICT,
                        "A modalidade só pode ser alterada numa sessão independente sem inscrições adicionais");
            }
        }
        com.example.desporto24.service.SessionMinimumPlayers.validate(
                minParticipants, selectedSport, maxParticipants);
        if (priceAmount == null || priceAmount.signum() < 0
                || priceAmount.scale() > 2 || priceAmount.precision() > 10) {
            throw new IllegalArgumentException("O preço deve ser válido e ter no máximo duas casas decimais");
        }
        String newCity = city == null ? "" : com.example.desporto24.service.CityCentreService.portugueseName(city);
        String newAddress = address == null ? "" : address.trim();
        if (newCity.isBlank() || newCity.length() > 120
                || newAddress.isBlank() || newAddress.length() > 255) {
            throw new IllegalArgumentException("Localidade e morada são obrigatórias");
        }
        if (session.getVenue() != null
                && (!newCity.equals(session.getCity()) || !newAddress.equals(session.getAddress()))) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.CONFLICT,
                    "A morada de um recinto associado deve ser alterada selecionando outro recinto");
        }
        if (description != null && (description.length() > 1000
                || description.codePoints().anyMatch(cp -> Character.isISOControl(cp)
                        && cp != '\n' && cp != '\r' && cp != '\t'))) {
            throw new IllegalArgumentException("Descrição da sessão inválida");
        }
        if (meetingPointInstructions != null
                && (meetingPointInstructions.length() > 240
                || meetingPointInstructions.codePoints().anyMatch(Character::isISOControl))) {
            throw new IllegalArgumentException("Ponto de encontro inválido");
        }
        long active = participantRepository.countBySessionIdAndState(
                sessionId, ParticipantState.ACTIVE);
        int confirmed = SessionCapacity.totalConfirmed(session, active);
        if (maxParticipants < confirmed) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.CONFLICT,
                    "A lotação não pode ser inferior às presenças confirmadas");
        }
        boolean changed = sportChanged || !gameDate.equals(session.getGameDate().toInstant())
                || maxParticipants != session.getMaxParticipants()
                || minParticipants != com.example.desporto24.service.SessionMinimumPlayers.required(session)
                || priceAmount.compareTo(session.getPriceAmount() == null
                        ? BigDecimal.ZERO : session.getPriceAmount()) != 0
                || !newCity.equals(session.getCity())
                || !newAddress.equals(session.getAddress())
                || !java.util.Objects.equals(
                        meetingPointInstructions == null || meetingPointInstructions.isBlank()
                                ? null : meetingPointInstructions.trim(),
                        session.getMeetingPointInstructions())
                || (description != null && !java.util.Objects.equals(
                        description.isBlank() ? null : description.trim(),
                        session.getDescription()));
        int previousCapacity = session.getMaxParticipants();
        if (sportChanged) {
            session.setSport(selectedSport);
            session.setPlayFormat(com.example.desporto24.service.SessionPlayFormatPolicy.resolve(selectedSport, null));
            session.setAirsoftGameType(null);
        }
        session.setGameDate(java.util.Date.from(gameDate));
        session.setMaxParticipants(maxParticipants);
        session.setMinParticipants(minParticipants);
        session.setPriceAmount(priceAmount);
        if (session.getVenue() == null) {
            if (!newCity.equals(session.getCity()) || !newAddress.equals(session.getAddress())) {
                session.setLatitude(null);
                session.setLongitude(null);
            }
            session.setCity(newCity);
            session.setAddress(newAddress);
        }
        session.setMeetingPointInstructions(
                meetingPointInstructions == null || meetingPointInstructions.isBlank()
                        ? null : meetingPointInstructions.trim());
        // Omitted by older clients: keep the previously saved description.
        // An explicit empty string from the editor clears it.
        if (description != null) {
            session.setDescription(description.isBlank() ? null : description.trim());
        }
        session.setStatus(confirmed == maxParticipants ? SessionStatus.FULL : SessionStatus.OPEN);
        session.setUpdatedAt(now);
        sessionRepository.save(session);

        if (maxParticipants > previousCapacity) {
            boolean promoted = false;
            while (SessionCapacity.remainingPlaces(session,
                    participantRepository.countBySessionIdAndState(
                            sessionId, ParticipantState.ACTIVE)) > 0) {
                if (waitlistPromotionService.promoteNext(session, now).isEmpty()) break;
                promoted = true;
            }
            if (promoted) invalidateConfirmedTeams(sessionId);
        }
        if (changed) sessionNotificationService.notifySessionDetailsUpdated(session);
        return sessionViewMapper.toDetail(session, actor);
    }

    /** Optional location pin pasted by the organiser. Only Google Maps destinations are accepted. */
    @Override
    @Transactional
    public SessionDetailResponse updateGoogleMapsUrl(Long sessionId, String mapsUrl, String username) {
        Session session = sessionRepository.findByIdForUpdate(sessionId)
                .orElseThrow(() -> new SessionNotFound("Session not found"));
        Profile actor = profileRepository.findUserByUsername(username)
                .orElseThrow(() -> new UserNotFoundException(NO_USER_FOUND_BY_USERNAME));
        requireCreator(session, actor);
        if ((session.getStatus() != SessionStatus.OPEN && session.getStatus() != SessionStatus.FULL)
                || session.getGameDate() == null || !session.getGameDate().toInstant().isAfter(Instant.now())) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.CONFLICT, "A sessão já não pode ser editada");
        }
        String normalized = com.example.desporto24.service.SessionGoogleMapsLink.normalize(mapsUrl);
        boolean changed = !java.util.Objects.equals(session.getGoogleMapsUrl(), normalized);
        if (changed) {
            session.setGoogleMapsUrl(normalized);
            // Re-resolve the exact saved destination. Only replace the session pin
            // when the trusted Maps resolver confirms the new coordinates.
            session.setGoogleMapsPinVerified(false);
            if (normalized != null && venueMapLinkService != null) {
                try {
                    var resolved = venueMapLinkService.resolve(normalized);
                    if (resolved.latitude() != null && resolved.longitude() != null
                            && Double.isFinite(resolved.latitude())
                            && Double.isFinite(resolved.longitude())) {
                        session.setLatitude(resolved.latitude());
                        session.setLongitude(resolved.longitude());
                        session.setGoogleMapsPinVerified(true);
                    }
                } catch (IllegalArgumentException ignored) {
                    // Keep the organiser's exact URL, but never display stale
                    // venue or previous pin coordinates as this destination.
                }
            }
            session.setUpdatedAt(Instant.now());
            sessionRepository.save(session);
            sessionNotificationService.notifySessionDetailsUpdated(session);
        }
        return sessionViewMapper.toDetail(session, actor);
    }

    /**
     * Correct the maximum number of places without touching registrations.
     * The session row lock is shared with join(), so concurrent joins cannot
     * slip past a capacity reduction. New places go to the waitlist first.
     */
    @Override
    @Transactional
    public SessionDetailResponse updateCapacity(Long sessionId, int maxParticipants, String username) {
        Session session = sessionRepository.findByIdForUpdate(sessionId)
                .orElseThrow(() -> new SessionNotFound("Session not found"));
        Profile actor = profileRepository.findUserByUsername(username)
                .orElseThrow(() -> new UserNotFoundException(NO_USER_FOUND_BY_USERNAME));
        requireCreator(session, actor);
        if ((session.getStatus() != SessionStatus.OPEN && session.getStatus() != SessionStatus.FULL)
                || session.getGameDate() == null
                || !session.getGameDate().toInstant().isAfter(Instant.now())) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.CONFLICT,
                    "A lotação só pode ser alterada antes do início da sessão");
        }
        if (maxParticipants < 2 || maxParticipants > 100) {
            throw new IllegalArgumentException("A lotação deve estar entre 2 e 100 jogadores");
        }
        long active = participantRepository.countBySessionIdAndState(sessionId, ParticipantState.ACTIVE);
        int confirmed = SessionCapacity.totalConfirmed(session, active);
        if (maxParticipants < confirmed) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.CONFLICT,
                    "Não podes reduzir a lotação abaixo dos jogadores já confirmados");
        }
        int previous = session.getMaxParticipants() == null ? 0 : session.getMaxParticipants();
        if (previous == maxParticipants) return sessionViewMapper.toDetail(session, actor);

        // Preserve a valid custom minimum when possible, but never leave a
        // minimum greater than the new capacity.
        int minimum = com.example.desporto24.service.SessionMinimumPlayers.required(session);
        session.setMaxParticipants(maxParticipants);
        if (minimum > maxParticipants) session.setMinParticipants(maxParticipants);
        Instant now = Instant.now();
        session.setStatus(confirmed == maxParticipants ? SessionStatus.FULL : SessionStatus.OPEN);
        session.setUpdatedAt(now);
        sessionRepository.save(session);

        if (maxParticipants > previous) {
            boolean promoted = false;
            while (SessionCapacity.remainingPlaces(session,
                    participantRepository.countBySessionIdAndState(
                            sessionId, ParticipantState.ACTIVE)) > 0) {
                if (waitlistPromotionService.promoteNext(session, now).isEmpty()) break;
                promoted = true;
            }
            if (promoted) invalidateConfirmedTeams(sessionId);
        }
        return sessionViewMapper.toDetail(session, actor);
    }

    /** Update only private arrival instructions, not the catalogue venue or
     * its reference point. Row locking serializes concurrent organizer edits.
     */
    @Override
    @Transactional
    public SessionDetailResponse updateSkillLevel(
            Long sessionId, com.example.desporto24.enumeration.SessionSkillLevel skillLevel, String username) {
        Session session = sessionRepository.findByIdForUpdate(sessionId)
                .orElseThrow(() -> new SessionNotFound("Session not found"));
        Profile actor = profileRepository.findUserByUsername(username)
                .orElseThrow(() -> new UserNotFoundException(NO_USER_FOUND_BY_USERNAME));
        requireCreator(session, actor);
        if (session.getStatus() != SessionStatus.OPEN && session.getStatus() != SessionStatus.FULL) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.CONFLICT,
                    "O nível só pode ser alterado enquanto a sessão está aberta");
        }
        if (session.getSkillLevel() != skillLevel) {
            session.setSkillLevel(skillLevel);
            session.setUpdatedAt(Instant.now());
            sessionRepository.save(session);
        }
        return sessionViewMapper.toDetail(session, actor);
    }

    @Override
    @Transactional
    public SessionDetailResponse updateMeetingPoint(
            Long sessionId, String instructions, String username) {
        Session session = sessionRepository.findByIdForUpdate(sessionId)
                .orElseThrow(() -> new SessionNotFound("Session not found"));
        Profile actor = profileRepository.findUserByUsername(username)
                .orElseThrow(() -> new UserNotFoundException(NO_USER_FOUND_BY_USERNAME));
        requireCreator(session, actor);
        if ((session.getStatus() != SessionStatus.OPEN && session.getStatus() != SessionStatus.FULL)
                || session.getGameDate() == null
                || !session.getGameDate().toInstant().isAfter(Instant.now())) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.CONFLICT,
                    "O ponto de encontro só pode ser alterado antes do início da sessão");
        }
        if (instructions != null && (instructions.length() > 240
                || instructions.codePoints().anyMatch(Character::isISOControl))) {
            throw new IllegalArgumentException("Instruções de chegada inválidas");
        }
        String normalized = instructions == null || instructions.isBlank()
                ? null : instructions.trim();
        if (!java.util.Objects.equals(normalized, session.getMeetingPointInstructions())) {
            session.setMeetingPointInstructions(normalized);
            session.setUpdatedAt(Instant.now());
            sessionRepository.save(session);
            // Only a genuine change sends an in-app alert. The alert itself
            // deliberately contains neither the private note nor venue GPS.
            sessionNotificationService.notifyMeetingPointUpdated(session);
        }
        return sessionViewMapper.toDetail(session, actor);
    }

    @Override
    @Transactional
    public SessionDetailResponse openRegistration(Long sessionId, String username) {
        Session session = sessionRepository.findByIdForUpdate(sessionId)
                .orElseThrow(() -> new SessionNotFound("Session not found"));
        Profile actor = profileRepository.findUserByUsername(username)
                .orElseThrow(() -> new UserNotFoundException(NO_USER_FOUND_BY_USERNAME));
        requireCreator(session, actor);
        if (session.getCommunity() == null
                || session.getRegistrationOpeningMode()
                    != com.example.desporto24.enumeration.RegistrationOpeningMode.MANUAL) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.CONFLICT, "Esta convocatória não está pendente");
        }
        assertJoinable(session);
        session.setRegistrationOpeningMode(
                com.example.desporto24.enumeration.RegistrationOpeningMode.IMMEDIATE);
        session.setRegistrationOpensAt(null);
        session.setUpdatedAt(Instant.now());
        sessionRepository.save(session);
        if (callUpOpeningAnnouncer != null) {
            try {
                callUpOpeningAnnouncer.announce(session.getId(), Instant.now());
            } catch (RuntimeException failed) {
                // Opening the call-up must never fail because an alert could not be sent.
                org.slf4j.LoggerFactory.getLogger(SessionServiceImpl.class)
                        .warn("Call-up opening alert failed for session {}", session.getId(), failed);
            }
        }
        return sessionViewMapper.toDetail(session, actor);
    }

    /**
     * Scoped 256-bit organizer invitation. It authorizes joining this session
     * only, never community membership, browsing or roster access.
     * All normal exclusion, reliability, capacity and waitlist checks still run.
     */
    private void requireValidGuestToken(Session session, String token) {
        // Private (invite-only) games are exactly what the invitation link is for.
        if ((session.getAudience() != SessionAudience.PUBLIC
                    && session.getAudience() != SessionAudience.COMMUNITY_ONLY)
                || Boolean.FALSE.equals(session.getEnabled())
                || session.getGuestLinkHash() == null
                || token == null || !token.matches("[A-Za-z0-9_-]{43}")) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.NOT_FOUND, "Convite indisponível");
        }
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            String encoded = java.util.HexFormat.of().formatHex(digest);
            if (!java.security.MessageDigest.isEqual(
                    session.getGuestLinkHash().getBytes(java.nio.charset.StandardCharsets.US_ASCII),
                    encoded.getBytes(java.nio.charset.StandardCharsets.US_ASCII))) {
                throw new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.NOT_FOUND, "Convite indisponível");
            }
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private void assertJoinable(Session session) {
        if (session.getStatus() == SessionStatus.CANCELLED
                || session.getStatus() == SessionStatus.COMPLETED) {
            throw new IllegalStateException("Este jogo já não aceita inscrições.");
        }
        if (session.getGameDate() == null || !session.getGameDate().toInstant().isAfter(Instant.now())) {
            throw new IllegalStateException("Este jogo já começou.");
        }
    }

    private int waitlistPosition(Long sessionId, Long entryId) {
        List<SessionWaitlist> ordered = waitlistRepository
                .findBySessionIdOrderByPriorityTierAscCreatedAtAsc(sessionId);
        for (int i = 0; i < ordered.size(); i++) {
            if (ordered.get(i).getId().equals(entryId)) {
                return i + 1;
            }
        }
        throw new IllegalStateException("Waitlist entry not found after save");
    }


    @Override
    @Transactional
    public SessionDetailResponse updateExternalConfirmations(
            Long sessionId, int externalConfirmed, String username) {
        // The same row lock as join() serialises changes to reserved places.
        Session session = sessionRepository.findByIdForUpdate(sessionId)
                .orElseThrow(() -> new SessionNotFound("Session not found"));
        Profile actor = profileRepository.findUserByUsername(username)
                .orElseThrow(() -> new UserNotFoundException(NO_USER_FOUND_BY_USERNAME));
        requireCreator(session, actor);
        assertJoinable(session);

        int max = session.getMaxParticipants() == null ? 0 : session.getMaxParticipants();
        long active = participantRepository.countBySessionIdAndState(
                sessionId, ParticipantState.ACTIVE);
        if (externalConfirmed < 0 || externalConfirmed > 99 || externalConfirmed >= max
                || active + externalConfirmed > max) {
            throw new IllegalArgumentException(
                    "Confirmed external players exceed available session capacity");
        }

        // Approved guest claims already occupy numbered external seats.
        // The manual legacy counter must never silently evict those guests.
        long approvedGuests = sessionGuestRequests.countBySessionIdAndStatus(
                sessionId, com.example.desporto24.model.session.SessionGuestRequest.State.APPROVED);
        if (externalConfirmed < approvedGuests) {
            throw new IllegalArgumentException("External seats cannot be below approved guest requests");
        }

        int previous = session.getExternalConfirmedParticipants() == null
                ? 0 : session.getExternalConfirmedParticipants();
        Instant now = Instant.now();
        session.setExternalConfirmedParticipants(externalConfirmed);
        session.setStatus(SessionCapacity.remainingPlaces(session, active) == 0
                ? SessionStatus.FULL : SessionStatus.OPEN);
        session.setUpdatedAt(now);
        sessionRepository.save(session);

        // Releasing reserved places must honour the existing waitlist first.
        if (externalConfirmed < previous) {
            boolean promoted = false;
            while (SessionCapacity.remainingPlaces(session,
                    participantRepository.countBySessionIdAndState(
                            sessionId, ParticipantState.ACTIVE)) > 0) {
                if (waitlistPromotionService.promoteNext(session, now).isEmpty()) {
                    break;
                }
                promoted = true;
            }
            if (promoted) {
                invalidateConfirmedTeams(sessionId);
            }
        }

        return sessionViewMapper.toDetail(session, actor);
    }

    @Override
    @Transactional
    public void leave(Long sessionId, String username) {
        Session session = sessionRepository.findByIdForUpdate(sessionId)
                .orElseThrow(() -> new SessionNotFound("Session not found"));
        Profile actor = profileRepository.findUserByUsername(username)
                .orElseThrow(() -> new UserNotFoundException(NO_USER_FOUND_BY_USERNAME));

        boolean communityGame = session.getCommunity() != null
                || (sessionCommunityShareRepository != null
                    && sessionCommunityShareRepository.existsBySession_Id(sessionId));
        if (session.getProfile().getId().equals(actor.getId()) && !communityGame) {
            throw new AccessDeniedException("Session creator must cancel the session instead of leaving");
        }
        requireParticipantChangesAllowed(session);

        var activeMembership = participantRepository
                .findBySessionIdAndProfileIdAndState(
                        sessionId, actor.getId(), ParticipantState.ACTIVE);

        if (activeMembership.isEmpty()) {
            var waitlistEntry = waitlistRepository
                    .findBySessionIdAndProfileId(sessionId, actor.getId());

            if (waitlistEntry.isPresent()) {
                waitlistRepository.delete(waitlistEntry.get());
                return;
            }

            throw new IllegalStateException(
                    "User is not an active participant or waitlisted"
            );
        }

        SessionParticipant membership = activeMembership.get();
        Instant now = Instant.now();
        AttendanceStatus leaveAttendance = reliabilityService.leaveAttendanceStatus(
                now, session.getGameDate().toInstant());

        membership.setState(ParticipantState.LEFT);
        membership.setExitedAt(now);

        if (leaveAttendance == AttendanceStatus.LATE_CANCELLED) {
            membership.setAttendanceStatus(AttendanceStatus.LATE_CANCELLED);
            membership.setAttendanceRecordedAt(now);
        }

        participantRepository.save(membership);

        waitlistPromotionService.promoteNext(session, now);
        invalidateConfirmedTeams(sessionId);
        // «Falta um»: if a spot is still free, Jynlo starts looking for a replacement on its own.
        boolean searching = spotFill != null && spotFill.enabled(sessionId) && spotFill.onPlayerLeft(session);
        if (communityGame) {
            int remaining = SessionCapacity.totalConfirmed(session,
                    participantRepository.countBySessionIdAndState(sessionId, ParticipantState.ACTIVE));
            sessionNotificationService.notifyPlayerLeft(session, actor, remaining, session.getMaxParticipants());
        } else if (searching) {
            sessionNotificationService.notifyOrganiserSearching(session, actor);
        }
    }

    @Override
    @Transactional
    public void cancel(Long sessionId, String username) {
        Session session = sessionRepository.findByIdForUpdate(sessionId)
                .orElseThrow(() -> new SessionNotFound("Session not found"));
        Profile actor = profileRepository.findUserByUsername(username)
                .orElseThrow(() -> new UserNotFoundException(NO_USER_FOUND_BY_USERNAME));

        requireCreator(session, actor);

        if (session.getStatus() == SessionStatus.COMPLETED) {
            throw new IllegalStateException("Completed sessions cannot be cancelled");
        }
        // Repeated cancellation requests must never create duplicate player
        // notifications or duplicate push events.
        if (session.getStatus() == SessionStatus.CANCELLED) return;

        session.setStatus(SessionStatus.CANCELLED);
        session.setUpdatedAt(Instant.now());
        sessionRepository.save(session);
        sessionNotificationService.notifySessionCancelled(session);
        refundAfterCancel(session.getId());
    }

    @Override
    @Transactional
    public void withdrawByAdmin(Long sessionId, String admin, String reason) {
        String why = reason == null ? "" : reason.strip();
        if (why.length() < 3 || why.length() > 300) throw new IllegalArgumentException("Indica o motivo (3 a 300 caracteres).");
        Session session = sessionRepository.findByIdForUpdate(sessionId)
                .orElseThrow(() -> new SessionNotFound("Session not found"));
        if (session.getStatus() == SessionStatus.CANCELLED) return;
        if (session.getStatus() == SessionStatus.COMPLETED) {
            throw new IllegalStateException("Completed sessions cannot be cancelled");
        }
        session.setStatus(SessionStatus.CANCELLED);
        session.setUpdatedAt(Instant.now());
        sessionRepository.save(session);
        sessionNotificationService.notifyWithdrawnByAdmin(session, why);
        refundAfterCancel(session.getId());
        log.info("Session {} withdrawn by admin {}: {}", sessionId, admin, why);
    }

    @Override
    @Transactional
    public void complete(Long sessionId, String username) {
        Session session = sessionRepository.findByIdForUpdate(sessionId)
                .orElseThrow(() -> new SessionNotFound("Session not found"));
        Profile actor = profileRepository.findUserByUsername(username)
                .orElseThrow(() -> new UserNotFoundException(NO_USER_FOUND_BY_USERNAME));

        requireCreator(session, actor);

        if (session.getStatus() == SessionStatus.CANCELLED) {
            throw new IllegalStateException("Cancelled sessions cannot be completed");
        }
        if (session.getStatus() == SessionStatus.COMPLETED) {
            throw new IllegalStateException("Session is already completed");
        }

        Instant now = Instant.now();
        if (session.getGameDate() == null || session.getGameDate().toInstant().isAfter(now)) {
            throw new IllegalStateException("Session cannot be completed before it starts");
        }

        if (session.getMinParticipants() != null) {
            long active = participantRepository.countBySessionIdAndState(
                    sessionId, ParticipantState.ACTIVE);
            int total = com.example.desporto24.service.SessionCapacity.totalConfirmed(session, active);
            if (total < com.example.desporto24.service.SessionMinimumPlayers.required(session)) {
                throw new IllegalStateException("O mínimo de jogadores não foi atingido. A sessão não se realizou");
            }
        }

        session.setStatus(SessionStatus.COMPLETED);
        session.setUpdatedAt(now);
        sessionRepository.save(session);
        pilotEventService.recordSessionCompleted(actor, sessionId);
    }

    @Override
    @Transactional
    public void reportDidNotOccur(Long sessionId, String username) {
        reportProblem(sessionId, SessionProblemType.NOT_OCCURRED, null, username);
    }

    @Override
    @Transactional
    public void reportProblem(Long sessionId, SessionProblemType type, String details, String username) {
        Session session = sessionRepository.findByIdForUpdate(sessionId)
                .orElseThrow(() -> new SessionNotFound("Session not found"));
        Profile actor = profileRepository.findUserByUsername(username)
                .orElseThrow(() -> new UserNotFoundException(NO_USER_FOUND_BY_USERNAME));

        requireCreator(session, actor);

        Instant now = Instant.now();
        if (session.getGameDate() == null || session.getGameDate().toInstant().isAfter(now)) {
            throw new IllegalStateException("Session problem cannot be reported before it starts");
        }
        if (session.getProblemType() != null) {
            throw new IllegalStateException("A session problem has already been reported");
        }
        if (session.getStatus() == SessionStatus.CANCELLED
                || session.getStatus() == SessionStatus.COMPLETED) {
            throw new IllegalStateException("Session is already closed");
        }

        session.setProblemType(type);
        session.setProblemDetails(details == null || details.isBlank() ? null : details.trim());
        session.setUpdatedAt(now);

        if (type == SessionProblemType.NOT_OCCURRED) {
            session.setOutcome(SessionOutcome.NOT_OCCURRED);
            session.setStatus(SessionStatus.CANCELLED);
        }

        sessionRepository.save(session);
        if (type == SessionProblemType.NOT_OCCURRED) refundAfterCancel(session.getId());
    }

    @Override
    @Transactional
    public void removeParticipant(Long sessionId, Long participantId, String username) {
        Session session = sessionRepository.findByIdForUpdate(sessionId)
                .orElseThrow(() -> new SessionNotFound("Session not found"));
        Profile actor = profileRepository.findUserByUsername(username)
                .orElseThrow(() -> new UserNotFoundException(NO_USER_FOUND_BY_USERNAME));

        requireCreator(session, actor);
        requireParticipantChangesAllowed(session);

        SessionParticipant membership = participantRepository.findById(participantId)
                .orElseThrow(() -> new IllegalStateException("Participant not found"));

        if (!membership.getSession().getId().equals(sessionId)) {
            throw new IllegalArgumentException("Participant does not belong to this session");
        }
        if (membership.getProfile().getId().equals(session.getProfile().getId())) {
            throw new AccessDeniedException("Creator cannot remove themselves");
        }
        if (membership.getState() != ParticipantState.ACTIVE) {
            return;
        }

        Instant now = Instant.now();
        membership.setState(ParticipantState.REMOVED);
        membership.setExitedAt(now);
        participantRepository.save(membership);
        sessionNotificationService.notifyParticipantRemoved(session, membership.getProfile());

        waitlistPromotionService.promoteNext(session, now);
        invalidateConfirmedTeams(sessionId);
    }

    private void invalidateConfirmedTeams(Long sessionId) {
        List<SessionParticipant> activeParticipants = participantRepository
                .findBySessionIdAndStateOrderByJoinedAtAsc(sessionId, ParticipantState.ACTIVE);
        boolean changed = false;
        for (SessionParticipant participant : activeParticipants) {
            if (participant.getTeamCode() != null) {
                participant.setTeamCode(null);
                changed = true;
            }
        }
        if (changed) {
            participantRepository.saveAll(activeParticipants);
            // The teams had been made: make them again for whoever is going now (after this change is saved).
            if (teamRebuildEvents != null) teamRebuildEvents.publishEvent(new com.example.desporto24.service.TeamRebuildListener.TeamsNeedRebuild(sessionId));
        }
    }

    private void requireParticipantChangesAllowed(Session session) {
        if (session.getStatus() == SessionStatus.CANCELLED
                || session.getStatus() == SessionStatus.COMPLETED) {
            throw new IllegalStateException("Participants cannot be changed after the session ends");
        }
    }

    private void requireCreator(Session session, Profile actor) {
        if (session.getProfile() == null
                || !session.getProfile().getId().equals(actor.getId())) {
            throw new AccessDeniedException("Only the session creator can perform this action");
        }
    }

    @Override
    @Transactional(readOnly = true)
    public MySessionsResponse mine(String username) {
        Profile profile = profileRepository.findUserByUsername(username)
                .orElseThrow(() -> new UserNotFoundException(NO_USER_FOUND_BY_USERNAME));

        List<Session> createdSessions = sessionRepository
                .findByProfileIdOrderByGameDateAsc(profile.getId());

        Set<Long> createdIds = createdSessions.stream()
                .map(Session::getId)
                .collect(Collectors.toCollection(LinkedHashSet::new));

        List<Session> joinedSessions = participantRepository
                .findByProfileIdAndStateOrderByJoinedAtAsc(profile.getId(), ParticipantState.ACTIVE)
                .stream()
                .map(SessionParticipant::getSession)
                .filter(session -> !createdIds.contains(session.getId()))
                .toList();

        List<Session> waitlistedSessions = waitlistRepository
                .findByProfileIdOrderByCreatedAtAsc(profile.getId())
                .stream()
                .map(SessionWaitlist::getSession)
                .toList();

        Set<Long> sessionIds = new LinkedHashSet<>(createdIds);
        joinedSessions.stream().map(Session::getId).forEach(sessionIds::add);
        waitlistedSessions.stream().map(Session::getId).forEach(sessionIds::add);

        Map<Long, Long> participantCounts = sessionIds.isEmpty()
                ? Map.of()
                : participantRepository.countBySessionIdsAndState(sessionIds, ParticipantState.ACTIVE)
                        .stream()
                        .collect(Collectors.toMap(row -> (Long) row[0], row -> (Long) row[1]));

        List<SessionSummaryResponse> created = createdSessions.stream()
                .map(session -> sessionViewMapper.toSummary(session, null, null, participantCounts))
                .toList();
        List<SessionSummaryResponse> joined = joinedSessions.stream()
                .map(session -> sessionViewMapper.toSummary(session, null, null, participantCounts))
                .toList();
        List<SessionSummaryResponse> waitlisted = waitlistedSessions.stream()
                .map(session -> sessionViewMapper.toSummary(session, null, null, participantCounts))
                .toList();

        return new MySessionsResponse(created, joined, waitlisted);
    }

    /** Gives back in-app payments once the cancellation is saved; never blocks or undoes the cancellation. */
    private void refundAfterCancel(Long sessionId) {
        var payments = onlinePayments;
        if (payments == null || sessionId == null) return;
        com.example.desporto24.service.payment.AfterCommit.run(() -> {
            try {
                payments.refundCancelledSession(sessionId);
            } catch (RuntimeException e) {
                log.warn("Refunds for cancelled session {} failed: {}", sessionId, e.getMessage());
            }
        });
    }
}
