package com.example.desporto24.model.session;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/** Where players pay the organiser. Jynlo never holds or moves the money. */
@Entity
@Table(name = "session_payment_setup")
@Getter @Setter
public class SessionPaymentSetup {
    @Id
    @Column(name = "session_id")
    private Long sessionId;

    /** MBWAY (to the organiser's number) or IN_PERSON (cash or MB WAY on the day). */
    @Column(name = "method", nullable = false, length = 16)
    private String method;

    @Column(name = "mbway_phone", length = 16)
    private String mbwayPhone;

    @Column(name = "last_reminder_at")
    private Instant lastReminderAt;

    /** When unpaid players got the after-the-game "falta pagar" notification (sent once per game). */
    @Column(name = "post_game_reminder_at")
    private Instant postGameReminderAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** TRANSFER: bank transfer outside the app (shown like the MB WAY number). */
    @Column(name = "iban", length = 34)
    private String iban;

    @Column(name = "iban_holder", length = 70)
    private String ibanHolder;

    /** When the organiser was told that everyone has paid (sent once). */
    @Column(name = "all_paid_notified_at")
    private Instant allPaidNotifiedAt;
}
