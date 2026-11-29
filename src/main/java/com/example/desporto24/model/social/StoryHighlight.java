package com.example.desporto24.model.social;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/** A permanent group of the author's own Stories on their profile ("Destaques"). */
@Entity
@Table(name = "story_highlight")
@Getter
@Setter
public class StoryHighlight {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "profile_id", nullable = false)
    private Long profileId;
    @Column(name = "title", nullable = false, length = 40)
    private String title;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
