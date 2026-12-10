package com.example.desporto24.model.company;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/** A post published in the name of a company by one of its members. */
@Entity
@Table(name = "company_post")
@Getter @Setter
public class CompanyPost {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "company_id", nullable = false)
    private Long companyId;
    @Column(name = "author_username", nullable = false, length = 120)
    private String authorUsername;
    @Column(nullable = false, length = 2000)
    private String body;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
