package com.example.desporto24.repository.social;

import com.example.desporto24.model.social.SocialPostComment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Set;

public interface SocialPostCommentRepository extends JpaRepository<SocialPostComment, Long> {

    @Query("""
            select comment
            from SocialPostComment comment
            join fetch comment.author
            where comment.post.id = :postId
            order by comment.createdAt asc
            """)
    List<SocialPostComment> findByPostIdOrderByCreatedAtAsc(@Param("postId") Long postId);

    List<SocialPostComment> findByParentCommentId(Long parentCommentId);

    long countByPostId(Long postId);

    long deleteByPostId(Long postId);

    @Query("select c.post.id, count(c.id) from SocialPostComment c where c.post.id in :postIds group by c.post.id")
    List<Object[]> countByPostIds(@Param("postIds") Set<Long> postIds);

    long deleteByAuthorId(Long authorId);

    /** A deleted account's name must not stay visible as «@name» in other people's replies. */
    @org.springframework.data.jpa.repository.Modifying
    @Query("update SocialPostComment c set c.replyToUsername = null where lower(c.replyToUsername) = lower(:username)")
    int clearReplyTo(@Param("username") String username);
}
