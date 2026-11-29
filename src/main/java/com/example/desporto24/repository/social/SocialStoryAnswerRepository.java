package com.example.desporto24.repository.social;

import com.example.desporto24.model.social.SocialStoryAnswer;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SocialStoryAnswerRepository extends JpaRepository<SocialStoryAnswer, Long> {
    List<SocialStoryAnswer> findTop100ByStoryIdOrderByCreatedAtDesc(Long storyId);
    long countByStoryIdAndStickerIndexAndProfileId(Long storyId, int stickerIndex, Long profileId);
}
