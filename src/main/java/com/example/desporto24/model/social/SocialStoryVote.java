package com.example.desporto24.model.social;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/** One viewer's choice in a Story poll sticker. Changing the vote replaces it. */
@Entity
@Table(name = "social_story_vote")
@Getter
@Setter
public class SocialStoryVote {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "story_id", nullable = false)
    private Long storyId;
    @Column(name = "sticker_index", nullable = false)
    private int stickerIndex;
    @Column(name = "profile_id", nullable = false)
    private Long profileId;
    @Column(name = "option_index", nullable = false)
    private int optionIndex;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
