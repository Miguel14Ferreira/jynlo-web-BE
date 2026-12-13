package com.example.desporto24.service;

import com.example.desporto24.model.Profile;
import com.example.desporto24.model.dto.social.CreateSocialCommentRequest;
import com.example.desporto24.model.social.SocialPost;
import com.example.desporto24.model.social.SocialPostComment;
import com.example.desporto24.model.social.SocialPostLike;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.social.SocialPostRepository;
import com.example.desporto24.repository.social.SocialPostLikeRepository;
import com.example.desporto24.repository.social.SocialPostCommentRepository;
import com.example.desporto24.repository.session.SessionParticipantRepository;
import com.example.desporto24.repository.NotificationsRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;

import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SocialPostInteractionBlockTest {
    @Mock private SocialPostRepository posts;
    @Mock private SocialPostLikeRepository likes;
    @Mock private SocialPostCommentRepository comments;
    @Mock private com.example.desporto24.repository.social.SocialPostCommentLikeRepository commentLikes;
    @Mock private ProfileRepository profiles;
    @Mock private UserReportService reports;
    @Mock private SessionParticipantRepository participants;
    @Mock private NotificationsRepository notifications;
    @Mock private NotificationPreferencesService preferences;
    @Mock private UserBlockService blocks;
    @Mock private com.example.desporto24.websocket.ChatRealtimeGateway realtimeGateway;
    @InjectMocks private SocialPostInteractionService service;

    private Profile viewer;
    private Profile author;
    private SocialPost post;

    @BeforeEach
    void setUp() {
        viewer = new Profile();
        viewer.setId(11L);
        viewer.setUsername("viewer");
        author = new Profile();
        author.setId(22L);
        author.setUsername("author");
        post = SocialPost.builder()
                .id(51L).author(author).content("Treino de hoje")
                .createdAt(Instant.now()).build();
    }

    @Test
    void blockedActorsCannotLikeOrComment() {
        when(posts.findById(51L)).thenReturn(Optional.of(post));
        when(profiles.findUserByUsernameIgnoreCase("viewer"))
                .thenReturn(Optional.of(viewer));
        doThrow(new AccessDeniedException("Blocked"))
                .when(blocks).ensureInteractionAllowed(viewer, author);

        assertThrows(AccessDeniedException.class, () -> service.like(51L, "viewer"));
        assertThrows(AccessDeniedException.class,
                () -> service.comment(51L, "viewer",
                        new CreateSocialCommentRequest("Olá")));
        verifyNoInteractions(likes, comments, notifications);
    }

    @Test
    void blockedActorsCannotReadCommentsOrLikers() {
        when(posts.findById(51L)).thenReturn(Optional.of(post));
        when(profiles.findUserByUsernameIgnoreCase("viewer"))
                .thenReturn(Optional.of(viewer));
        doThrow(new AccessDeniedException("Blocked"))
                .when(blocks).ensureInteractionAllowed(viewer, author);

        assertThrows(AccessDeniedException.class,
                () -> service.comments(51L, "viewer"));
        assertThrows(AccessDeniedException.class,
                () -> service.likers(51L, "viewer"));
        verifyNoInteractions(comments, likes);
    }

    @Test
    void aPreviouslyLikedPostCanStillBeUnlikedAfterBlocking() {
        when(posts.findById(51L)).thenReturn(Optional.of(post));
        when(profiles.findUserByUsernameIgnoreCase("viewer"))
                .thenReturn(Optional.of(viewer));
        when(blocks.isBlockedBetween(viewer, author)).thenReturn(true);

        var response = service.unlike(51L, "viewer");

        assertFalse(response.likedByMe());
        assertEquals(0L, response.likeCount());
        verify(likes).deleteByPostIdAndProfileId(51L, 11L);
        verify(likes, never()).countByPostId(anyLong());
        verify(blocks, never()).ensureInteractionAllowed(any(Profile.class), any(Profile.class));
    }

    @Test
    void commentsExcludeBlockedCommentersButPreserveOtherContributions() {
        Profile blockedCommenter = new Profile();
        blockedCommenter.setId(33L);
        blockedCommenter.setUsername("blocked");
        SocialPostComment hidden = SocialPostComment.builder()
                .id(81L).post(post).author(blockedCommenter).content("Oculto")
                .createdAt(Instant.now()).build();
        SocialPostComment visible = SocialPostComment.builder()
                .id(82L).post(post).author(author).content("Visível")
                .createdAt(Instant.now()).build();
        when(posts.findById(51L)).thenReturn(Optional.of(post));
        when(profiles.findUserByUsernameIgnoreCase("viewer")).thenReturn(Optional.of(viewer));
        when(comments.findByPostIdOrderByCreatedAtAsc(51L))
                .thenReturn(java.util.List.of(hidden, visible));
        when(blocks.isBlockedBetween(viewer, blockedCommenter)).thenReturn(true);

        var response = service.comments(51L, "viewer");

        assertEquals(1, response.size());
        assertEquals(82L, response.get(0).id());
    }

    @Test
    void likerListExcludesBlockedLikersWithoutHidingOtherLikers() {
        Profile blockedLiker = new Profile();
        blockedLiker.setId(33L);
        blockedLiker.setUsername("blocked");
        SocialPostLike hidden = SocialPostLike.builder()
                .id(71L).post(post).profile(blockedLiker).createdAt(Instant.now()).build();
        SocialPostLike visible = SocialPostLike.builder()
                .id(72L).post(post).profile(author).createdAt(Instant.now()).build();
        when(posts.findById(51L)).thenReturn(Optional.of(post));
        when(profiles.findUserByUsernameIgnoreCase("viewer")).thenReturn(Optional.of(viewer));
        when(likes.findLikers(eq(51L), any()))
                .thenReturn(java.util.List.of(hidden, visible));
        when(blocks.isBlockedBetween(viewer, blockedLiker)).thenReturn(true);

        var response = service.likers(51L, "viewer");

        assertEquals(1, response.size());
        assertEquals("author", response.get(0).username());
    }

    @Test
    void authorCanStillDeleteOwnCommentAfterBlockingPostOwner() {
        SocialPostComment ownComment = SocialPostComment.builder()
                .id(81L).post(post).author(viewer).content("Apagar")
                .createdAt(Instant.now()).build();
        when(profiles.findUserByUsernameIgnoreCase("viewer"))
                .thenReturn(Optional.of(viewer));
        when(comments.findById(81L)).thenReturn(Optional.of(ownComment));

        service.deleteComment(51L, 81L, "viewer");

        verify(comments).delete(ownComment);
        verifyNoInteractions(blocks);
    }

    @Test
    void likerListExcludesProfilesBlockedByTheViewer() {
        // Identity filtering happens before profile information is mapped to responses.
        // The author relationship itself must be checked even when the list is empty.
        when(posts.findById(51L)).thenReturn(Optional.of(post));
        when(profiles.findUserByUsernameIgnoreCase("viewer"))
                .thenReturn(Optional.of(viewer));
        when(likes.findLikers(eq(51L), any())).thenReturn(java.util.List.of());

        assertTrue(service.likers(51L, "viewer").isEmpty());
        verify(blocks).ensureInteractionAllowed(viewer, author);
    }

    @Test
    void committedLikeSignalsRealtimeOnlyAfterTransactionCommit() {
        when(posts.findById(51L)).thenReturn(Optional.of(post));
        when(profiles.findUserByUsernameIgnoreCase("viewer")).thenReturn(Optional.of(viewer));
        when(likes.existsByPostIdAndProfileId(51L, 11L)).thenReturn(false, true);
        when(likes.countByPostId(51L)).thenReturn(1L);
        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        try {
            service.like(51L, "viewer");
            verifyNoInteractions(realtimeGateway);
            for (var sync : org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCommit();
            }
            verify(realtimeGateway).publishSocialFeedInvalidated();
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void rolledBackLikeNeverSignalsRealtime() {
        when(posts.findById(51L)).thenReturn(Optional.of(post));
        when(profiles.findUserByUsernameIgnoreCase("viewer")).thenReturn(Optional.of(viewer));
        when(likes.existsByPostIdAndProfileId(51L, 11L)).thenReturn(false, true);
        when(likes.countByPostId(51L)).thenReturn(1L);
        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        try {
            service.like(51L, "viewer");
            for (var sync : org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCompletion(org.springframework.transaction.support.TransactionSynchronization.STATUS_ROLLED_BACK);
            }
            verifyNoInteractions(realtimeGateway);
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void replyingToAReplyStaysInTheSameThreadAndTellsWhoWasAnswered() {
        Profile third = new Profile(); third.setId(33L); third.setUsername("third");
        SocialPostComment reply = SocialPostComment.builder().id(101L).post(post).author(third)
                .content("Boa!").createdAt(Instant.now()).parentCommentId(100L).replyToUsername("author").build();
        when(posts.findById(51L)).thenReturn(Optional.of(post));
        when(profiles.findUserByUsernameIgnoreCase("viewer")).thenReturn(Optional.of(viewer));
        when(comments.findById(101L)).thenReturn(Optional.of(reply));
        when(comments.save(any(SocialPostComment.class))).thenAnswer(a -> a.getArgument(0));
        lenient().when(preferences.allowsInApp(anyString(), any(com.example.desporto24.enumeration.NotificationType.class))).thenReturn(true);

        var saved = service.comment(51L, "viewer", new CreateSocialCommentRequest("Concordo", 101L));

        assertEquals(100L, saved.parentId(), "a reply to a reply joins the top-level thread");
        assertEquals("third", saved.replyToUsername());
        verify(notifications).save(argThat(n -> "third".equals(n.getUsername())
                && n.getMessage().contains("respondeu ao teu comentário")));
    }

    @Test
    void deletingATopLevelCommentAlsoDeletesItsReplies() {
        SocialPostComment top = SocialPostComment.builder().id(100L).post(post).author(viewer)
                .content("Top").createdAt(Instant.now()).build();
        SocialPostComment child = SocialPostComment.builder().id(102L).post(post).author(author)
                .content("Resposta").createdAt(Instant.now()).parentCommentId(100L).build();
        when(profiles.findUserByUsernameIgnoreCase("viewer")).thenReturn(Optional.of(viewer));
        when(comments.findById(100L)).thenReturn(Optional.of(top));
        when(comments.findByParentCommentId(100L)).thenReturn(java.util.List.of(child));

        service.deleteComment(51L, 100L, "viewer");

        verify(comments).delete(child);
        verify(comments).delete(top);
    }
}
