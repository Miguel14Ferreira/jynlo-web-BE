package com.example.desporto24.model.venue;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/** "Sou o responsável por este recinto": reviewed by an admin before the person can manage it. */
@Entity
@Table(name = "venue_ownership_claim")
@Getter @Setter
public class VenueOwnershipClaim {
    public enum Status { PENDING, APPROVED, REJECTED }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "venue_id", nullable = false)
    private Long venueId;

    @Column(name = "username", nullable = false, length = 120)
    private String username;

    @Column(name = "role_description", nullable = false, length = 300)
    private String roleDescription;

    @Column(name = "contact_phone", length = 40)
    private String contactPhone;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private Status status = Status.PENDING;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Column(name = "decided_by", length = 120)
    private String decidedBy;

    @Column(name = "decision_note", length = 500)
    private String decisionNote;

    /** Optional: the company the person asked for; on approval the venue joins it. */
    @Column(name = "company_id")
    private Long companyId;

    // ---- Proof that the person really runs the venue (Jynlo checks the first manager) ----

    /** The person's real name and how they relate to the venue: OWNER, MANAGER or STAFF. */
    @Column(name = "full_name", length = 120)
    private String fullName;

    @Column(name = "role_type", length = 20)
    private String roleType;

    /** Optional: the access code of the company's certidão permanente, for Jynlo to look up. */
    @Column(name = "certidao_code", length = 40)
    private String certidaoCode;

    /** The venue's PUBLIC email the code went to: never one that the person typed. */
    @Column(name = "verify_email", length = 200)
    private String verifyEmail;

    @Column(name = "verify_code_hash", length = 100)
    private String verifyCodeHash;

    @Column(name = "verify_sent_at")
    private Instant verifySentAt;

    @Column(name = "verify_attempts")
    private Integer verifyAttempts;

    @Column(name = "verified_at")
    private Instant verifiedAt;
}
