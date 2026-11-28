package com.example.desporto24.model.community;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * "Alguém faltou?": an admin stops a player from joining this community's games, for a while or until
 * lifted. Works for accounts (profile) and for table players without an account (WhatsApp link).
 */
@Entity
@Table(name = "community_player_block")
@Getter
@Setter
public class CommunityPlayerBlock {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "community_id", nullable = false)
    private Long communityId;
    @Column(name = "profile_id")
    private Long profileId;
    @Column(name = "community_player_id")
    private Long communityPlayerId;
    @Column(name = "normalized_name", length = 120)
    private String normalizedName;
    @Column(name = "display_name", nullable = false, length = 120)
    private String displayName;
    /** Null: until an admin lifts it. */
    @Column(name = "blocked_until")
    private Instant blockedUntil;
    @Column(name = "created_by", nullable = false, length = 120)
    private String createdBy;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public boolean activeAt(Instant now) {
        return blockedUntil == null || blockedUntil.isAfter(now);
    }
}
