package com.example.desporto24.repository.social;

import com.example.desporto24.model.social.SavedFeedPost;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

public interface SavedFeedPostRepository extends JpaRepository<SavedFeedPost, Long> {
    List<SavedFeedPost> findTop200ByViewerIdOrderByIdDesc(Long viewerId);
    boolean existsByViewerIdAndPostId(Long viewerId, Long postId);
    @Transactional
    long deleteByViewerIdAndPostId(Long viewerId, Long postId);
    @Transactional
    long deleteByPostId(Long postId);
}
