package com.example.desporto24.model.company;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/** Someone following a company profile; accepted=false is a pending request to a private company. */
@Entity
@Table(name = "company_follow")
@Getter @Setter
public class CompanyFollow {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "company_id", nullable = false)
    private Long companyId;
    @Column(nullable = false, length = 120)
    private String username;
    @Column(nullable = false)
    private boolean accepted = true;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
