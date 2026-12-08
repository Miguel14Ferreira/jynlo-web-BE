package com.example.desporto24.model.venue;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * The venue's own cancellation rules. cancelHours: how long before the start a player can still cancel a confirmed
 * booking in the app (0 = until it starts). refundMode: what happens to an in-app payment when a player cancels in time:
 * ALWAYS (refunded at once), NEVER, or MANUAL (the venue decides each time).
 */
@Entity
@Table(name = "venue_cancellation_policy")
@Getter @Setter
public class VenueCancellationPolicy {
    public static final String ALWAYS = "ALWAYS", NEVER = "NEVER", MANUAL = "MANUAL";

    @Id
    @Column(name = "venue_id")
    private Long venueId;

    @Column(name = "cancel_hours", nullable = false)
    private int cancelHours;

    @Column(name = "refund_mode", nullable = false, length = 16)
    private String refundMode = MANUAL;

    @Column(name = "updated_at")
    private Instant updatedAt;
}
