package com.example.desporto24.controllers;

import com.example.desporto24.service.VenueBookingService;
import com.example.desporto24.service.VenueBookingService.*;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** Jynlo court bookings: claim a venue, publish courts and hours, request and answer bookings. */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class VenueBookingController {
    private final VenueBookingService service;
    private final com.example.desporto24.service.payment.VenueOnlinePaymentService onlinePayments;
    private final com.example.desporto24.service.VenueClaimVerificationService verification;
    private final com.example.desporto24.service.VenueStatsService stats;

    public record ClaimRequest(String roleDescription, String contactPhone, String fullName, String roleType, String certidaoCode, Long companyId) {}
    public record CodeBody(String code) {}
    public record BookingRequestBody(Long courtId, String startAt, Long sessionId, String note) {}
    public record DecisionBody(String note) {}
    public record PaymentSetupBody(String method, String phone) {}
    public record PaidBody(Boolean paid) {}
    public record LinkSessionBody(Long sessionId) {}
    public record BlockBody(String reason) {}

    // Public reads (listed in SecurityConstant.PUBLIC_GET_URLS).
    @GetMapping("/venues/{id}/booking-offer")
    public Offer offer(@PathVariable Long id) {
        return service.offer(id);
    }

    @GetMapping("/venues/{id}/booking-slots")
    public DaySlots slots(@PathVariable Long id, @RequestParam(required = false) String date) {
        return service.slots(id, date);
    }

    @GetMapping("/venue-bookings/search")
    public List<VenueBookingService.VenueAvailability> search(@RequestParam(required = false) String date,
                                                             @RequestParam(required = false) String sport,
                                                             @RequestParam(required = false) String place,
                                                             @RequestParam(required = false) String from,
                                                             @RequestParam(required = false) String to) {
        return service.search(date, sport, place, from, to);
    }

    @GetMapping("/venue-bookings/accepting")
    public List<Long> accepting() {
        return service.venuesAcceptingBookings();
    }

    // Signed-in.
    @GetMapping("/venues/{id}/management/stats")
    public com.example.desporto24.service.VenueStatsService.VenueStats stats(@PathVariable Long id,
            @RequestParam(required = false) Integer days, @RequestParam(required = false) Long courtId,
            Authentication auth) {
        return stats.stats(id, auth.getName(), days, courtId);
    }

    @GetMapping("/venues/{id}/management")
    public ManagementStatus status(@PathVariable Long id, Authentication auth) {
        return service.status(id, auth.getName());
    }

    public record PauseBody(Boolean paused) {}

    @PutMapping("/venues/{id}/management/pause")
    public ManagementStatus pause(@PathVariable Long id, @RequestBody(required = false) PauseBody body, Authentication auth) {
        return service.pause(id, auth.getName(), body == null || !Boolean.FALSE.equals(body.paused()));
    }

    @DeleteMapping("/venues/{id}/management")
    public void leave(@PathVariable Long id, Authentication auth) {
        service.leave(id, auth.getName());
    }

    public record TeamDecision(Boolean approve, String note) {}
    public record TeamAdd(String username) {}

    @GetMapping("/venues/{id}/management/team")
    public VenueBookingService.Team team(@PathVariable Long id, Authentication auth) {
        return service.team(id, auth.getName());
    }

    @PostMapping("/venues/{id}/management/team/claims/{claimId}")
    public VenueBookingService.Team decideTeamClaim(@PathVariable Long id, @PathVariable Long claimId,
                                                    @RequestBody TeamDecision body, Authentication auth) {
        return service.decideTeamClaim(id, claimId, auth.getName(), body != null && Boolean.TRUE.equals(body.approve()),
                body == null ? null : body.note());
    }

    @PostMapping("/venues/{id}/management/team")
    public VenueBookingService.Team addTeamMember(@PathVariable Long id, @RequestBody TeamAdd body, Authentication auth) {
        return service.addTeamMember(id, auth.getName(), body == null ? null : body.username());
    }

    @DeleteMapping("/venues/{id}/management/team/{username}")
    public VenueBookingService.Team removeTeamMember(@PathVariable Long id, @PathVariable String username, Authentication auth) {
        return service.removeTeamMember(id, auth.getName(), username);
    }

    @PostMapping("/venues/{id}/claims")
    public ClaimView claim(@PathVariable Long id, @RequestBody ClaimRequest body, Authentication auth) {
        return service.claim(id, auth.getName(), body == null ? null : body.roleDescription(),
                body == null ? null : body.contactPhone(), body == null ? null : body.fullName(),
                body == null ? null : body.roleType(), body == null ? null : body.certidaoCode(),
                body == null ? null : body.companyId());
    }

    @GetMapping("/venues/{id}/claims/verification")
    public com.example.desporto24.service.VenueClaimVerificationService.MyVerification claimVerification(@PathVariable Long id, Authentication auth) {
        return verification.status(id, auth.getName());
    }

    @PostMapping("/venues/{id}/claims/verification")
    public com.example.desporto24.service.VenueClaimVerificationService.MyVerification verifyClaim(@PathVariable Long id, @RequestBody CodeBody body, Authentication auth) {
        return verification.verify(id, auth.getName(), body == null ? null : body.code());
    }

    @PostMapping("/venues/{id}/claims/verification/resend")
    public com.example.desporto24.service.VenueClaimVerificationService.MyVerification resendClaimCode(@PathVariable Long id, Authentication auth) {
        return verification.resend(id, auth.getName());
    }

    @GetMapping("/venues/{id}/management/offer")
    public Offer managerOffer(@PathVariable Long id, Authentication auth) {
        return service.managerOffer(id, auth.getName());
    }

    @PutMapping("/venues/{id}/management/courts")
    public Offer saveCourts(@PathVariable Long id, @RequestBody List<CourtInput> body, Authentication auth) {
        return service.saveCourts(id, auth.getName(), body);
    }

    @PutMapping("/venues/{id}/management/hours")
    public Offer saveHours(@PathVariable Long id, @RequestBody List<HoursInput> body, Authentication auth) {
        return service.saveHours(id, auth.getName(), body);
    }

    @PutMapping("/venues/{id}/management/payment")
    public Offer savePayment(@PathVariable Long id, @RequestBody(required = false) PaymentSetupBody body, Authentication auth) {
        return service.savePayment(id, auth.getName(), body == null ? null : body.method(), body == null ? null : body.phone());
    }

    /** Automatic payments: is the venue's own Stripe account connected and able to receive? */
    @GetMapping("/venues/{id}/management/online-payments")
    public com.example.desporto24.service.payment.VenueOnlinePaymentService.Status onlineStatus(@PathVariable Long id, Authentication auth) {
        service.requireSetupAccess(id, auth.getName());
        return onlinePayments.status(id);
    }

    /** Only a real manager opens the venue's Stripe sign-up (an admin cannot sign a company up). */
    @PostMapping("/venues/{id}/management/online-payments/onboarding")
    public com.example.desporto24.service.payment.OnlinePaymentService.Link onlineOnboarding(@PathVariable Long id, Authentication auth) {
        service.requireManager(id, auth.getName());
        return onlinePayments.onboarding(id, auth.getName());
    }

    @PostMapping("/venue-bookings/{id}/checkout")
    public com.example.desporto24.service.payment.OnlinePaymentService.Link checkout(@PathVariable Long id, Authentication auth) {
        return onlinePayments.checkout(id, auth.getName());
    }

    @PostMapping("/venue-bookings/{id}/block-requester")
    public BlockView blockRequester(@PathVariable Long id, @RequestBody(required = false) BlockBody body, Authentication auth) {
        return service.blockRequester(id, auth.getName(), body == null ? null : body.reason());
    }

    @GetMapping("/venues/{id}/management/blocked")
    public List<BlockView> blocked(@PathVariable Long id, Authentication auth) {
        return service.blocked(id, auth.getName());
    }

    @DeleteMapping("/venues/{id}/management/blocked/{blockId}")
    public List<BlockView> unblock(@PathVariable Long id, @PathVariable Long blockId, Authentication auth) {
        return service.unblock(id, blockId, auth.getName());
    }

    @PostMapping("/venue-bookings/{id}/paid")
    public BookingView markPaid(@PathVariable Long id, @RequestBody(required = false) PaidBody body, Authentication auth) {
        return service.markPaid(id, auth.getName(), body == null || body.paid() == null || body.paid());
    }

    /** Venue managers: refund what was paid in the app for this booking. */
    @PostMapping("/venue-bookings/{id}/refund")
    public BookingView refund(@PathVariable Long id, Authentication auth) {
        return service.refund(id, auth.getName());
    }

    @PostMapping("/venue-bookings/{id}/payment-received")
    public BookingView confirmPaid(@PathVariable Long id, @RequestBody(required = false) PaidBody body, Authentication auth) {
        return service.confirmPaid(id, auth.getName(), body == null || body.paid() == null || body.paid());
    }

    @GetMapping("/venues/{id}/management/requests")
    public List<BookingView> venueRequests(@PathVariable Long id, Authentication auth) {
        return service.venueRequests(id, auth.getName());
    }

    @PostMapping("/venues/{id}/booking-requests")
    public BookingView request(@PathVariable Long id, @RequestBody BookingRequestBody body, Authentication auth) {
        if (body == null) return service.request(id, auth.getName(), null, null, null, null);
        return service.request(id, auth.getName(), body.courtId(), body.startAt(), body.sessionId(), body.note());
    }

    @GetMapping("/venue-bookings/mine")
    public List<BookingView> mine(Authentication auth) {
        return service.mine(auth.getName());
    }

    @GetMapping("/venue-bookings/managed")
    public List<ManagedVenue> managed(Authentication auth) {
        return service.managedVenues(auth.getName());
    }

    @PostMapping("/venue-bookings/{id}/session")
    public BookingView linkSession(@PathVariable Long id, @RequestBody LinkSessionBody body, Authentication auth) {
        return service.linkSession(id, auth.getName(), body == null ? null : body.sessionId());
    }

    @PostMapping("/venue-bookings/{id}/cancel")
    public BookingView cancel(@PathVariable Long id, Authentication auth) {
        return service.cancel(id, auth.getName());
    }

    public record VenueCancelBody(String reason, Boolean refund) {}

    @PostMapping("/venue-bookings/{id}/venue-cancel")
    public BookingView cancelByVenue(@PathVariable Long id, @RequestBody(required = false) VenueCancelBody body, Authentication auth) {
        return service.cancelByVenue(id, auth.getName(), body == null ? null : body.reason(),
                body != null && Boolean.TRUE.equals(body.refund()));
    }

    @PutMapping("/venues/{id}/management/cancellation")
    public Offer saveCancellation(@PathVariable Long id, @RequestBody(required = false) CancellationInput body, Authentication auth) {
        return service.saveCancellation(id, auth.getName(), body);
    }

    @PostMapping("/venue-bookings/{id}/confirm")
    public BookingView confirm(@PathVariable Long id, @RequestBody(required = false) DecisionBody body, Authentication auth) {
        return service.decide(id, auth.getName(), true, body == null ? null : body.note());
    }

    @PostMapping("/venue-bookings/{id}/decline")
    public BookingView decline(@PathVariable Long id, @RequestBody(required = false) DecisionBody body, Authentication auth) {
        return service.decide(id, auth.getName(), false, body == null ? null : body.note());
    }
}
