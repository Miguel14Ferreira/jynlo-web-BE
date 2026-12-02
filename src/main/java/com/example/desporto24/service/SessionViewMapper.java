package com.example.desporto24.service;

import com.example.desporto24.enumeration.ParticipantState;
import com.example.desporto24.enumeration.SessionStatus;
import com.example.desporto24.enumeration.SessionAudience;
import com.example.desporto24.model.Profile;
import com.example.desporto24.model.Session;
import com.example.desporto24.model.dto.session.SessionDetailResponse;
import com.example.desporto24.model.dto.session.SessionSummaryResponse;
import com.example.desporto24.model.session.SessionWaitlist;
import com.example.desporto24.repository.session.SessionParticipantRepository;
import com.example.desporto24.repository.session.SessionWaitlistRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Component
@RequiredArgsConstructor
public class SessionViewMapper {

    private final SessionParticipantRepository participantRepository;
    private final SessionWaitlistRepository waitlistRepository;
    private final VenueService venueService;

    /** Optional so tests can build the mapper without it: named WhatsApp guests may be balanced. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.repository.session.SessionGuestRequestRepository guestRequests;

    /** Optional so tests can build the mapper without them: ranked teams need a table to balance from. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.repository.community.CommunitySeasonRepository seasons;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.repository.community.CommunityRoundEntryRepository roundEntries;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.repository.community.CommunityStandingsArchiveRepository standingsArchives;

    /** Optional so tests can build the mapper without payments. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.repository.session.SessionPaymentSetupRepository paymentSetups;

    public SessionSummaryResponse toSummary(Session session, Double distanceKm) {
        return toSummary(session, distanceKm, null);
    }

    public SessionSummaryResponse toSummary(Session session, Double distanceKm, Profile viewer) {
        return toSummary(session, distanceKm, viewer, null);
    }

    public SessionSummaryResponse toSummary(
            Session session,
            Double distanceKm,
            Profile viewer,
            Map<Long, Long> participantCounts) {
        boolean joinedByViewer = viewer != null && participantRepository
                .existsBySessionIdAndProfileIdAndState(
                        session.getId(), viewer.getId(), ParticipantState.ACTIVE);
        boolean waitlistedByViewer = viewer != null && waitlistRepository
                .findBySessionIdAndProfileId(session.getId(), viewer.getId())
                .isPresent();

        return new SessionSummaryResponse(
                session.getId(),
                session.getSport(),
                session.getCity(),
                session.getGameDate().toInstant(),
                distanceKm,
                SessionCapacity.totalConfirmed(session, participantCounts == null
                        ? participantRepository.countBySessionIdAndState(
                                session.getId(), ParticipantState.ACTIVE)
                        : participantCounts.getOrDefault(session.getId(), 0L)),
                session.getMaxParticipants() == null ? 0 : session.getMaxParticipants(),
                session.getPriceAmount() == null ? BigDecimal.ZERO : session.getPriceAmount(),
                Boolean.TRUE.equals(session.getPrivateGame()),
                session.getStatus() == null ? SessionStatus.OPEN : session.getStatus(),
                session.getAudience() == null ? SessionAudience.PUBLIC : session.getAudience(),
                joinedByViewer,
                waitlistedByViewer,
                session.getRecurrenceSeriesId(),
                session.getCommunity() == null ? null : session.getCommunity().getId(),
                session.getSeasonCompetition() == null ? null
                        : session.getSeasonCompetition().getCommunity().getId(),
                session.getAirsoftGameType()
        ).withSkillLevel(session.getSkillLevel())
                .withCourtBooked(Boolean.TRUE.equals(session.getCourtBooked()) ? Boolean.TRUE : null)
                .withMinPlayers(SessionMinimumPlayers.required(session));
    }

    public SessionSummaryResponse toSummary(
            Session session,
            Double distanceKm,
            Map<Long, Long> participantCounts,
            Set<Long> joinedSessionIds,
            Set<Long> waitlistedSessionIds) {
        return new SessionSummaryResponse(
                session.getId(),
                session.getSport(),
                session.getCity(),
                session.getGameDate().toInstant(),
                distanceKm,
                SessionCapacity.totalConfirmed(session,
                        participantCounts.getOrDefault(session.getId(), 0L)),
                session.getMaxParticipants() == null ? 0 : session.getMaxParticipants(),
                session.getPriceAmount() == null ? BigDecimal.ZERO : session.getPriceAmount(),
                Boolean.TRUE.equals(session.getPrivateGame()),
                session.getStatus() == null ? SessionStatus.OPEN : session.getStatus(),
                session.getAudience() == null ? SessionAudience.PUBLIC : session.getAudience(),
                joinedSessionIds.contains(session.getId()),
                waitlistedSessionIds.contains(session.getId()),
                session.getRecurrenceSeriesId(),
                session.getCommunity() == null ? null : session.getCommunity().getId(),
                session.getSeasonCompetition() == null ? null
                        : session.getSeasonCompetition().getCommunity().getId(),
                session.getAirsoftGameType()
        ).withSkillLevel(session.getSkillLevel())
                .withCourtBooked(Boolean.TRUE.equals(session.getCourtBooked()) ? Boolean.TRUE : null)
                .withMinPlayers(SessionMinimumPlayers.required(session));
    }

    public SessionDetailResponse toDetail(Session session, Profile viewer) {
        boolean creator = viewer != null
                && session.getProfile() != null
                && session.getProfile().getId().equals(viewer.getId());

        boolean participant = viewer != null && participantRepository
                .existsBySessionIdAndProfileIdAndState(
                        session.getId(), viewer.getId(), ParticipantState.ACTIVE);

        Optional<SessionWaitlist> waitlistEntry = viewer == null
                ? Optional.empty()
                : waitlistRepository.findBySessionIdAndProfileId(session.getId(), viewer.getId());

        Integer waitlistPosition = waitlistEntry.map(entry -> {
            List<SessionWaitlist> ordered = waitlistRepository
                    .findBySessionIdOrderByPriorityTierAscCreatedAtAsc(session.getId());
            int index = ordered.stream()
                    .map(SessionWaitlist::getId)
                    .toList()
                    .indexOf(entry.getId());
            return index < 0 ? null : index + 1;
        }).orElse(null);

        boolean enrolled = creator || participant;
        int participantCount = SessionCapacity.totalConfirmed(session,
                participantRepository.countBySessionIdAndState(session.getId(), ParticipantState.ACTIVE));
        boolean publicAudience = session.getAudience() == SessionAudience.PUBLIC
                || (session.getAudience() == null && session.getCommunity() == null);
        boolean canSharePublicly = publicAudience
                && !Boolean.TRUE.equals(session.getPrivateGame())
                && !Boolean.FALSE.equals(session.getEnabled());
        // People deciding whether to go want to know where it is: a public game at a catalogue venue (a public
        // place) shows its address to everyone, and so does a public game whose organiser chose so.
        boolean canSeeExactAddress = enrolled || canSharePublicly
                && (session.getVenue() != null || Boolean.TRUE.equals(session.getShowAddressPublicly()));

        return new SessionDetailResponse(
                session.getId(),
                session.getSport(),
                session.getCity(),
                session.getGameDate().toInstant(),
                null,
                participantCount,
                session.getMaxParticipants() == null ? 0 : session.getMaxParticipants(),
                session.getPriceAmount() == null ? BigDecimal.ZERO : session.getPriceAmount(),
                Boolean.TRUE.equals(session.getPrivateGame()),
                session.getStatus() == null ? SessionStatus.OPEN : session.getStatus(),
                session.getProfile() == null ? null : session.getProfile().getUsername(),
                canSeeExactAddress ? session.getAddress() : null,
                canSeeExactAddress,
                enrolled,
                waitlistEntry.isPresent(),
                waitlistPosition,
                session.getGamePhoto(),
                // The venue response includes its street address, GPS coordinates and ID.
                // Never reveal the exact meeting point through this nested DTO
                // while the top-level session address is intentionally hidden.
                canSeeExactAddress && session.getVenue() != null
                        ? venueService.toResponse(session.getVenue()) : null,
                session.getAudience() == null ? SessionAudience.PUBLIC : session.getAudience(),
                session.getRecurrenceSeriesId(),
                session.getProblemType(),
                creator ? session.getProblemDetails() : null,
                // A season game created from "Jogo para as minhas comunidades" belongs to its season's community:
                // the organiser records its result and shares that table from the game screen.
                TeamBalancingSportPolicy.rankingCommunity(session) == null ? null
                        : TeamBalancingSportPolicy.rankingCommunity(session).getId(),
                canSharePublicly,
                session.getExternalConfirmedParticipants() == null
                        ? 0 : session.getExternalConfirmedParticipants(),
                session.getRegistrationOpeningMode() == null
                        ? com.example.desporto24.enumeration.RegistrationOpeningMode.IMMEDIATE
                        : session.getRegistrationOpeningMode(),
                session.getRegistrationOpensAt(),
                (TeamBalancingSportPolicy.isEligible(session)
                        || (guestRequests != null && session.getId() != null
                        && TeamBalancingSportPolicy.isEligibleWithGuests(session, (int) guestRequests
                        .countBySessionIdAndStatus(session.getId(),
                                com.example.desporto24.model.session.SessionGuestRequest.State.APPROVED))))
                        && hasRankingData(session),
                session.getPlayFormat(),
                // This may specify an entry gate, so keep it private just like
                // the precise street and nested venue GPS coordinates.
                enrolled ? session.getMeetingPointInstructions() : null,
                SessionMinimumPlayers.required(session),
                session.getAirsoftGameType(),
                session.getDescription(),
                canSeeExactAddress ? session.getGoogleMapsUrl() : null,
                canSeeExactAddress && (session.getGoogleMapsUrl() == null
                        || Boolean.TRUE.equals(session.getGoogleMapsPinVerified()))
                        ? session.getLatitude() : null,
                canSeeExactAddress && (session.getGoogleMapsUrl() == null
                        || Boolean.TRUE.equals(session.getGoogleMapsPinVerified()))
                        ? session.getLongitude() : null,
                session.getSkillLevel(),
                paymentMethod(session)
        );
    }

    /** Only the method (MB WAY or in person): the number stays with enrolled players. */
    private String paymentMethod(Session session) {
        if (paymentSetups == null || session.getId() == null || session.getPriceAmount() == null
                || session.getPriceAmount().signum() <= 0) return null;
        return paymentSetups.findById(session.getId())
                .map(com.example.desporto24.model.session.SessionPaymentSetup::getMethod)
                .orElse(null);
    }

    /**
     * Balanced and "best vs the rest" teams need results to rank players: the active season's rounds
     * or an imported table, the same sources the team suggestion uses. Without either, only random and
     * manual teams are offered instead of options that would fail.
     */
    boolean hasRankingData(Session session) {
        var community = TeamBalancingSportPolicy.rankingCommunity(session);
        if (community == null || community.getId() == null) return false;
        if (seasons == null || roundEntries == null || standingsArchives == null) return true;
        Long communityId = community.getId();
        boolean seasonResults = seasons.findByCommunityIdAndActiveTrueOrderByCreatedAtDesc(communityId).stream()
                .filter(season -> season.getSport() == null || season.getSport().equalsIgnoreCase(session.getSport()))
                .findFirst()
                .map(season -> roundEntries.existsByRoundSeasonId(season.getId()))
                .orElse(false);
        return seasonResults || standingsArchives
                .findFirstByCommunityIdAndEntryTypeOrderByCreatedAtDescIdDesc(communityId, "INDIVIDUAL").isPresent();
    }
}
