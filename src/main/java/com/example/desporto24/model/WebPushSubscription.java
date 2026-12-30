package com.example.desporto24.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import java.time.Instant;

/** One browser that asked for Jynlo notifications with the site closed (Web Push). Never serialized in responses. */
@Entity
@Table(name = "web_push_subscription", schema = "desporto24")
@Getter @Setter
public class WebPushSubscription {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "username", nullable = false, length = 128)
    private String username;

    /** The browser's push-service address (Google, Mozilla, Apple or Microsoft). A delivery credential. */
    @Column(name = "endpoint", nullable = false, length = 1024, unique = true)
    private String endpoint;

    @Column(name = "p256dh", nullable = false, length = 120)
    private String p256dh;

    @Column(name = "auth", nullable = false, length = 40)
    private String auth;

    /** Site language in this browser ("pt", "en" or "es"). */
    @Column(name = "language", length = 5)
    private String language;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
