package com.example.desporto24.model.company;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/** A business (or a council) that runs one or more venues on Jynlo. Free, like everything else. */
@Entity
@Table(name = "company")
@Getter @Setter
public class Company {
    public enum Kind { COMPANY, COUNCIL, CLUB }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, length = 120)
    private String name;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Kind kind = Kind.COMPANY;
    @Column(length = 20)
    private String nif;
    @Column(length = 600)
    private String description;
    @Column(name = "contact_email", length = 254)
    private String contactEmail;
    @Column(name = "contact_phone", length = 20)
    private String contactPhone;
    @Column(length = 300)
    private String website;
    @Column(name = "billing_address", length = 300)
    private String billingAddress;
    /** Set by Jynlo admins after checking who the company is; shown as a badge on its public page. */
    @Column(nullable = false)
    private boolean verified;
    /** @handle of the company profile (lowercase, unique); null until chosen. */
    @Column(length = 30, unique = true)
    private String handle;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private Visibility visibility = Visibility.PUBLIC;
    @Column(name = "logo_url", length = 600)
    private String logoUrl;
    @Column(name = "cover_url", length = 600)
    private String coverUrl;

    /** Private: members and posts only for accepted followers; venues always stay in the catalogue. */
    public enum Visibility { PUBLIC, PRIVATE }
    @Column(name = "created_by", nullable = false, length = 120)
    private String createdBy;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
