package com.example.desporto24.model.social;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/** A post the viewer saved for later ("Guardados"). Private to the viewer. */
@Entity
@Table(name = "social_post_saved", uniqueConstraints =
        @UniqueConstraint(name = "uq_social_post_saved_viewer_post", columnNames = {"viewer_id", "post_id"}))
@Getter @Setter
public class SavedFeedPost {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "viewer_id", nullable = false)
    private Long viewerId;
    @Column(name = "post_id", nullable = false)
    private Long postId;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
