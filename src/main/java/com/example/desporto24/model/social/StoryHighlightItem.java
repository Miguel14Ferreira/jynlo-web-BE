package com.example.desporto24.model.social;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/** A Story kept in a highlight: it is not deleted when its 24 hours end. */
@Entity
@Table(name = "story_highlight_item")
@Getter
@Setter
public class StoryHighlightItem {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "highlight_id", nullable = false)
    private Long highlightId;
    @Column(name = "story_id", nullable = false)
    private Long storyId;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
