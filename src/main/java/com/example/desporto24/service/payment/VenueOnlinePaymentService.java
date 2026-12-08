package com.example.desporto24.service.payment;

import com.example.desporto24.model.Profile;
import com.example.desporto24.model.payment.VenueOnlinePayment;
import com.example.desporto24.model.payment.VenueStripeAccount;
import com.example.desporto24.model.venue.Venue;
import com.example.desporto24.model.venue.VenueBookingRequest;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.payment.VenueOnlinePaymentRepository;
import com.example.desporto24.repository.payment.VenueStripeAccountRepository;
import com.example.desporto24.repository.venue.VenueBookingRequestRepository;
import com.example.desporto24.repository.venue.VenuePaymentSetupRepository;
import com.example.desporto24.repository.venue.VenueRepository;
import com.example.desporto24.service.SessionPaymentService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Optional automatic payment of court bookings. The venue connects its own Stripe account; the player pays in
 * Jynlo (MB WAY or card), the money goes straight to the venue, Stripe's fee is taken from it and Jynlo charges
 * nothing. Access checks (who manages the venue) are done by the caller.
 */
@Service
public class VenueOnlinePaymentService {
    public record Status(boolean available, boolean connected, boolean chargesEnabled) {}

    private final StripeClient stripe;
    private final VenueStripeAccountRepository accounts;
    private final VenueOnlinePaymentRepository payments;
    private final VenueBookingRequestRepository bookings;
    private final VenuePaymentSetupRepository setups;
    private final VenueRepository venues;
    private final ProfileRepository profiles;
    private final String siteUrl;
    /** Tells the booking side that a court booking was paid (it confirms bookings that wait for payment). */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private org.springframework.context.ApplicationEventPublisher events;

    /** A court booking was paid in the app. */
    public record BookingPaid(Long bookingId) {}

    public VenueOnlinePaymentService(StripeClient stripe, VenueStripeAccountRepository accounts,
                                     VenueOnlinePaymentRepository payments, VenueBookingRequestRepository bookings,
                                     VenuePaymentSetupRepository setups, VenueRepository venues, ProfileRepository profiles,
                                     @Value("${desporto.public-site-url:https://jynlosports.com}") String siteUrl) {
        this.stripe = stripe;
        this.accounts = accounts;
        this.payments = payments;
        this.bookings = bookings;
        this.setups = setups;
        this.venues = venues;
        this.profiles = profiles;
        this.siteUrl = siteUrl.replaceAll("/+$", "");
    }

    @Transactional
    public Status status(Long venueId) {
        if (!stripe.enabled()) return new Status(false, false, false);
        VenueStripeAccount account = current(venueId).orElse(null);
        if (account == null) return new Status(true, false, false);
        if (!account.isChargesEnabled()) refresh(account);
        return new Status(true, true, account.isChargesEnabled());
    }

    /** Stripe's own sign-up page for the venue's account; the company's details and IBAN go to Stripe, not Jynlo. */
    @Transactional
    public OnlinePaymentService.Link onboarding(Long venueId, String username) {
        requireEnabled();
        Profile profile = profiles.findUserByUsernameIgnoreCase(username)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Conta não encontrada"));
        VenueStripeAccount account = accounts.findById(venueId).orElseGet(() -> {
            VenueStripeAccount fresh = new VenueStripeAccount();
            fresh.setVenueId(venueId);
            return fresh;
        });
        if (account.getStripeAccountId() == null || account.isLivemode() != stripe.live()) {
            // First time, or the account was made in the other mode (test vs live): make one for the current mode.
            account.setStripeAccountId(stripe.createAccount(profile.getEmail()));
            account.setLivemode(stripe.live());
            account.setChargesEnabled(false);
            account.setCreatedBy(profile.getUsername());
            account.setUpdatedAt(Instant.now());
            account = accounts.save(account);
        }
        String back = siteUrl + "/menu/venues/" + venueId + "/manage";
        return new OnlinePaymentService.Link(stripe.onboardingLink(account.getStripeAccountId(), back, back));
    }

    public boolean venueCanReceive(Long venueId) {
        if (!stripe.enabled() || venueId == null) return false;
        return current(venueId).map(VenueStripeAccount::isChargesEnabled).orElse(false);
    }

    /** Player: Stripe's payment page for a confirmed booking at a venue that takes payments in the app. */
    @Transactional
    public OnlinePaymentService.Link checkout(Long bookingId, String username) {
        requireEnabled();
        VenueBookingRequest booking = bookingId == null ? null : bookings.findById(bookingId).orElse(null);
        if (booking == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Reserva não encontrada");
        if (username == null || !booking.getRequesterUsername().equalsIgnoreCase(username)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Só quem fez a reserva a pode pagar.");
        }
        boolean awaitingPayment = booking.getStatus() == VenueBookingRequest.Status.PENDING && booking.getPayBy() != null;
        if (awaitingPayment && !booking.getPayBy().isAfter(Instant.now())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "O tempo para pagar acabou. Faz um novo pedido.");
        }
        if (!awaitingPayment && booking.getStatus() != VenueBookingRequest.Status.CONFIRMED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Só reservas confirmadas se pagam.");
        }
        if (booking.getPaidConfirmedAt() != null) throw new ResponseStatusException(HttpStatus.CONFLICT, "Esta reserva já está paga.");
        var setup = setups.findById(booking.getVenueId()).orElse(null);
        if (setup == null || !SessionPaymentService.ONLINE.equals(setup.getMethod())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Este recinto não recebe pagamentos na app.");
        }
        Integer cents = booking.getPriceCents();
        if (cents == null || cents < 50) throw new ResponseStatusException(HttpStatus.CONFLICT, "Esta reserva não tem preço definido. Paga no recinto.");
        VenueStripeAccount account = current(booking.getVenueId()).orElse(null);
        if (account == null || !account.isChargesEnabled()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "O recinto ainda não ativou os pagamentos na app. Paga no recinto.");
        }
        String venueName = venues.findById(booking.getVenueId()).map(Venue::getName).orElse("recinto");
        String back = siteUrl + "/menu/venue-bookings";
        Map<String, String> metadata = new LinkedHashMap<>();
        metadata.put("jynlo_booking_id", String.valueOf(booking.getId()));
        // A booking that waits for its payment closes the payment page when the slot is released (Stripe needs 30+ minutes).
        Instant expires = awaitingPayment ? max(booking.getPayBy(), Instant.now().plus(java.time.Duration.ofMinutes(31))) : null;
        StripeClient.CheckoutLink link = stripe.checkout(account.getStripeAccountId(), cents,
                "Reserva de campo em " + venueName, back + "?pagamento=ok", back + "?pagamento=cancelado", metadata, expires);
        VenueOnlinePayment row = new VenueOnlinePayment();
        row.setCheckoutSessionId(link.id());
        row.setBookingId(booking.getId());
        row.setStripeAccountId(account.getStripeAccountId());
        row.setAmountCents(cents);
        row.setStatus(VenueOnlinePayment.Status.PENDING);
        row.setCreatedAt(Instant.now());
        payments.save(row);
        return new OnlinePaymentService.Link(link.url());
    }

    /** Webhook: true when the checkout belonged to a booking (paid or already handled). */
    boolean markPaid(String checkoutSessionId, String stripeAccount) { return markPaid(checkoutSessionId, stripeAccount, null); }

    boolean markPaid(String checkoutSessionId, String stripeAccount, String paymentIntentId) {
        VenueOnlinePayment row = payments.findById(checkoutSessionId).orElse(null);
        if (row == null) return false;
        if (row.getStatus() == VenueOnlinePayment.Status.PAID) return true;
        if (stripeAccount != null && !stripeAccount.equals(row.getStripeAccountId())) return true;
        Instant now = Instant.now();
        row.setStatus(VenueOnlinePayment.Status.PAID);
        row.setPaidAt(now);
        if (paymentIntentId != null && !paymentIntentId.isBlank()) row.setPaymentIntentId(paymentIntentId);
        payments.save(row);
        bookings.findById(row.getBookingId()).ifPresent(b -> {
            if (b.getPaidClaimedAt() == null) b.setPaidClaimedAt(now);
            if (b.getPaidConfirmedAt() == null) b.setPaidConfirmedAt(now);
            bookings.save(b);
        });
        if (events != null) events.publishEvent(new BookingPaid(row.getBookingId()));
        return true;
    }

    private static Instant max(Instant a, Instant b) { return a.isAfter(b) ? a : b; }

    /** True when the PaymentIntent belongs to a court booking (handled here), false to let games try. */
    boolean markRefunded(String paymentIntentId, String stripeAccount) {
        VenueOnlinePayment row = payments.findFirstByPaymentIntentId(paymentIntentId).orElse(null);
        if (row == null) return false;
        if (row.getStatus() == VenueOnlinePayment.Status.REFUNDED) return true;
        if (stripeAccount != null && !stripeAccount.equals(row.getStripeAccountId())) return true;
        row.setStatus(VenueOnlinePayment.Status.REFUNDED);
        row.setRefundedAt(Instant.now());
        payments.save(row);
        bookings.findById(row.getBookingId()).ifPresent(b -> {
            b.setPaidClaimedAt(null);
            b.setPaidConfirmedAt(null);
            bookings.save(b);
        });
        return true;
    }

    /**
     * Gives back what was paid in the app for a court booking. Called when the venue declines it, and by the
     * venue's managers from the booking (the caller checks who may do it). Returns how many payments went back.
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public int refundBooking(Long bookingId) {
        if (!stripe.enabled()) return 0;
        int refunded = 0;
        for (VenueOnlinePayment row : payments.findByBookingIdAndStatus(bookingId, VenueOnlinePayment.Status.PAID)) {
            if (row.getPaymentIntentId() == null || row.getPaymentIntentId().isBlank()) continue;
            stripe.refund(row.getStripeAccountId(), row.getPaymentIntentId(), "jynlo-refund-" + row.getCheckoutSessionId());
            row.setStatus(VenueOnlinePayment.Status.REFUNDED);
            row.setRefundedAt(Instant.now());
            payments.save(row);
            refunded++;
        }
        if (refunded > 0) bookings.findById(bookingId).ifPresent(b -> {
            b.setPaidClaimedAt(null);
            b.setPaidConfirmedAt(null);
            bookings.save(b);
        });
        return refunded;
    }

    void accountUpdated(String stripeAccountId, boolean chargesEnabled) {
        accounts.findByStripeAccountId(stripeAccountId).ifPresent(a -> {
            a.setChargesEnabled(chargesEnabled);
            a.setUpdatedAt(Instant.now());
            accounts.save(a);
        });
    }

    /** The venue's account for the current mode; a test account does not count once live keys are in use. */
    private java.util.Optional<VenueStripeAccount> current(Long venueId) {
        return accounts.findById(venueId).filter(a -> a.isLivemode() == stripe.live());
    }

    private void refresh(VenueStripeAccount account) {
        try {
            boolean enabled = stripe.chargesEnabled(account.getStripeAccountId());
            if (enabled != account.isChargesEnabled()) {
                account.setChargesEnabled(enabled);
                account.setUpdatedAt(Instant.now());
                accounts.save(account);
            }
        } catch (ResponseStatusException ignored) {
            // Keep the last known state if Stripe cannot be reached.
        }
    }

    private void requireEnabled() {
        if (!stripe.enabled()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Os pagamentos na app ainda não estão ativos.");
    }
}
