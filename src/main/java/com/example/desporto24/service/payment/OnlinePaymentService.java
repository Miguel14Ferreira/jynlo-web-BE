package com.example.desporto24.service.payment;

import com.example.desporto24.enumeration.ParticipantState;
import com.example.desporto24.model.Profile;
import com.example.desporto24.model.Session;
import com.example.desporto24.model.payment.SessionOnlinePayment;
import com.example.desporto24.model.payment.StripeConnectedAccount;
import com.example.desporto24.model.session.SessionParticipant;
import com.example.desporto24.model.session.SessionParticipantPayment;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.SessionRepository;
import com.example.desporto24.repository.payment.SessionOnlinePaymentRepository;
import com.example.desporto24.repository.payment.StripeConnectedAccountRepository;
import com.example.desporto24.repository.session.SessionParticipantPaymentRepository;
import com.example.desporto24.repository.session.SessionParticipantRepository;
import com.example.desporto24.repository.session.SessionPaymentSetupRepository;
import com.example.desporto24.service.SessionPaymentService;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Paying a game inside Jynlo (MB WAY or card) so it is marked paid on its own, with no "Já paguei" and no
 * organiser confirmation. The money goes straight to the organiser's own Stripe account.
 */
@Service
public class OnlinePaymentService {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(OnlinePaymentService.class);
    public record Status(boolean available, boolean connected, boolean chargesEnabled) {}
    public record Link(String url) {}

    private final StripeClient stripe;
    private final StripeConnectedAccountRepository accounts;
    private final SessionOnlinePaymentRepository onlinePayments;
    private final SessionRepository sessions;
    private final SessionParticipantRepository participants;
    private final SessionParticipantPaymentRepository participantPayments;
    private final SessionPaymentSetupRepository setups;
    private final ProfileRepository profiles;
    private final VenueOnlinePaymentService venuePayments;
    private final String siteUrl;
    /** Optional so older tests can build the service: guests (no account) paying in the app. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.repository.session.SessionGuestRequestRepository guestRequests;
    /** Tournament entry fees share the same webhook. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private TournamentOnlinePaymentService tournamentPayments;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    @org.springframework.context.annotation.Lazy
    private com.example.desporto24.service.SessionPaymentService sessionPayments;
    /** «Jogo por conta da Jynlo» (every N games paid in the app). */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private org.springframework.beans.factory.ObjectProvider<FreeGameRewardService> freeGames;

    public OnlinePaymentService(StripeClient stripe, StripeConnectedAccountRepository accounts,
                                SessionOnlinePaymentRepository onlinePayments, SessionRepository sessions,
                                SessionParticipantRepository participants,
                                SessionParticipantPaymentRepository participantPayments,
                                SessionPaymentSetupRepository setups, ProfileRepository profiles,
                                VenueOnlinePaymentService venuePayments,
                                @Value("${desporto.public-site-url:https://jynlosports.com}") String siteUrl) {
        this.stripe = stripe;
        this.accounts = accounts;
        this.onlinePayments = onlinePayments;
        this.sessions = sessions;
        this.participants = participants;
        this.participantPayments = participantPayments;
        this.setups = setups;
        this.profiles = profiles;
        this.venuePayments = venuePayments;
        this.siteUrl = siteUrl.replaceAll("/+$", "");
    }

    @Transactional
    public Status status(String username) {
        if (!stripe.enabled()) return new Status(false, false, false);
        StripeConnectedAccount account = current(username).orElse(null);
        if (account == null) return new Status(true, false, false);
        if (!account.isChargesEnabled()) refresh(account);
        return new Status(true, true, account.isChargesEnabled());
    }

    /** Stripe's own sign-up page for the organiser's account (identity and IBAN are given to Stripe, not Jynlo). */
    @Transactional
    public Link onboarding(String username, String returnPath) {
        requireEnabled();
        Profile profile = profiles.findUserByUsername(username)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Conta não encontrada"));
        StripeConnectedAccount account = accounts.findByUsernameIgnoreCase(username).orElseGet(() -> {
            StripeConnectedAccount fresh = new StripeConnectedAccount();
            fresh.setUsername(profile.getUsername());
            return fresh;
        });
        if (account.getStripeAccountId() == null || account.isLivemode() != stripe.live()) {
            // First time, or the account was made in the other mode (test vs live): make one for the current mode.
            account.setStripeAccountId(stripe.createAccount(profile.getEmail()));
            account.setLivemode(stripe.live());
            account.setChargesEnabled(false);
            account.setUpdatedAt(Instant.now());
            account = accounts.save(account);
        }
        String back = siteUrl + safePath(returnPath);
        return new Link(stripe.onboardingLink(account.getStripeAccountId(), back, back));
    }

    /** Player: opens Stripe's payment page (MB WAY or card) for their place in the game. */
    @Transactional
    public Link checkout(Long sessionId, String username) {
        return checkout(sessionId, username, null);
    }

    /** Same, coming back to {@code returnPath} (e.g. the next game they wanted to join) when given. */
    @Transactional
    public Link checkout(Long sessionId, String username, String returnPath) {
        requireEnabled();
        Session session = sessions.findById(sessionId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Sessão não encontrada"));
        var setup = setups.findById(sessionId).orElse(null);
        if (setup == null || !SessionPaymentService.ONLINE.equals(setup.getMethod())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Este jogo não recebe pagamentos na app.");
        }
        int cents = cents(session.getPriceAmount());
        if (cents < 50) throw new ResponseStatusException(HttpStatus.CONFLICT, "Este jogo não tem preço definido.");
        if (!SessionPaymentService.payOpen(session, Instant.now())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "O pagamento na app abre quando o jogo começar.");
        }
        Profile actor = profiles.findUserByUsername(username)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Conta não encontrada"));
        SessionParticipant mine = participants
                .findBySessionIdAndProfileIdAndState(sessionId, actor.getId(), ParticipantState.ACTIVE)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Só os jogadores inscritos podem pagar."));
        if (!SessionPaymentService.played(mine)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Ficaste marcado como ausente neste jogo: não tens nada a pagar.");
        }
        if (participantPayments.findById(mine.getId()).map(SessionParticipantPayment::getConfirmedAt).orElse(null) != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Já pagaste este jogo.");
        }
        Profile organiser = session.getProfile();
        StripeConnectedAccount account = organiser == null ? null
                : current(organiser.getUsername()).orElse(null);
        if (account == null || !account.isChargesEnabled()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "O organizador ainda não ativou os pagamentos na app.");
        }
        String back = siteUrl + (returnPath == null ? "/menu/events/" + sessionId : safePath(returnPath));
        FreeGameRewardService rewards = freeGames == null ? null : freeGames.getIfAvailable();
        if (rewards != null && rewards.coverIfAvailable(actor.getId(), sessionId, mine.getId(), organiser.getId(), cents)) {
            if (sessionPayments != null) {
                sessionPayments.notifyIfAllPaid(sessionId);
                sessionPayments.notifyFreeGameUsed(organiser, actor, sessionId, cents);
            }
            return new Link(back + (back.contains("?") ? "&" : "?") + "pagamento=jynlo");
        }
        Map<String, String> metadata = new LinkedHashMap<>();
        metadata.put("jynlo_session_id", String.valueOf(sessionId));
        metadata.put("jynlo_participant_id", String.valueOf(mine.getId()));
        StripeClient.CheckoutLink link = stripe.checkout(account.getStripeAccountId(), cents,
                "Jogo de " + sport(session) + " na Jynlo", back + (back.contains("?") ? "&" : "?") + "pagamento=ok",
                back + (back.contains("?") ? "&" : "?") + "pagamento=cancelado", metadata);
        SessionOnlinePayment row = new SessionOnlinePayment();
        row.setCheckoutSessionId(link.id());
        row.setSessionId(sessionId);
        row.setParticipantId(mine.getId());
        row.setStripeAccountId(account.getStripeAccountId());
        row.setAmountCents(cents);
        row.setStatus(SessionOnlinePayment.Status.PENDING);
        row.setCreatedAt(Instant.now());
        onlinePayments.save(row);
        return new Link(link.url());
    }

    /**
     * A guest (no account) pays their place in the app. The caller has already proven who they are with their
     * private receipt; returnPath brings them back to their invitation page.
     */
    @Transactional
    public Link checkoutForGuest(Long sessionId, Long guestRequestId, boolean alreadyPaid, String returnPath) {
        requireEnabled();
        if (alreadyPaid) throw new ResponseStatusException(HttpStatus.CONFLICT, "Já pagaste este jogo.");
        Session session = sessions.findById(sessionId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Sessão não encontrada"));
        var setup = setups.findById(sessionId).orElse(null);
        if (setup == null || !SessionPaymentService.ONLINE.equals(setup.getMethod())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Este jogo não recebe pagamentos na app.");
        }
        int cents = cents(session.getPriceAmount());
        if (cents < 50) throw new ResponseStatusException(HttpStatus.CONFLICT, "Este jogo não tem preço definido.");
        // Guests without an account may pay before the game: nothing can remind them afterwards.
        // If they do not play, the organiser refunds them.
        if (session.getStatus() == com.example.desporto24.enumeration.SessionStatus.CANCELLED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Este jogo foi cancelado.");
        }
        Profile organiser = session.getProfile();
        StripeConnectedAccount account = organiser == null ? null
                : current(organiser.getUsername()).orElse(null);
        if (account == null || !account.isChargesEnabled()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "O organizador ainda não ativou os pagamentos na app.");
        }
        String back = siteUrl + safePath(returnPath);
        String sep = back.contains("?") ? "&" : "?";
        Map<String, String> metadata = new LinkedHashMap<>();
        metadata.put("jynlo_session_id", String.valueOf(sessionId));
        metadata.put("jynlo_guest_request_id", String.valueOf(guestRequestId));
        StripeClient.CheckoutLink link = stripe.checkout(account.getStripeAccountId(), cents,
                "Jogo de " + sport(session) + " na Jynlo", back + sep + "pagamento=ok", back + sep + "pagamento=cancelado", metadata);
        SessionOnlinePayment row = new SessionOnlinePayment();
        row.setCheckoutSessionId(link.id());
        row.setSessionId(sessionId);
        row.setGuestRequestId(guestRequestId);
        row.setStripeAccountId(account.getStripeAccountId());
        row.setAmountCents(cents);
        row.setStatus(SessionOnlinePayment.Status.PENDING);
        row.setCreatedAt(Instant.now());
        onlinePayments.save(row);
        return new Link(link.url());
    }

    /** Stripe → Jynlo. Marks the place paid as soon as Stripe says the money arrived. Idempotent. */
    @Transactional
    public void handleWebhook(String payload, String signature) {
        JsonNode event = stripe.verifiedEvent(payload, signature);
        String type = event.path("type").asText();
        JsonNode object = event.path("data").path("object");
        switch (type) {
            case "checkout.session.completed", "checkout.session.async_payment_succeeded" -> {
                if (!"paid".equals(object.path("payment_status").asText())) return;
                String checkoutId = object.path("id").asText();
                String account = event.path("account").asText(null);
                String intent = object.path("payment_intent").asText(null);
                if (venuePayments.markPaid(checkoutId, account, intent)) return;
                if (tournamentPayments != null && tournamentPayments.markPaid(checkoutId, account, intent)) return;
                markPaid(checkoutId, account, intent);
            }
            // A refund made in Stripe itself (dashboard) is reflected here too, but only when fully refunded.
            case "charge.refunded" -> {
                if (!object.path("refunded").asBoolean(false)) return;
                String intent = object.path("payment_intent").asText(null);
                String account = event.path("account").asText(null);
                if (intent == null || intent.isBlank()) return;
                if (venuePayments.markRefunded(intent, account)) return;
                if (tournamentPayments != null && tournamentPayments.markRefunded(intent, account)) return;
                markRefunded(intent, account);
            }
            case "account.updated" -> {
                boolean enabled = object.path("charges_enabled").asBoolean(false);
                accounts.findByStripeAccountId(object.path("id").asText()).ifPresent(a -> {
                    a.setChargesEnabled(enabled);
                    a.setUpdatedAt(Instant.now());
                    accounts.save(a);
                });
                venuePayments.accountUpdated(object.path("id").asText(), enabled);
            }
            default -> { /* not used */ }
        }
    }

    void markPaid(String checkoutSessionId, String stripeAccount) { markPaid(checkoutSessionId, stripeAccount, null); }

    void markPaid(String checkoutSessionId, String stripeAccount, String paymentIntentId) {
        SessionOnlinePayment row = onlinePayments.findById(checkoutSessionId).orElse(null);
        if (row == null || row.getStatus() == SessionOnlinePayment.Status.PAID) return;
        // The event must come from the same organiser account the payment was created on.
        if (stripeAccount != null && !stripeAccount.equals(row.getStripeAccountId())) return;
        Instant now = Instant.now();
        row.setStatus(SessionOnlinePayment.Status.PAID);
        row.setPaidAt(now);
        if (paymentIntentId != null && !paymentIntentId.isBlank()) row.setPaymentIntentId(paymentIntentId);
        onlinePayments.save(row);
        if (row.getGuestRequestId() != null) {
            // The place was already freed (did not pay in time, or cancelled): give the money back.
            var guest = guestRequests == null ? null : guestRequests.findById(row.getGuestRequestId()).orElse(null);
            if (guest != null && guest.getStatus() == com.example.desporto24.model.session.SessionGuestRequest.State.CANCELLED) {
                try { refund(row); } catch (RuntimeException e) {
                    log.warn("Refund of {} for a released guest place failed: {}", row.getCheckoutSessionId(), e.getMessage());
                }
                return;
            }
            markGuest(row.getGuestRequestId(), now);
            if (sessionPayments != null) sessionPayments.notifyIfAllPaid(row.getSessionId());
            return;
        }
        SessionParticipantPayment payment = participantPayments.findById(row.getParticipantId()).orElseGet(() -> {
            SessionParticipantPayment fresh = new SessionParticipantPayment();
            fresh.setParticipantId(row.getParticipantId());
            return fresh;
        });
        if (payment.getClaimedAt() == null) payment.setClaimedAt(now);
        if (payment.getConfirmedAt() == null) payment.setConfirmedAt(now);
        participantPayments.save(payment);
        if (sessionPayments != null) sessionPayments.notifyIfAllPaid(row.getSessionId());
        announceFreeGameIfEarned(row);
    }

    private void announceFreeGameIfEarned(SessionOnlinePayment row) {
        try {
            FreeGameRewardService rewards = freeGames == null ? null : freeGames.getIfAvailable();
            if (rewards == null || sessionPayments == null || row.getParticipantId() == null) return;
            SessionParticipant p = participants.findById(row.getParticipantId()).orElse(null);
            if (p == null || p.getProfile() == null) return;
            if (rewards.justEarned(p.getProfile().getId())) sessionPayments.notifyFreeGameEarned(p.getProfile(), row.getSessionId());
        } catch (RuntimeException ignored) { /* the payment itself is recorded */ }
    }

    /**
     * Organiser: gives back one player's in-app payment (they left, or the organiser agreed). The player's
     * place is marked unpaid again. Payments made by MB WAY to the organiser's phone or in person are not
     * touched: those are settled between people.
     */
    @Transactional
    public int refundPlayer(Long sessionId, String playerUsername, String username) {
        if (playerUsername != null && playerUsername.startsWith("guest:")) {
            long guestId;
            try { guestId = Long.parseLong(playerUsername.substring(6)); }
            catch (NumberFormatException e) { throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Jogador não encontrado"); }
            return refundGuest(sessionId, guestId, username);
        }
        Profile player = profiles.findUserByUsername(playerUsername)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Jogador não encontrado"));
        SessionParticipant participant = participants.findBySessionIdAndProfileId(sessionId, player.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Este jogador não está neste jogo."));
        return refundParticipant(sessionId, participant.getId(), username);
    }

    @Transactional
    public int refundParticipant(Long sessionId, Long participantId, String username) {
        Session session = sessions.findById(sessionId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Sessão não encontrada"));
        if (session.getProfile() == null || username == null
                || !session.getProfile().getUsername().equalsIgnoreCase(username)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Só o organizador pode devolver pagamentos.");
        }
        int refunded = 0;
        for (SessionOnlinePayment row : onlinePayments.findByParticipantIdAndStatus(participantId, SessionOnlinePayment.Status.PAID)) {
            if (!sessionId.equals(row.getSessionId())) continue;
            refund(row);
            refunded++;
        }
        if (refunded == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "Este jogador não pagou na app.");
        participantPayments.findById(participantId).ifPresent(p -> {
            p.setClaimedAt(null);
            p.setConfirmedAt(null);
            participantPayments.save(p);
        });
        return refunded;
    }

    @Transactional
    public int refundGuest(Long sessionId, Long guestRequestId, String username) {
        Session session = sessions.findById(sessionId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Sessão não encontrada"));
        if (session.getProfile() == null || username == null
                || !session.getProfile().getUsername().equalsIgnoreCase(username)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Só o organizador pode devolver pagamentos.");
        }
        int refunded = 0;
        for (SessionOnlinePayment row : onlinePayments.findByGuestRequestIdAndStatus(guestRequestId, SessionOnlinePayment.Status.PAID)) {
            if (!sessionId.equals(row.getSessionId())) continue;
            refund(row);
            refunded++;
        }
        if (refunded == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "Este jogador não pagou na app.");
        markGuest(guestRequestId, null);
        return refunded;
    }

    /**
     * The game was cancelled: every in-app payment goes back to the players. Best effort and after the
     * cancellation is saved, so Stripe being slow or down never blocks cancelling; anything that fails stays
     * paid and the organiser can refund it from the payments list.
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public int refundCancelledSession(Long sessionId) {
        if (!stripe.enabled()) return 0;
        int refunded = 0, failed = 0;
        for (SessionOnlinePayment row : onlinePayments.findBySessionIdAndStatus(sessionId, SessionOnlinePayment.Status.PAID)) {
            try {
                refund(row);
                refunded++;
                if (sessionPayments != null && row.getParticipantId() != null)
                    sessionPayments.notifyRefunded(sessionId, row.getParticipantId(), row.getAmountCents());
            } catch (RuntimeException e) {
                failed++;
                log.warn("Refund of {} for cancelled session {} failed: {}", row.getCheckoutSessionId(), sessionId, e.getMessage());
            }
        }
        if (failed > 0 && sessionPayments != null) sessionPayments.notifyRefundsFailed(sessionId, failed);
        return refunded;
    }

    private void refund(SessionOnlinePayment row) {
        if (row.getPaymentIntentId() == null || row.getPaymentIntentId().isBlank()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Este pagamento tem de ser devolvido no painel do Stripe.");
        }
        stripe.refund(row.getStripeAccountId(), row.getPaymentIntentId(), "jynlo-refund-" + row.getCheckoutSessionId());
        row.setStatus(SessionOnlinePayment.Status.REFUNDED);
        row.setRefundedAt(Instant.now());
        onlinePayments.save(row);
    }

    private void markGuest(Long guestRequestId, Instant paidAt) {
        if (guestRequests == null) return;
        guestRequests.findById(guestRequestId).ifPresent(g -> {
            g.setPaidConfirmedAt(paidAt);
            guestRequests.save(g);
        });
    }

    void markRefunded(String paymentIntentId, String stripeAccount) {
        onlinePayments.findFirstByPaymentIntentId(paymentIntentId).ifPresent(row -> {
            if (row.getStatus() == SessionOnlinePayment.Status.REFUNDED) return;
            if (stripeAccount != null && !stripeAccount.equals(row.getStripeAccountId())) return;
            row.setStatus(SessionOnlinePayment.Status.REFUNDED);
            row.setRefundedAt(Instant.now());
            onlinePayments.save(row);
            if (row.getGuestRequestId() != null) { markGuest(row.getGuestRequestId(), null); return; }
            participantPayments.findById(row.getParticipantId()).ifPresent(p -> {
                p.setClaimedAt(null);
                p.setConfirmedAt(null);
                participantPayments.save(p);
            });
        });
    }

    /** Ids of the players whose place was paid inside the app (so the organiser can refund them). */
    @Transactional(readOnly = true)
    public java.util.Set<Long> paidOnline(Long sessionId) {
        java.util.Set<Long> ids = new java.util.HashSet<>();
        for (SessionOnlinePayment row : onlinePayments.findBySessionIdAndStatus(sessionId, SessionOnlinePayment.Status.PAID)) {
            if (row.getParticipantId() != null) ids.add(row.getParticipantId());
        }
        return ids;
    }

    /** Guest request ids whose place was paid inside the app. */
    @Transactional(readOnly = true)
    public java.util.Set<Long> guestsPaidOnline(Long sessionId) {
        java.util.Set<Long> ids = new java.util.HashSet<>();
        for (SessionOnlinePayment row : onlinePayments.findBySessionIdAndStatus(sessionId, SessionOnlinePayment.Status.PAID)) {
            if (row.getGuestRequestId() != null) ids.add(row.getGuestRequestId());
        }
        return ids;
    }

    public boolean organiserCanReceive(String username) {
        if (!stripe.enabled() || username == null) return false;
        return current(username).map(StripeConnectedAccount::isChargesEnabled).orElse(false);
    }

    /** The organiser's account for the current mode; a test account does not count once live keys are in use. */
    private java.util.Optional<StripeConnectedAccount> current(String username) {
        return accounts.findByUsernameIgnoreCase(username).filter(a -> a.isLivemode() == stripe.live());
    }

    private void refresh(StripeConnectedAccount account) {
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

    /** Minutes a guest without an account has to pay their place in a game paid in the app. */
    public static final java.time.Duration GUEST_PAY_WINDOW = java.time.Duration.ofMinutes(15);

    /**
     * A guest without an account can pay this game in the app right now: in-app payments on, the
     * game is paid in the app, has a price, and the organiser's Stripe account takes payments.
     * Only then is paying straight away required (otherwise they could not, and would lose the place).
     */
    @Transactional(readOnly = true)
    public boolean guestsMustPayNow(Session session) {
        try {
            if (session == null || session.getId() == null || !stripe.enabled()) return false;
            var setup = setups.findById(session.getId()).orElse(null);
            if (setup == null || !SessionPaymentService.ONLINE.equals(setup.getMethod())) return false;
            if (cents(session.getPriceAmount()) < 50) return false;
            Profile organiser = session.getProfile();
            StripeConnectedAccount account = organiser == null ? null : current(organiser.getUsername()).orElse(null);
            return account != null && account.isChargesEnabled();
        } catch (RuntimeException e) {
            return false;
        }
    }

    private void requireEnabled() {
        if (!stripe.enabled()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Os pagamentos na app ainda não estão ativos.");
    }

    static String safePath(String path) {
        if (path == null || !path.startsWith("/") || path.startsWith("//") || path.contains("\\")
                || path.length() > 200 || !path.matches("[A-Za-z0-9/_\\-?=&.]*")) return "/menu/feed";
        return path;
    }

    static int cents(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) return 0;
        return amount.setScale(2, RoundingMode.HALF_UP).movePointRight(2).intValueExact();
    }

    private static String sport(Session session) {
        String sport = session.getSport();
        return sport == null || sport.isBlank() ? "desporto" : sport.strip();
    }
}
