package com.example.desporto24.service.payment;

import com.example.desporto24.model.community.TournamentEntryPayment;
import com.example.desporto24.model.payment.StripeConnectedAccount;
import com.example.desporto24.model.payment.TournamentOnlinePayment;
import com.example.desporto24.repository.community.TournamentEntryPaymentRepository;
import com.example.desporto24.repository.payment.StripeConnectedAccountRepository;
import com.example.desporto24.repository.payment.TournamentOnlinePaymentRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Tournament entry fees paid inside Jynlo (MB WAY or card) at sign-up. The money goes straight to the
 * organiser's own Stripe account and the entry is marked paid on its own. Access checks are done by
 * TournamentPaymentService; this class only talks to Stripe and keeps the payment rows.
 */
@Service
public class TournamentOnlinePaymentService {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(TournamentOnlinePaymentService.class);

    private final StripeClient stripe;
    private final StripeConnectedAccountRepository accounts;
    private final TournamentOnlinePaymentRepository onlinePayments;
    private final TournamentEntryPaymentRepository entries;
    private final String siteUrl;

    public TournamentOnlinePaymentService(StripeClient stripe, StripeConnectedAccountRepository accounts,
                                          TournamentOnlinePaymentRepository onlinePayments,
                                          TournamentEntryPaymentRepository entries,
                                          @Value("${desporto.public-site-url:https://jynlosports.com}") String siteUrl) {
        this.stripe = stripe;
        this.accounts = accounts;
        this.onlinePayments = onlinePayments;
        this.entries = entries;
        this.siteUrl = siteUrl.replaceAll("/+$", "");
    }

    public boolean canReceive(String username) {
        return account(username).map(StripeConnectedAccount::isChargesEnabled).orElse(false);
    }

    @Transactional
    public OnlinePaymentService.Link checkout(Long communityId, Long tournamentId, String tournamentName,
                                              Long profileId, int cents, String accountUsername) {
        if (!stripe.enabled()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Os pagamentos na app ainda não estão ativos.");
        }
        StripeConnectedAccount account = account(accountUsername).orElse(null);
        if (account == null || !account.isChargesEnabled()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "O organizador ainda não ativou os pagamentos na app.");
        }
        String back = siteUrl + "/menu/communities/" + communityId + "/tournaments/" + tournamentId;
        Map<String, String> metadata = new LinkedHashMap<>();
        metadata.put("jynlo_tournament_id", String.valueOf(tournamentId));
        metadata.put("jynlo_profile_id", String.valueOf(profileId));
        String name = tournamentName == null || tournamentName.isBlank() ? "torneio" : tournamentName.strip();
        if (name.length() > 80) name = name.substring(0, 80).strip();
        StripeClient.CheckoutLink link = stripe.checkout(account.getStripeAccountId(), cents,
                "Inscrição em " + name + " na Jynlo", back + "?pagamento=ok", back + "?pagamento=cancelado", metadata);
        TournamentOnlinePayment row = new TournamentOnlinePayment();
        row.setCheckoutSessionId(link.id());
        row.setTournamentId(tournamentId);
        row.setProfileId(profileId);
        row.setStripeAccountId(account.getStripeAccountId());
        row.setAmountCents(cents);
        row.setStatus(TournamentOnlinePayment.Status.PENDING);
        row.setCreatedAt(Instant.now());
        onlinePayments.save(row);
        return new OnlinePaymentService.Link(link.url());
    }

    /** Webhook: true when the checkout belonged to a tournament entry (paid or already handled). */
    boolean markPaid(String checkoutSessionId, String stripeAccount, String paymentIntentId) {
        TournamentOnlinePayment row = onlinePayments.findById(checkoutSessionId).orElse(null);
        if (row == null) return false;
        if (row.getStatus() == TournamentOnlinePayment.Status.PAID) return true;
        if (stripeAccount != null && !stripeAccount.equals(row.getStripeAccountId())) return true;
        Instant now = Instant.now();
        row.setStatus(TournamentOnlinePayment.Status.PAID);
        row.setPaidAt(now);
        if (paymentIntentId != null && !paymentIntentId.isBlank()) row.setPaymentIntentId(paymentIntentId);
        onlinePayments.save(row);
        TournamentEntryPayment entry = entry(row.getTournamentId(), row.getProfileId());
        if (entry.getClaimedAt() == null) entry.setClaimedAt(now);
        if (entry.getConfirmedAt() == null) entry.setConfirmedAt(now);
        entries.save(entry);
        return true;
    }

    /** Webhook (refund made in Stripe): true when the PaymentIntent belongs to a tournament entry. */
    boolean markRefunded(String paymentIntentId, String stripeAccount) {
        TournamentOnlinePayment row = onlinePayments.findFirstByPaymentIntentId(paymentIntentId).orElse(null);
        if (row == null) return false;
        if (row.getStatus() == TournamentOnlinePayment.Status.REFUNDED) return true;
        if (stripeAccount != null && !stripeAccount.equals(row.getStripeAccountId())) return true;
        row.setStatus(TournamentOnlinePayment.Status.REFUNDED);
        row.setRefundedAt(Instant.now());
        onlinePayments.save(row);
        clearEntry(row.getTournamentId(), row.getProfileId());
        return true;
    }

    /** Organiser: gives back one player's in-app entry fee. Returns how many payments went back. */
    @Transactional
    public int refundPlayer(Long tournamentId, Long profileId) {
        int refunded = 0;
        for (TournamentOnlinePayment row : onlinePayments.findByTournamentIdAndProfileIdAndStatus(
                tournamentId, profileId, TournamentOnlinePayment.Status.PAID)) {
            refund(row);
            refunded++;
        }
        if (refunded == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "Este jogador não pagou na app.");
        clearEntry(tournamentId, profileId);
        return refunded;
    }

    /** Tournament cancelled or deleted: every in-app entry fee goes back. Best effort. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    public int refundTournament(Long tournamentId) {
        if (!stripe.enabled()) return 0;
        int refunded = 0;
        for (TournamentOnlinePayment row : onlinePayments.findByTournamentIdAndStatus(
                tournamentId, TournamentOnlinePayment.Status.PAID)) {
            try {
                refund(row);
                clearEntry(tournamentId, row.getProfileId());
                refunded++;
            } catch (RuntimeException e) {
                log.warn("Refund of {} for tournament {} failed: {}", row.getCheckoutSessionId(), tournamentId, e.getMessage());
            }
        }
        return refunded;
    }

    @Transactional(readOnly = true)
    public Set<Long> paidOnline(Long tournamentId) {
        Set<Long> ids = new HashSet<>();
        for (TournamentOnlinePayment row : onlinePayments.findByTournamentIdAndStatus(
                tournamentId, TournamentOnlinePayment.Status.PAID)) ids.add(row.getProfileId());
        return ids;
    }

    private void refund(TournamentOnlinePayment row) {
        if (row.getPaymentIntentId() == null || row.getPaymentIntentId().isBlank()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Este pagamento tem de ser devolvido no painel do Stripe.");
        }
        stripe.refund(row.getStripeAccountId(), row.getPaymentIntentId(), "jynlo-refund-" + row.getCheckoutSessionId());
        row.setStatus(TournamentOnlinePayment.Status.REFUNDED);
        row.setRefundedAt(Instant.now());
        onlinePayments.save(row);
    }

    private void clearEntry(Long tournamentId, Long profileId) {
        entries.findByTournamentIdAndProfileId(tournamentId, profileId).ifPresent(e -> {
            e.setClaimedAt(null);
            e.setConfirmedAt(null);
            entries.save(e);
        });
    }

    private TournamentEntryPayment entry(Long tournamentId, Long profileId) {
        return entries.findByTournamentIdAndProfileId(tournamentId, profileId).orElseGet(() -> {
            TournamentEntryPayment fresh = new TournamentEntryPayment();
            fresh.setTournamentId(tournamentId);
            fresh.setProfileId(profileId);
            return fresh;
        });
    }

    private Optional<StripeConnectedAccount> account(String username) {
        if (!stripe.enabled() || username == null) return Optional.empty();
        return accounts.findByUsernameIgnoreCase(username).filter(a -> a.isLivemode() == stripe.live());
    }
}
