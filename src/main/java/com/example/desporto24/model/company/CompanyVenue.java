package com.example.desporto24.model.company;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/** A venue that belongs to a company; a venue belongs to at most one company. */
@Entity
@Table(name = "company_venue")
@Getter @Setter
public class CompanyVenue {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "company_id", nullable = false)
    private Long companyId;
    @Column(name = "venue_id", nullable = false)
    private Long venueId;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
