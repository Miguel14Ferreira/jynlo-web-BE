package com.example.desporto24.model.company;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/** A person who manages the company with their own Jynlo account. */
@Entity
@Table(name = "company_member")
@Getter @Setter
public class CompanyMember {
    /** OWNER: everything; MANAGER: venues, hours, prices, requests; RECEPTION: requests and payments only. */
    public enum Role { OWNER, MANAGER, RECEPTION }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "company_id", nullable = false)
    private Long companyId;
    @Column(nullable = false, length = 120)
    private String username;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Role role;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
