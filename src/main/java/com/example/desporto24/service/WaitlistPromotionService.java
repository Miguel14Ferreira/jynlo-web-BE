package com.example.desporto24.service;

import com.example.desporto24.enumeration.AttendanceStatus;
import com.example.desporto24.enumeration.ParticipantState;
import com.example.desporto24.enumeration.SessionAudience;
import com.example.desporto24.enumeration.SessionStatus;
import com.example.desporto24.model.Session;
import com.example.desporto24.model.session.SessionParticipant;
import com.example.desporto24.repository.SessionRepository;
import com.example.desporto24.repository.session.SessionParticipantRepository;
import com.example.desporto24.repository.session.SessionOrganizerExclusionRepository;
import com.example.desporto24.repository.session.SessionWaitlistRepository;
import com.example.desporto24.repository.community.CommunityMemberRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class WaitlistPromotionService {

    private final SessionParticipantRepository participantRepository;
    private final SessionOrganizerExclusionRepository exclusionRepository;
    private final SessionWaitlistRepository waitlistRepository;
    private final SessionRepository sessionRepository;
    private final CommunityMemberRepository memberRepository;
    private final SessionNotificationService sessionNotificationService;
    private final PilotEventService pilotEventService;
    /** Guests on the invitation waiting list (status PENDING) come after registered players. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.repository.session.SessionGuestRequestRepository guestRequests;

    @Transactional
    public Optional<SessionParticipant> promoteNext(Session session, Instant now) {
        if (session.getStatus() == SessionStatus.CANCELLED
                || session.getStatus() == SessionStatus.COMPLETED) {
            return Optional.empty();
        }

        // Joining is forbidden once kickoff has passed; promotion must follow the same rule.
        if (session.getGameDate() == null
                || !session.getGameDate().toInstant().isAfter(now)) {
            return Optional.empty();
        }

        // A promotion cannot consume a place already reserved for an external player.
        long active = participantRepository.countBySessionIdAndState(
                session.getId(), ParticipantState.ACTIVE);
        if (SessionCapacity.remainingPlaces(session, active) == 0) {
            recomputeStatus(session, now);
            return Optional.empty();
        }

        Optional<SessionParticipant> promoted = waitlistRepository
                .findBySessionIdOrderByPriorityTierAscCreatedAtAsc(session.getId())
                .stream()
                .filter(entry -> session.getAudience() != SessionAudience.COMMUNITY_ONLY
                        || session.getCommunity() == null
                        || memberRepository.existsByCommunityIdAndProfileId(
                                session.getCommunity().getId(), entry.getProfile().getId()))
                .filter(entry -> !exclusionRepository.existsByOrganizerIdAndExcludedId(
                        session.getProfile().getId(), entry.getProfile().getId()))
                .findFirst()
                .map(entry -> {
                    waitlistRepository.delete(entry);

                    SessionParticipant participant = participantRepository
                            .findBySessionIdAndProfileId(session.getId(), entry.getProfile().getId())
                            .orElseGet(SessionParticipant::new);

                    participant.setSession(session);
                    participant.setProfile(entry.getProfile());
                    participant.setState(ParticipantState.ACTIVE);
                    participant.setAttendanceStatus(AttendanceStatus.PENDING);
                    participant.setJoinedAt(now);
                    participant.setExitedAt(null);
                    participant.setAttendanceReportedBy(null);
                    participant.setAttendanceRecordedAt(null);
                    participant.setTeamCode(null);

                    SessionParticipant saved = participantRepository.save(participant);
                    pilotEventService.recordSessionJoined(entry.getProfile(), session.getId());
                    sessionNotificationService.notifyWaitlistPromoted(session, entry.getProfile());
                    return saved;
                });

        if (promoted.isEmpty()) promoteNextGuest(session, now);
        recomputeStatus(session, now);
        return promoted;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private org.springframework.beans.factory.ObjectProvider<com.example.desporto24.service.payment.OnlinePaymentService> onlinePayments;

    /** The oldest guest on the waiting list takes a freed place (no account needed). */
    private void promoteNextGuest(Session session, Instant now) {
        if (guestRequests == null) return;
        long active = participantRepository.countBySessionIdAndState(session.getId(), ParticipantState.ACTIVE);
        if (SessionCapacity.remainingPlaces(session, active) <= 0) return;
        guestRequests.findBySessionIdAndStatusOrderByCreatedAtAsc(session.getId(),
                        com.example.desporto24.model.session.SessionGuestRequest.State.PENDING)
                .stream().findFirst().ifPresent(guest -> {
                    guest.setStatus(com.example.desporto24.model.session.SessionGuestRequest.State.APPROVED);
                    guest.setReviewedAt(now);
                    // Paid in the app: the promoted guest pays within 15 minutes, like a new guest.
                    var payments = onlinePayments == null ? null : onlinePayments.getIfAvailable();
                    if (guest.getLinkedProfile() == null && payments != null && payments.guestsMustPayNow(session))
                        guest.setPayBy(now.plus(com.example.desporto24.service.payment.OnlinePaymentService.GUEST_PAY_WINDOW));
                    guestRequests.save(guest);
                    int external = session.getExternalConfirmedParticipants() == null ? 0
                            : session.getExternalConfirmedParticipants();
                    session.setExternalConfirmedParticipants(external + 1);
                });
    }

    private void recomputeStatus(Session session, Instant now) {
        int max = session.getMaxParticipants() == null ? 0 : session.getMaxParticipants();
        long active = participantRepository.countBySessionIdAndState(
                session.getId(), ParticipantState.ACTIVE);
        session.setStatus(max > 0 && SessionCapacity.remainingPlaces(session, active) == 0
                ? SessionStatus.FULL : SessionStatus.OPEN);
        session.setUpdatedAt(now);
        sessionRepository.save(session);
    }
}
