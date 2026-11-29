package com.example.desporto24.repository.social;

import com.example.desporto24.model.social.SocialStory;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.repository.query.Param;
import java.time.Instant;
import java.util.Collection;
import java.util.List;

public interface SocialStoryRepository extends JpaRepository<SocialStory, Long> {
    // Serialize concurrent like/unlike requests for the same Story. The DB
    // uniqueness constraint is the final guard against duplicate likes.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select story from SocialStory story where story.id = :id")
    Optional<SocialStory> findByIdForInteraction(@Param("id") Long id);

    @Query("""
            select story from SocialStory story
            join fetch story.author
            left join fetch story.community
            left join fetch story.team
            where story.expiresAt > :now
              and story.author.id not in :blockedAuthorIds
              and ((story.community is null and story.author.id in :authorIds)
                or story.community.id in :communityIds
                or story.team.id in :teamIds)
            order by story.createdAt desc, story.id desc
            """)
    List<SocialStory> findActiveFeed(
            @Param("now") Instant now,
            @Param("authorIds") Collection<Long> authorIds,
            @Param("communityIds") Collection<Long> communityIds,
            @Param("teamIds") Collection<Long> teamIds,
            @Param("blockedAuthorIds") Collection<Long> blockedAuthorIds,
            Pageable page);

    // Author-scoped by database, never an unrestricted scan of personal Stories.
    List<SocialStory> findTop20ByAuthorIdAndExpiresAtAfterOrderByCreatedAtDesc(Long authorId, Instant now);

    List<SocialStory> findByAuthorId(Long authorId);

    List<SocialStory> findTop20ByTeamIdAndExpiresAtAfterOrderByCreatedAtDesc(Long teamId, Instant now);

    List<SocialStory> findByExpiresAtLessThanEqualOrderByIdAsc(Instant expiresAt, Pageable page);

    /** Expired Stories that are not kept in any profile highlight. */
    @Query("select s from SocialStory s where s.expiresAt <= :now and not exists "
            + "(select 1 from StoryHighlightItem i where i.storyId = s.id) order by s.id")
    List<SocialStory> findExpiredNotHighlighted(@Param("now") Instant now, Pageable page);
    boolean existsByTeamId(Long teamId);
}
