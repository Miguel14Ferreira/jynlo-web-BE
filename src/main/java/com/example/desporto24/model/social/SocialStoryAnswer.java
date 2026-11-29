package com.example.desporto24.model.social;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/** A viewer's private answer to a Story question sticker. Only the author sees it. */
@Entity
@Table(name = "social_story_answer")
@Getter
@Setter
public class SocialStoryAnswer {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "story_id", nullable = false)
    private Long storyId;
    @Column(name = "sticker_index", nullable = false)
    private int stickerIndex;
    @Column(name = "profile_id", nullable = false)
    private Long profileId;
    @Column(name = "content", nullable = false, length = 200)
    private String content;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
