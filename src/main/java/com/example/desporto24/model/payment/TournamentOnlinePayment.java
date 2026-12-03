package com.example.desporto24.model.payment;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/** One online payment attempt for a tournament entry fee (a Stripe Checkout Session on the organiser's account). */
@Entity
@Table(name = "tournament_online_payment")
@Getter @Setter
public class TournamentOnlinePayment {
    public enum Status { PENDING, PAID, REFUNDED }

    @Id
    @Column(name = "checkout_session_id", length = 128)
    private String checkoutSessionId;

    @Column(name = "tournament_id", nullable = false)
    private Long tournamentId;

    @Column(name = "profile_id", nullable = false)
    private Long profileId;

    /** Team tournaments: the team whose entry fee this pays (paid by its captain). */
    @Column(name = "team_id")
    private Long teamId;

    @Column(name = "stripe_account_id", nullable = false, length = 64)
    private String stripeAccountId;

    @Column(name = "amount_cents", nullable = false)
    private int amountCents;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private Status status;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "paid_at")
    private Instant paidAt;

    /** Stripe's PaymentIntent, needed to refund. Set when the payment is confirmed. */
    @Column(name = "payment_intent_id", length = 128)
    private String paymentIntentId;

    @Column(name = "refunded_at")
    private Instant refundedAt;
}
