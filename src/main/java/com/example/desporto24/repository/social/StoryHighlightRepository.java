package com.example.desporto24.repository.social;

import com.example.desporto24.model.social.StoryHighlight;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface StoryHighlightRepository extends JpaRepository<StoryHighlight, Long> {
    List<StoryHighlight> findByProfileIdOrderByCreatedAtAsc(Long profileId);
    long countByProfileId(Long profileId);
}
