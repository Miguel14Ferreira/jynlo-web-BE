package com.example.desporto24.model.venue;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/** A venue paused its Jynlo bookings: setup kept, no free slots shown until it resumes. */
@Entity
@Table(name = "venue_booking_pause")
@Getter @Setter
public class VenueBookingPause {
    @Id
    @Column(name = "venue_id")
    private Long venueId;

    @Column(name = "paused_at", nullable = false)
    private Instant pausedAt;

    @Column(name = "paused_by", length = 120)
    private String pausedBy;
}
