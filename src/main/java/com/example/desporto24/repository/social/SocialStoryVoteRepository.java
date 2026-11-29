package com.example.desporto24.repository.social;

import com.example.desporto24.model.social.SocialStoryVote;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface SocialStoryVoteRepository extends JpaRepository<SocialStoryVote, Long> {
    Optional<SocialStoryVote> findByStoryIdAndStickerIndexAndProfileId(Long storyId, int stickerIndex, Long profileId);
    List<SocialStoryVote> findByStoryId(Long storyId);
}
