package com.example.desporto24.repository.social;

import com.example.desporto24.model.social.StoryHighlightItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

public interface StoryHighlightItemRepository extends JpaRepository<StoryHighlightItem, Long> {
    List<StoryHighlightItem> findByHighlightIdOrderByCreatedAtAsc(Long highlightId);
    boolean existsByStoryId(Long storyId);
    boolean existsByHighlightIdAndStoryId(Long highlightId, Long storyId);
    long countByHighlightId(Long highlightId);
    @Transactional
    long deleteByHighlightIdAndStoryId(Long highlightId, Long storyId);
    @Transactional
    long deleteByHighlightId(Long highlightId);
}
