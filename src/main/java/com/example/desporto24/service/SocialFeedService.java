package com.example.desporto24.service;

import com.example.desporto24.enumeration.AttendanceStatus;
import com.example.desporto24.enumeration.SessionAudience;
import com.example.desporto24.exception.UserNotFoundException;
import com.example.desporto24.model.Profile;
import com.example.desporto24.model.Session;
import com.example.desporto24.model.dto.social.CreateSocialPostRequest;
import com.example.desporto24.model.dto.social.FeedItemResponse;
import com.example.desporto24.model.social.SocialPost;
import com.example.desporto24.model.session.SessionParticipant;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.SessionRepository;
import com.example.desporto24.repository.social.ProfileFollowRepository;
import com.example.desporto24.repository.social.SocialPostRepository;
import com.example.desporto24.repository.social.SocialPostLikeRepository;
import com.example.desporto24.repository.social.SocialPostCommentRepository;
import com.example.desporto24.repository.session.SessionParticipantRepository;
import com.example.desporto24.storage.MediaStorage;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.function.Predicate;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.UUID;

import static com.example.desporto24.constant.UserImplConstant.NO_USER_FOUND_BY_USERNAME;

@Service
@RequiredArgsConstructor
@Transactional
public class SocialFeedService {

    private static final int FEED_LIMIT = 40;

    private final SocialPostRepository postRepository;
    private final ProfileFollowRepository followRepository;
    private final SocialPostLikeRepository likeRepository;
    private final SocialPostCommentRepository commentRepository;
    private final com.example.desporto24.repository.social.SocialPostCommentLikeRepository commentLikeRepository;
    private final ProfileRepository profileRepository;
    private final SessionRepository sessionRepository;
    private final SessionParticipantRepository participantRepository;
    private final UserBlockService userBlockService;

    @Autowired(required = false)
    private MediaStorage mediaStorage;

    @Autowired(required = false)
    private com.example.desporto24.storage.PrivateProfileMediaStorage privateMedia;
    @Autowired(required = false)
    private ProfileMediaDeletionOutbox mediaDeletionOutbox;
    @Autowired(required = false)
    private com.example.desporto24.repository.community.CommunityRoundRepository roundRepository;
    @Autowired(required = false)
    private com.example.desporto24.repository.community.CommunityRoundEntryRepository roundEntryRepository;

    /** The author's recorded result in a game shown as «participou num jogo». */
    record GameResult(Integer scoreFor, Integer scoreAgainst, String outcome, boolean mvp) {}

    /**
     * Only win/draw/loss results of public games (the same rule as sharing the public final score).
     * The score is turned so the author's team comes first; it stays null when no score was typed.
     */
    static GameResult gameResult(com.example.desporto24.model.community.CommunityRound round,
                                 com.example.desporto24.model.community.CommunityRoundEntry entry) {
        if (round == null || entry == null || entry.getResult() == null) return null;
        String team = entry.getTeam() == null ? "" : entry.getTeam().trim().toUpperCase();
        Integer a = round.getTeamScoreA(), b = round.getTeamScoreB();
        Integer scoreFor = null, against = null;
        if (a != null && b != null && a >= 0 && b >= 0 && (team.equals("A") || team.equals("B"))) {
            scoreFor = team.equals("A") ? a : b;
            against = team.equals("A") ? b : a;
        }
        return new GameResult(scoreFor, against, entry.getResult().name(), entry.isMvp());
    }

    /** Results of the attendance entries, keyed "profileId:sessionId", in two queries. */
    private Map<String, GameResult> gameResults(List<SessionParticipant> attended) {
        if (roundRepository == null || roundEntryRepository == null || attended.isEmpty()) return Map.of();
        Set<Long> sessionIds = attended.stream()
                .filter(p -> isPubliclyShareableSession(p.getSession()))
                .map(p -> p.getSession().getId()).collect(Collectors.toSet());
        if (sessionIds.isEmpty()) return Map.of();
        Map<Long, com.example.desporto24.model.community.CommunityRound> roundsById = new HashMap<>();
        Map<Long, Long> sessionOfRound = new HashMap<>();
        for (var round : roundRepository.findBySourceSessionIdIn(sessionIds)) {
            roundsById.put(round.getId(), round);
            sessionOfRound.put(round.getId(), round.getSourceSessionId());
        }
        if (roundsById.isEmpty()) return Map.of();
        Set<Long> profileIds = attended.stream().map(p -> p.getProfile().getId()).collect(Collectors.toSet());
        Map<String, GameResult> out = new HashMap<>();
        for (var entry : roundEntryRepository.findByRoundIdInAndProfileIdIn(roundsById.keySet(), profileIds)) {
            if (entry.getRound() == null || entry.getProfile() == null) continue;
            GameResult result = gameResult(roundsById.get(entry.getRound().getId()), entry);
            if (result != null) out.putIfAbsent(entry.getProfile().getId() + ":" + sessionOfRound.get(entry.getRound().getId()), result);
        }
        return out;
    }

    private boolean protectedUploads(Profile author) {
        if (!author.isPrivateProfile()) return false;
        if (privateMedia == null || !privateMedia.isConfigured())
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Protected profile storage unavailable");
        return true;
    }
    /**
     * Uploaded objects are assigned before the post gets its generated ID.
     * Replace transient "pending" URLs with stable authenticated routes in
     * the same transaction; do not leave unresolvable URLs in the database.
     */
    private void finalizePrivatePostUrls(SocialPost post) {
        if (post.getId() == null) return;
        String root="/api/profile-media/posts/" + post.getId() + "/";
        boolean changed=false;
        if (com.example.desporto24.storage.PrivateProfileMediaStorage.isPrivateKey(post.getImageStorageKey())
                && post.getImageUrl()!=null && post.getImageUrl().contains("/pending/")) {
            post.setImageUrl(root + "image");
            changed=true;
        }
        if (com.example.desporto24.storage.PrivateProfileMediaStorage.isPrivateKey(post.getVideoStorageKey())
                && post.getVideoUrl()!=null && post.getVideoUrl().contains("/pending/")) {
            post.setVideoUrl(root + "video");
            changed=true;
        }
        var media=post.getExtraMedia();
        if(media!=null && !media.isEmpty()) {
            var normalized=new java.util.ArrayList<com.example.desporto24.model.social.PublicPostMedia>();
            for(int i=0;i<media.size();i++) {
                var asset=media.get(i);
                if (com.example.desporto24.storage.PrivateProfileMediaStorage.isPrivateKey(asset.getStorageKey())
                        && asset.getUrl()!=null && asset.getUrl().contains("/pending/")) {
                    normalized.add(new com.example.desporto24.model.social.PublicPostMedia(
                            root + "extra-" + i,asset.getStorageKey(),asset.getMimeType()));
                    changed=true;
                } else normalized.add(asset);
            }
            if(changed) {
                media.clear();
                media.addAll(normalized);
            }
        }
        if(changed) postRepository.saveAndFlush(post);
    }

    private void deleteMediaKey(String key) {
        if (key == null) return;
        if (com.example.desporto24.storage.PrivateProfileMediaStorage.isPrivateKey(key)) {
            if (privateMedia == null) throw new IllegalStateException("Private media storage missing");
            privateMedia.delete(key);
        } else if (mediaStorage != null) mediaStorage.delete(key);
    }

    @Autowired(required = false)
    private com.example.desporto24.repository.social.HiddenFeedPostRepository hiddenFeedPosts;
    @Autowired(required = false)
    private com.example.desporto24.repository.social.SavedFeedPostRepository savedFeedPosts;


    public FeedItemResponse createPost(
            String username,
            CreateSocialPostRequest request) {
        Profile author = profile(username);
        Session linkedSession = resolvePublicSession(request.sessionId());

        SocialPost post = postRepository.save(SocialPost.builder()
                .author(author)
                .session(linkedSession)
                .content(request.content().trim())
                .locationLabel(normalizePostLocation(request.location()))
                .createdAt(Instant.now())
                .build());

        return postItem(post, author);
    }

    public FeedItemResponse createPostWithImage(
            String username,
            String content,
            MultipartFile image) {
        return createPostWithImage(username, content, image, null);
    }

    public FeedItemResponse createPostWithImage(
            String username, String content, MultipartFile image, Long sessionId) {
        return createPostWithImage(username, content, image, sessionId, null);
    }

    public FeedItemResponse createPostWithImage(
            String username, String content, MultipartFile image, Long sessionId, String location) {
        String normalizedContent = content == null ? "" : content.trim();

        if (normalizedContent.length() > 1000) {
            throw new IllegalArgumentException("A publicação não pode ter mais de 1000 caracteres");
        }
        if (image == null || image.isEmpty()) {
            if (normalizedContent.isBlank())
                throw new IllegalArgumentException("A publicação não pode estar vazia");
            return createPost(
                    username,
                    new CreateSocialPostRequest(normalizedContent, sessionId, location)
            );
        }
        if (mediaStorage == null) {
            throw new IllegalStateException("Media storage is not configured");
        }

        Profile author = profile(username);
        Session linkedSession = resolvePublicSession(sessionId);
        String normalizedLocation = normalizePostLocation(location);
        String baseKey = "posts/" + author.getId() + "/" + UUID.randomUUID();
        boolean protectedPost = protectedUploads(author);
        URI uri = protectedPost ? URI.create("/api/profile-media/posts/pending/image")
                : mediaStorage.store(baseKey, image);
        String key = protectedPost ? privateMedia.store("posts", author.getId(), image, false)
                : storageKey(uri);
        try {
            SocialPost post = postRepository.save(SocialPost.builder()
                    .author(author)
                    .session(linkedSession)
                    .content(normalizedContent)
                    .locationLabel(normalizedLocation)
                    .imageUrl(uri.toString())
                    .imageStorageKey(key)
                    .createdAt(Instant.now())
                    .build());
            finalizePrivatePostUrls(post);
            return postItem(post, author);
        } catch (RuntimeException failure) {
            deleteFailedUpload(key, failure);
            throw failure;
        }
    }

    public FeedItemResponse createPostWithMedia(
            String username, String content, MultipartFile image,
            MultipartFile video, Long sessionId) {
        return createPostWithMedia(username, content, image, video, sessionId, null);
    }

    public FeedItemResponse createPostWithMedia(
            String username, String content, MultipartFile image,
            MultipartFile video, Long sessionId, String location) {
        if (image != null && !image.isEmpty() && video != null && !video.isEmpty()) {
            throw new IllegalArgumentException("Only one photo or video per post");
        }
        if (video == null || video.isEmpty()) {
            return createPostWithImage(username, content, image, sessionId, location);
        }
        String normalized = content == null ? "" : content.trim();
        if (normalized.length() > 1000) {
            throw new IllegalArgumentException("A publicação não pode ter mais de 1000 caracteres");
        }
        if (mediaStorage == null) {
            throw new IllegalStateException("Media storage is not configured");
        }
        Profile author = profile(username);
        Session linkedSession = resolvePublicSession(sessionId);
        String normalizedLocation = normalizePostLocation(location);
        String baseKey = "posts/" + author.getId() + "/" + UUID.randomUUID();
        boolean protectedPost = protectedUploads(author);
        URI uri = protectedPost ? URI.create("/api/profile-media/posts/pending/video")
                : mediaStorage.storeVideo(baseKey, video);
        String key = protectedPost ? privateMedia.store("posts", author.getId(), video, true)
                : storageKey(uri);
        try {
            SocialPost post = postRepository.save(SocialPost.builder()
                    .author(author)
                    .session(linkedSession)
                    .content(normalized)
                    .locationLabel(normalizedLocation)
                    .videoUrl(uri.toString())
                    .videoStorageKey(key)
                    .createdAt(Instant.now())
                    .build());
            finalizePrivatePostUrls(post);
            return postItem(post, author);
        } catch (RuntimeException failure) {
            deleteFailedUpload(key, failure);
            throw failure;
        }
    }

        /** One publication with an ordered gallery; storage is cleaned on upload or DB failure. */
    public FeedItemResponse createPostWithAlbum(String username, String content,
            java.util.List<MultipartFile> files, Long sessionId) {
        return createPostWithAlbum(username, content, files, sessionId, null);
    }

    public FeedItemResponse createPostWithAlbum(String username, String content,
            java.util.List<MultipartFile> files, Long sessionId, String location) {
        if (files == null || files.isEmpty() || files.size() > 6) {
            throw new IllegalArgumentException("Escolhe entre 1 e 6 fotografias ou vídeos");
        }
        long total = files.stream().mapToLong(file -> file == null ? 0 : file.getSize()).sum();
        if (total > 60L * 1024 * 1024 || files.stream().anyMatch(file ->
                file == null || file.isEmpty() || file.getSize() > 20L * 1024 * 1024)) {
            throw new IllegalArgumentException("Os ficheiros não podem exceder 60 MB no total");
        }
        String normalized = content == null ? "" : content.trim();
        if (normalized.length() > 1000) {
            throw new IllegalArgumentException("A publicação não pode ter mais de 1000 caracteres");
        }
        if (mediaStorage == null) throw new IllegalStateException("Media storage is not configured");
        Profile author = profile(username);
        Session linkedSession = resolvePublicSession(sessionId);
        String normalizedLocation = normalizePostLocation(location);
        java.util.List<com.example.desporto24.model.social.PublicPostMedia> stored = new java.util.ArrayList<>();
        boolean protectedPost = protectedUploads(author);
        try {
            for (MultipartFile file : files) {
                String mime = file.getContentType() == null ? "" : file.getContentType().toLowerCase(java.util.Locale.ROOT);
                String base = "posts/" + author.getId() + "/" + UUID.randomUUID();
                boolean video = mime.equals("video/mp4") || mime.equals("video/webm");
                if (!video && !mime.equals("image/jpeg") && !mime.equals("image/png")
                        && !mime.equals("image/webp"))
                    throw new IllegalArgumentException("Formato de media não suportado");
                if (protectedPost) {
                    String privateKey = privateMedia.store("posts",author.getId(),file,video);
                    stored.add(new com.example.desporto24.model.social.PublicPostMedia(
                            "/api/profile-media/posts/pending/" + (video ? "video" : "image"),
                            privateKey,mime));
                } else {
                    URI uri = video ? mediaStorage.storeVideo(base,file) : mediaStorage.store(base,file);
                    stored.add(new com.example.desporto24.model.social.PublicPostMedia(
                            uri.toString(),storageKey(uri),mime));
                }
            }
            var first = stored.get(0);
            SocialPost post = postRepository.save(SocialPost.builder()
                    .author(author)
                    .session(linkedSession)
                    .content(normalized)
                    .locationLabel(normalizedLocation)
                    .imageUrl(first.getMimeType().startsWith("image/") ? first.getUrl() : null)
                    .imageStorageKey(first.getMimeType().startsWith("image/") ? first.getStorageKey() : null)
                    .videoUrl(first.getMimeType().startsWith("video/") ? first.getUrl() : null)
                    .videoStorageKey(first.getMimeType().startsWith("video/") ? first.getStorageKey() : null)
                    .extraMedia(new java.util.ArrayList<>(stored.subList(1, stored.size())))
                    .createdAt(Instant.now())
                    .build());
            finalizePrivatePostUrls(post);
            return postItem(post, author);
        } catch (RuntimeException failure) {
            for (var asset : stored) {
                try { deleteMediaKey(asset.getStorageKey()); }
                catch (RuntimeException ignored) { failure.addSuppressed(ignored); }
            }
            throw failure;
        }
    }

    private void deleteFailedUpload(String key, RuntimeException failure) {
        if (key == null) return;
        try {
            deleteMediaKey(key);
        } catch (RuntimeException cleanupFailure) {
            failure.addSuppressed(cleanupFailure);
        }
    }

    private String normalizePostLocation(String location) {
        if (location == null || location.isBlank()) return null;
        String clean = location.strip().replaceAll("[\\p{Cntrl}]", " ");
        if (clean.length() > 160)
            throw new IllegalArgumentException("Localização demasiado longa (máximo 160 caracteres)");
        return clean;
    }

    /** Only the author can change text/location. Attachments and session links stay intact. */
    public FeedItemResponse editPost(Long postId, String username,
            com.example.desporto24.model.dto.social.EditSocialPostRequest request) {
        Profile actor = profile(username);
        SocialPost post = postRepository.findById(postId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Publicação não encontrada"));
        if (post.getActivityType() != null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Publicação não encontrada");
        if (!post.getAuthor().getId().equals(actor.getId()))
            throw new AccessDeniedException("Só o autor pode editar a publicação");
        String content = request.content() == null ? null : request.content().strip();
        if (content == null || content.length() > 1000)
            throw new IllegalArgumentException("Descrição inválida");
        if (content.isEmpty() && post.getImageUrl() == null && post.getVideoUrl() == null
                && (post.getExtraMedia() == null || post.getExtraMedia().isEmpty()))
            throw new IllegalArgumentException("A publicação não pode ficar vazia");
        String location = normalizePostLocation(request.location());
        post.setContent(content);
        post.setLocationLabel(location);
        postRepository.saveAndFlush(post);
        return postItem(post, actor);
    }

    /**
     * Replace the gallery in one edit while retaining the same post ID, likes and comments.
     * Upload all replacement assets before modifying the entity. On any failure,
     * clean up the new assets; keep the original post/media untouched.
     */
    public FeedItemResponse editPostWithMedia(Long postId, String username, String content,
            String location, List<MultipartFile> replacementFiles, boolean replaceMedia) {
        Profile actor = profile(username);
        SocialPost post = postRepository.findById(postId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Publicação não encontrada"));
        if (post.getActivityType() != null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Publicação não encontrada");
        if (!post.getAuthor().getId().equals(actor.getId()))
            throw new AccessDeniedException("Só o autor pode editar a publicação");
        String normalized = content == null ? null : content.strip();
        if (normalized == null || normalized.length() > 1000)
            throw new IllegalArgumentException("Descrição inválida");
        String safeLocation = normalizePostLocation(location);
        List<MultipartFile> files = replacementFiles == null ? List.of() : replacementFiles;
        if (!replaceMedia && !files.isEmpty())
            throw new IllegalArgumentException("A substituição de multimédia deve ser confirmada");
        if (replaceMedia && files.size() > 6)
            throw new IllegalArgumentException("Máximo de 6 ficheiros");
        long total = files.stream().mapToLong(file -> file == null ? 0 : file.getSize()).sum();
        if (replaceMedia && (total > 60L * 1024 * 1024 ||
                files.stream().anyMatch(file -> file == null || file.isEmpty() ||
                        file.getSize() > 20L * 1024 * 1024)))
            throw new IllegalArgumentException("Os ficheiros não podem exceder 60 MB no total");
        if (normalized.isEmpty() && (replaceMedia ? files.isEmpty()
                : post.getImageUrl() == null && post.getVideoUrl() == null &&
                  (post.getExtraMedia() == null || post.getExtraMedia().isEmpty())))
            throw new IllegalArgumentException("A publicação não pode ficar vazia");
        if (replaceMedia && !files.isEmpty() && mediaStorage == null)
            throw new IllegalStateException("Media storage is not configured");

        List<com.example.desporto24.model.social.PublicPostMedia> stored = new ArrayList<>();
        boolean protectedPost = protectedUploads(actor);
        List<String> oldKeys = new ArrayList<>();
        if (replaceMedia) {
            if (post.getImageStorageKey() != null) oldKeys.add(post.getImageStorageKey());
            if (post.getVideoStorageKey() != null) oldKeys.add(post.getVideoStorageKey());
            if (post.getExtraMedia() != null) post.getExtraMedia().forEach(m -> {
                if (m.getStorageKey() != null) oldKeys.add(m.getStorageKey());
            });
        }
        try {
            for (MultipartFile file : files) {
                String mime = file.getContentType() == null ? "" :
                        file.getContentType().toLowerCase(java.util.Locale.ROOT);
                String key = "posts/" + actor.getId() + "/" + UUID.randomUUID();
                boolean video = mime.equals("video/mp4") || mime.equals("video/webm");
                if (!video && !mime.equals("image/jpeg") && !mime.equals("image/png")
                        && !mime.equals("image/webp"))
                    throw new IllegalArgumentException("Formato de media não suportado");
                if (protectedPost) {
                    String privateKey = privateMedia.store("posts",actor.getId(),file,video);
                    stored.add(new com.example.desporto24.model.social.PublicPostMedia(
                            "/api/profile-media/posts/pending/" + (video ? "video" : "image"),
                            privateKey,mime));
                } else {
                    URI url = video ? mediaStorage.storeVideo(key,file) : mediaStorage.store(key,file);
                    stored.add(new com.example.desporto24.model.social.PublicPostMedia(
                            url.toString(),storageKey(url),mime));
                }
            }

            post.setContent(normalized);
            post.setLocationLabel(safeLocation);
            if (replaceMedia) {
                post.setImageUrl(null);
                post.setImageStorageKey(null);
                post.setVideoUrl(null);
                post.setVideoStorageKey(null);
                var first = stored.isEmpty() ? null : stored.get(0);
                if (first != null) {
                    if (first.getMimeType().startsWith("image/")) {
                        post.setImageUrl(first.getUrl());
                        post.setImageStorageKey(first.getStorageKey());
                    } else {
                        post.setVideoUrl(first.getUrl());
                        post.setVideoStorageKey(first.getStorageKey());
                    }
                }
                if (post.getExtraMedia() == null)
                    post.setExtraMedia(new ArrayList<>());
                post.getExtraMedia().clear();
                if (stored.size() > 1) post.getExtraMedia().addAll(stored.subList(1, stored.size()));
            }
            postRepository.saveAndFlush(post);
            finalizePrivatePostUrls(post);
            if (replaceMedia && !oldKeys.isEmpty()) {
                if (mediaDeletionOutbox == null)
                    throw new IllegalStateException("Durable media cleanup is not configured");
                // Queue the original objects in the SAME transaction as the
                // post update. The queue and edit roll back together.
                for (String key : new java.util.LinkedHashSet<>(oldKeys))
                    mediaDeletionOutbox.enqueue(key);
            }
        } catch (RuntimeException failure) {
            for (var asset : stored) deleteFailedUpload(asset.getStorageKey(), failure);
            throw failure;
        }
        // An unsuccessful database commit must not strand newly uploaded objects.
        // On success, the durable queue handles old keys (even across restarts).
        if (replaceMedia && !stored.isEmpty()) {
            if (!TransactionSynchronizationManager.isSynchronizationActive())
                throw new IllegalStateException("Replacing post media requires a transaction");
            List<String> uploadedKeys = stored.stream()
                    .map(com.example.desporto24.model.social.PublicPostMedia::getStorageKey)
                    .filter(java.util.Objects::nonNull).toList();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCompletion(int status) {
                    if (status == TransactionSynchronization.STATUS_COMMITTED) return;
                    for (String key : uploadedKeys) {
                        try { deleteMediaKey(key); }
                        catch (RuntimeException failure) {
                            org.slf4j.LoggerFactory.getLogger(SocialFeedService.class)
                                    .warn("New upload cleanup failed after rollback; orphan cleanup required", failure);
                        }
                    }
                }
            });
        }
        return postItem(post, actor);
    }

    /** Hide an authored post only for the requesting viewer, without removing it publicly. */
    public void hidePost(Long postId, String username) {
        Profile viewer = profile(username);
        SocialPost post = postRepository.findById(postId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Publicação não encontrada"));
        if (post.getActivityType() != null
                || userBlockService.isBlockedBetween(viewer, post.getAuthor())
                || !canViewPrivatePosts(viewer,post.getAuthor()))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Publicação indisponível");
        if (hiddenFeedPosts == null) throw new IllegalStateException("Hidden post storage unavailable");
        if (!hiddenFeedPosts.existsByViewerIdAndPostId(viewer.getId(), postId)) {
            var hidden = new com.example.desporto24.model.social.HiddenFeedPost();
            hidden.setViewerId(viewer.getId());
            hidden.setPostId(postId);
            hiddenFeedPosts.save(hidden);
        }
    }

    @Transactional(readOnly = true)
    public List<FeedItemResponse> hiddenPosts(String username) {
        Profile viewer = profile(username);
        if (hiddenFeedPosts == null) throw new IllegalStateException("Hidden post storage unavailable");
        List<Long> ids = hiddenFeedPosts.findByViewerIdOrderByIdDesc(viewer.getId())
                .stream().map(com.example.desporto24.model.social.HiddenFeedPost::getPostId).toList();
        if (ids.isEmpty()) return List.of();
        Map<Long, SocialPost> postsById = postRepository.findAllById(ids).stream()
                .filter(post -> post.getActivityType() == null
                         && !userBlockService.isBlockedBetween(viewer, post.getAuthor())
                         && canViewPrivatePosts(viewer,post.getAuthor()))
                .collect(Collectors.toMap(SocialPost::getId, Function.identity()));
        return ids.stream().map(postsById::get).filter(java.util.Objects::nonNull)
                .map(post -> postItem(post, viewer)).toList();
    }

    /** "Guardados": a viewer keeps a post they can see, privately. */
    @Transactional
    public void savePost(Long postId, String username) {
        Profile viewer = profile(username);
        if (savedFeedPosts == null) throw new IllegalStateException("Saved post storage unavailable");
        SocialPost post = postRepository.findById(postId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Publicação indisponível"));
        if (post.getActivityType() != null
                || userBlockService.isBlockedBetween(viewer, post.getAuthor())
                || !canViewPrivatePosts(viewer, post.getAuthor()))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Publicação indisponível");
        if (!savedFeedPosts.existsByViewerIdAndPostId(viewer.getId(), postId)) {
            var saved = new com.example.desporto24.model.social.SavedFeedPost();
            saved.setViewerId(viewer.getId());
            saved.setPostId(postId);
            saved.setCreatedAt(java.time.Instant.now());
            savedFeedPosts.save(saved);
        }
    }

    public void unsavePost(Long postId, String username) {
        Profile viewer = profile(username);
        if (savedFeedPosts == null) throw new IllegalStateException("Saved post storage unavailable");
        savedFeedPosts.deleteByViewerIdAndPostId(viewer.getId(), postId);
    }

    @Transactional(readOnly = true)
    public List<Long> savedPostIds(String username) {
        Profile viewer = profile(username);
        if (savedFeedPosts == null) return List.of();
        return savedFeedPosts.findTop200ByViewerIdOrderByIdDesc(viewer.getId()).stream()
                .map(com.example.desporto24.model.social.SavedFeedPost::getPostId).toList();
    }

    @Transactional(readOnly = true)
    public List<FeedItemResponse> savedPosts(String username) {
        Profile viewer = profile(username);
        List<Long> ids = savedPostIds(username);
        if (ids.isEmpty()) return List.of();
        Map<Long, SocialPost> postsById = postRepository.findAllById(ids).stream()
                .filter(post -> post.getActivityType() == null
                         && !userBlockService.isBlockedBetween(viewer, post.getAuthor())
                         && canViewPrivatePosts(viewer, post.getAuthor()))
                .collect(Collectors.toMap(SocialPost::getId, Function.identity()));
        return ids.stream().map(postsById::get).filter(java.util.Objects::nonNull)
                .map(post -> postItem(post, viewer)).toList();
    }

    public void unhidePost(Long postId, String username) {
        Profile viewer = profile(username);
        if (hiddenFeedPosts == null) throw new IllegalStateException("Hidden post storage unavailable");
        hiddenFeedPosts.deleteByViewerIdAndPostId(viewer.getId(), postId);
    }

    public void deletePost(Long postId, String username) {
        Profile actor = profile(username);
        SocialPost post = postRepository.findById(postId)
                .orElseThrow(() -> new IllegalArgumentException("Publicação não encontrada"));

        if (post.getActivityType() != null) {
            throw new AccessDeniedException("As atividades automáticas não podem ser apagadas como publicações");
        }
        if (!post.getAuthor().getId().equals(actor.getId())) {
            throw new AccessDeniedException("Só podes apagar as tuas publicações");
        }

        likeRepository.deleteByPostId(postId);
        commentLikeRepository.deleteByCommentPostId(postId);
        commentRepository.deleteByPostId(postId);
        // Remove viewers' preferences before removing the underlying publication.
        if (hiddenFeedPosts != null) hiddenFeedPosts.deleteByPostId(postId);
        if (savedFeedPosts != null) savedFeedPosts.deleteByPostId(postId);
        postRepository.delete(post);
        postRepository.flush();

        // The database must commit before removing objects. If a commit fails,
        // the post and its attachments must remain available.
        List<String> keys = new ArrayList<>();
        if (post.getImageStorageKey() != null && !post.getImageStorageKey().isBlank())
            keys.add(post.getImageStorageKey());
        if (post.getVideoStorageKey() != null && !post.getVideoStorageKey().isBlank())
            keys.add(post.getVideoStorageKey());
        if (post.getExtraMedia() != null)
            post.getExtraMedia().stream().map(com.example.desporto24.model.social.PublicPostMedia::getStorageKey)
                    .filter(java.util.Objects::nonNull).filter(key -> !key.isBlank()).forEach(keys::add);
        if (!keys.isEmpty()) {
            if (mediaDeletionOutbox == null)
                throw new IllegalStateException("Durable media cleanup is not configured");
            // Must persist in the SAME transaction as the post deletion. If
            // the transaction rolls back, both deletion and queue rows revert.
            for (String key : new java.util.LinkedHashSet<>(keys))
                mediaDeletionOutbox.enqueue(key);
        }
    }

    public void hideAttendanceActivity(Long sessionId, String username) {
        Profile actor = profile(username);
        SessionParticipant participant = participantRepository
                .findBySessionIdAndProfileId(sessionId, actor.getId())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Atividade não encontrada"));

        if (participant.getAttendanceStatus() != AttendanceStatus.ATTENDED
                || participant.getAttendanceRecordedAt() == null) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "Atividade não encontrada");
        }

        if (!participant.isFeedHidden()) {
            participant.setFeedHidden(true);
            participantRepository.save(participant);
        }
    }

    @Transactional(readOnly = true)
    public FeedItemResponse postById(Long postId, String username) {
        Profile viewer = profile(username);
        if (postId == null || postId <= 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Publicação não encontrada");
        }
        SocialPost target = postRepository.findById(postId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Publicação não encontrada"));
        // Activity interaction records can contain hidden attendance; they are
        // never individually exposed through a social notification deep link.
        if (target.getActivityType() != null
                || userBlockService.isBlockedBetween(viewer, target.getAuthor())
                || !canViewPrivatePosts(viewer,target.getAuthor())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Publicação indisponível");
        }
        long likes = likeRepository.countByPostId(postId);
        long comments = commentRepository.countByPostId(postId);
        boolean liked = likeRepository.existsByPostIdAndProfileId(postId, viewer.getId());
        return postItem(target, Map.of(postId, likes), Map.of(postId, comments),
                liked ? Set.of(postId) : Set.of());
    }

    private boolean canViewPrivatePosts(Profile viewer,Profile author) {
        return author != null && viewer != null &&
          (!author.isPrivateProfile() || viewer.getId().equals(author.getId()) ||
            followRepository.existsByFollowerIdAndFollowingId(viewer.getId(),author.getId()));
    }

    /** Permanent authored publications, independent from expiring Stories and automatic activities. */
    /**
     * A game album is a filtered view of existing authored posts, never an
     * automatic feed publication. Only publicly shareable games are exposed.
     * Authors' profile privacy, mutual blocks and personal hides still apply.
     */
    @Transactional(readOnly = true)
    public List<FeedItemResponse> sessionMemories(Long sessionId, String viewerUsername) {
        Profile viewer = profile(viewerUsername);
        if (sessionId == null || sessionId <= 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Sessão indisponível");
        }
        Session session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Sessão indisponível"));
        if (!isPubliclyShareableSession(session)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Memórias indisponíveis");
        }
        // A session ID alone is not proof of attendance. Only the organiser
        // and confirmed members may contribute to the game album.
        Set<Long> eligibleAuthors = participantRepository
                .findBySessionIdAndStateOrderByJoinedAtAsc(sessionId,
                        com.example.desporto24.enumeration.ParticipantState.ACTIVE)
                .stream().map(p -> p.getProfile().getId()).collect(Collectors.toSet());
        if (session.getProfile() != null) eligibleAuthors.add(session.getProfile().getId());
        if (eligibleAuthors.isEmpty()) return List.of();
        // SQL filters outsider posts *before* applying the 30-item page cap;
        // otherwise strangers could crowd legitimate memories out of an album.
        List<SocialPost> candidates = postRepository.findSessionMemories(
                sessionId, eligibleAuthors, PageRequest.of(0, 30));
        if (candidates.isEmpty()) return List.of();
        Set<Long> hiddenIds = Set.of();
        if (hiddenFeedPosts != null) {
            Set<Long> ids = candidates.stream().map(SocialPost::getId).collect(Collectors.toSet());
            hiddenIds = hiddenFeedPosts.findByViewerIdAndPostIdIn(viewer.getId(), ids)
                    .stream().map(com.example.desporto24.model.social.HiddenFeedPost::getPostId)
                    .collect(Collectors.toSet());
        }
        Set<Long> personallyHidden = hiddenIds;
        List<SocialPost> visible = candidates.stream()
                .filter(post -> eligibleAuthors.contains(post.getAuthor().getId())
                        && !personallyHidden.contains(post.getId())
                        && !userBlockService.isBlockedBetween(viewer, post.getAuthor())
                        && canViewPrivatePosts(viewer, post.getAuthor()))
                .toList();
        if (visible.isEmpty()) return List.of();
        Set<Long> ids = visible.stream().map(SocialPost::getId).collect(Collectors.toSet());
        Map<Long, Long> likes = countsByPostId(likeRepository.countByPostIds(ids));
        Map<Long, Long> comments = countsByPostId(commentRepository.countByPostIds(ids));
        Set<Long> liked = likeRepository.findLikedPostIds(ids, viewer.getId());
        return visible.stream().map(post -> postItem(post, likes, comments, liked)).toList();
    }

    @Transactional(readOnly = true)
    public List<FeedItemResponse> profilePosts(String authorUsername, String viewerUsername, int page) {
        if (page < 0 || page > 1000) throw new IllegalArgumentException("Página inválida");
        Profile author = profile(authorUsername);
        Profile viewer = profile(viewerUsername);
        // A direct profile-post URL must honour blocks in either direction,
        // just as story deep links do.
        if (userBlockService.isBlockedBetween(viewer, author) ||
                !canViewPrivatePosts(viewer,author)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Publicações não encontradas");
        }
        List<SocialPost> posts = postRepository.findByAuthorIdAndActivityTypeIsNullOrderByCreatedAtDesc(
                author.getId(), PageRequest.of(page, 20));
        if (posts.isEmpty()) return List.of();
        Set<Long> ids = posts.stream().map(SocialPost::getId).collect(Collectors.toSet());
        Map<Long, Long> likeCounts = countsByPostId(likeRepository.countByPostIds(ids));
        Map<Long, Long> commentCounts = countsByPostId(commentRepository.countByPostIds(ids));
        Set<Long> likedPostIds = likeRepository.findLikedPostIds(ids, viewer.getId());
        return posts.stream().map(post ->
                postItem(post, likeCounts, commentCounts, likedPostIds)).toList();
    }

    @Transactional(readOnly = true)
    public List<FeedItemResponse> feed(String username) {
        Profile actor = profile(username);

        Set<Long> authorIds = new LinkedHashSet<>();
        authorIds.add(actor.getId());
        followRepository.findByFollowerIdOrderByCreatedAtDesc(actor.getId())
                .stream()
                .map(follow -> follow.getFollowing().getId())
                .forEach(authorIds::add);

        boolean discoveryFallback = authorIds.size() == 1;

        List<SocialPost> posts = discoveryFallback
                ? postRepository.findAllByOrderByCreatedAtDesc(
                        PageRequest.of(0, FEED_LIMIT))
                : postRepository.findFeedPosts(
                        authorIds,
                        PageRequest.of(0, FEED_LIMIT));

        // Filter expired games in SQL before pagination, without deleting feed history.
        Date now = Date.from(Instant.now());
        List<Session> sessions = discoveryFallback
                ? sessionRepository.findRecentPublicFeedSessions(
                        now, PageRequest.of(0, FEED_LIMIT))
                : sessionRepository.findPublicFeedSessions(
                        authorIds, now, PageRequest.of(0, FEED_LIMIT));

        List<SessionParticipant> attendedSessions =
                participantRepository.findPublicAttendanceFeed(
                        authorIds,
                        PageRequest.of(0, FEED_LIMIT)
                );

        // Blocking must apply across posts, created sessions and attendance entries,
        // including discovery fallback. Cache the decision once per author.
        Map<Long, Boolean> visibleAuthorIds = new HashMap<>();
        Predicate<Profile> visibleAuthor = author -> author != null
                && visibleAuthorIds.computeIfAbsent(author.getId(),
                        id -> !userBlockService.isBlockedBetween(actor, author));
        // Personal hides are not deletes and must be applied only to this viewer.
        Set<Long> hiddenIds = Set.of();
        if (hiddenFeedPosts != null && !posts.isEmpty()) {
            Set<Long> ids = posts.stream().map(SocialPost::getId).collect(Collectors.toSet());
            hiddenIds = hiddenFeedPosts.findByViewerIdAndPostIdIn(actor.getId(), ids)
                    .stream().map(com.example.desporto24.model.social.HiddenFeedPost::getPostId)
                    .collect(Collectors.toSet());
        }
        Set<Long> excludedPostIds = hiddenIds;
        posts = posts.stream()
                .filter(post -> visibleAuthor.test(post.getAuthor())
                        && canViewPrivatePosts(actor,post.getAuthor())
                        && !excludedPostIds.contains(post.getId()))
                .toList();
        sessions = sessions.stream().filter(session -> visibleAuthor.test(session.getProfile())).toList();
        attendedSessions = attendedSessions.stream()
                .filter(participant -> visibleAuthor.test(participant.getProfile())).toList();

        // Interaction backing posts never appear as separate feed entries.
        Set<Long> attendanceSessionIds = attendedSessions.stream()
                .map(participant -> participant.getSession().getId())
                .collect(Collectors.toSet());
        Map<String, SocialPost> activityPosts = attendanceSessionIds.isEmpty()
                ? Map.of()
                : postRepository.findByActivityTypeAndSessionIdIn(
                        "SESSION_ATTENDED", attendanceSessionIds).stream()
                  .collect(Collectors.toMap(
                        post -> post.getAuthor().getId() + ":" + post.getSession().getId(),
                        Function.identity()));

        Set<Long> postIds = posts.stream()
                .map(SocialPost::getId)
                .collect(Collectors.toSet());
        activityPosts.values().stream().map(SocialPost::getId).forEach(postIds::add);
        Map<Long, Long> likeCounts = countsByPostId(
                postIds.isEmpty() ? List.of() : likeRepository.countByPostIds(postIds));
        Map<Long, Long> commentCounts = countsByPostId(
                postIds.isEmpty() ? List.of() : commentRepository.countByPostIds(postIds));
        Set<Long> likedPostIds = postIds.isEmpty()
                ? Set.of()
                : likeRepository.findLikedPostIds(postIds, actor.getId());

        List<FeedItemResponse> items = new ArrayList<>();
        posts.stream()
                .map(post -> postItem(post, likeCounts, commentCounts, likedPostIds))
                .forEach(items::add);
        sessions.stream().map(this::sessionItem).forEach(items::add);
        Map<String, GameResult> results = gameResults(attendedSessions);
        attendedSessions.stream()
                .map(participant -> attendanceItem(participant, activityPosts, likeCounts, commentCounts, likedPostIds,
                        results.get(participant.getProfile().getId() + ":" + participant.getSession().getId())))
                .forEach(items::add);

        return items.stream()
                .sorted((left, right) -> right.createdAt().compareTo(left.createdAt()))
                .limit(FEED_LIMIT)
                .toList();
    }

    /** Return only a relative authorized route for protected objects; never disclose their storage keys. */
    private static String deliveredMediaUrl(SocialPost post, String key, String slot, String publicUrl) {
        return com.example.desporto24.storage.PrivateProfileMediaStorage.isPrivateKey(key)
                ? "/api/profile-media/posts/" + post.getId() + "/" + slot
                : publicUrl;
    }

    private FeedItemResponse postItem(SocialPost post, Profile viewer) {
        return postItem(post, Map.of(), Map.of(), Set.of());
    }

    private FeedItemResponse postItem(
            SocialPost post,
            Map<Long, Long> likeCounts,
            Map<Long, Long> commentCounts,
            Set<Long> likedPostIds) {
        Profile author = post.getAuthor();
        Session linkedSession = post.getSession();
        if (!isPubliclyShareableSession(linkedSession)) {
            linkedSession = null;
        }

        return new FeedItemResponse(
                "POST",
                post.getId(),
                author.getUsername(),
                displayName(author),
                author.getProfilePicUrl(),
                post.getContent(),
                deliveredMediaUrl(post,post.getImageStorageKey(),"image",post.getImageUrl()),
                post.getCreatedAt(),
                linkedSession == null ? null : linkedSession.getId(),
                linkedSession == null ? null : linkedSession.getSport(),
                linkedSession == null ? null : linkedSession.getCity(),
                linkedSession == null || linkedSession.getGameDate() == null
                        ? null : linkedSession.getGameDate().toInstant(),
                likeCounts.getOrDefault(post.getId(), 0L),
                likedPostIds.contains(post.getId()),
                commentCounts.getOrDefault(post.getId(), 0L),
                publicSessionImage(linkedSession),
                deliveredMediaUrl(post,post.getVideoStorageKey(),"video",post.getVideoUrl()),
                post.isHideLikers(),
                post.getExtraMedia() == null ? java.util.List.of() : post.getExtraMedia().stream()
                     .map(asset -> {
                        int index=post.getExtraMedia().indexOf(asset);
                        return new com.example.desporto24.model.dto.social.PublicPostMediaResponse(
                          deliveredMediaUrl(post,asset.getStorageKey(),"extra-"+index,asset.getUrl()),
                          asset.getMimeType());
                    }).toList(),
                post.getLocationLabel()
        );
    }

    private Map<Long, Long> countsByPostId(List<Object[]> rows) {
        return rows.stream().collect(Collectors.toMap(
                row -> (Long) row[0],
                row -> (Long) row[1]
        ));
    }

    private FeedItemResponse sessionItem(Session session) {
        Profile author = session.getProfile();
        Instant createdAt = session.getCreated_at() == null
                ? (session.getUpdatedAt() == null ? Instant.now() : session.getUpdatedAt())
                : session.getCreated_at().toInstant();

        return new FeedItemResponse(
                "SESSION_CREATED",
                null,
                author == null ? session.getUsername() : author.getUsername(),
                author == null ? session.getUsername() : displayName(author),
                author == null ? null : author.getProfilePicUrl(),
                null,
                null,
                createdAt,
                session.getId(),
                session.getSport(),
                session.getCity(),
                session.getGameDate() == null ? null : session.getGameDate().toInstant(),
                0,
                false,
                0,
                publicSessionImage(session),
                null,
                false
        );
    }

    private FeedItemResponse attendanceItem(
            SessionParticipant participant, Map<String, SocialPost> activityPosts,
            Map<Long, Long> likeCounts, Map<Long, Long> commentCounts, Set<Long> likedPostIds,
            GameResult result) {
        Profile author = participant.getProfile();
        Session session = participant.getSession();
        SocialPost activityPost = activityPosts.get(author.getId() + ":" + session.getId());
        Long activityPostId = activityPost == null ? null : activityPost.getId();

        return new FeedItemResponse(
                "SESSION_ATTENDED",
                activityPostId,
                author.getUsername(),
                displayName(author),
                author.getProfilePicUrl(),
                null,
                null,
                participant.getAttendanceRecordedAt(),
                session.getId(),
                session.getSport(),
                session.getCity(),
                session.getGameDate() == null
                        ? null
                        : session.getGameDate().toInstant(),
                activityPostId == null ? 0 : likeCounts.getOrDefault(activityPostId, 0L),
                activityPostId != null && likedPostIds.contains(activityPostId),
                activityPostId == null ? 0 : commentCounts.getOrDefault(activityPostId, 0L),
                publicSessionImage(session),
                null,
                activityPost != null && activityPost.isHideLikers(),
                java.util.List.of(),
                null,
                result == null ? null : result.scoreFor(),
                result == null ? null : result.scoreAgainst(),
                result == null ? null : result.outcome(),
                result != null && result.mvp()
        );
    }

    /** Materializes the interaction backing post only when someone interacts. */
    public Long ensureAttendancePost(Long sessionId, String attendeeUsername, String viewerUsername) {
        profile(viewerUsername);
        Profile attendee = profile(attendeeUsername);
        Session session = resolvePublicSession(sessionId);
        SessionParticipant participant = participantRepository
                .findBySessionIdAndProfileId(sessionId, attendee.getId())
                .orElseThrow(() -> new AccessDeniedException("Atividade não disponível"));
        if (participant.getAttendanceStatus() != AttendanceStatus.ATTENDED
                || participant.getAttendanceRecordedAt() == null
                || participant.isFeedHidden()) {
            throw new AccessDeniedException("Atividade não disponível");
        }
        return postRepository.findByActivityTypeAndAuthorIdAndSessionId(
                        "SESSION_ATTENDED", attendee.getId(), sessionId)
                .orElseGet(() -> postRepository.save(SocialPost.builder()
                        .activityType("SESSION_ATTENDED")
                        .author(attendee)
                        .session(session)
                        .content("Atividade realizada")
                        .createdAt(participant.getAttendanceRecordedAt())
                        .build()))
                .getId();
    }

    private Session resolvePublicSession(Long sessionId) {
        if (sessionId == null) {
            return null;
        }
        Session session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new IllegalArgumentException("Sessão não encontrada"));
        if (!isPubliclyShareableSession(session)) {
            throw new AccessDeniedException("Não é possível partilhar esta sessão no feed");
        }
        return session;
    }

    static String publicSessionImage(Session session) {
        if (!isPubliclyShareableSession(session)
                || session.getGamePhoto() == null
                || session.getGamePhoto().isBlank()) {
            return null;
        }
        return session.getGamePhoto();
    }

    static boolean isPubliclyShareableSession(Session session) {
        if (session == null
                || Boolean.TRUE.equals(session.getPrivateGame())
                || Boolean.FALSE.equals(session.getEnabled())) {
            return false;
        }
        return session.getAudience() == SessionAudience.PUBLIC
                || (session.getAudience() == null && session.getCommunity() == null);
    }

    private String storageKey(URI uri) {
        String path = uri.getPath();
        if (path == null || path.isBlank()) {
            return null;
        }

        int index = path.indexOf("/posts/");
        if (index >= 0) {
            return path.substring(index + 1);
        }

        index = path.indexOf("posts/");
        if (index >= 0) {
            return path.substring(index);
        }

        return path.startsWith("/") ? path.substring(1) : path;
    }

    private String displayName(Profile profile) {
        if (profile.getNickname() != null && !profile.getNickname().isBlank()) {
            return profile.getNickname();
        }
        if (profile.getFullName() != null && !profile.getFullName().isBlank()) {
            return profile.getFullName();
        }
        return profile.getUsername();
    }

    private Profile profile(String username) {
        return profileRepository.findUserByUsernameIgnoreCase(username)
                .orElseThrow(() -> new UserNotFoundException(NO_USER_FOUND_BY_USERNAME));
    }
}
