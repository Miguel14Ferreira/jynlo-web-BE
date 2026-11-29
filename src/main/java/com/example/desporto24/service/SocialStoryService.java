package com.example.desporto24.service;

import com.example.desporto24.enumeration.CommunityRole;
import com.example.desporto24.enumeration.CommunityVisibility;
import com.example.desporto24.model.Profile;
import com.example.desporto24.model.community.Community;
import com.example.desporto24.model.community.CommunityMember;
import com.example.desporto24.model.team.SportsTeam;
import com.example.desporto24.model.dto.social.StoryResponse;
import com.example.desporto24.model.social.SocialStory;
import com.example.desporto24.model.social.SocialStoryLike;
import com.example.desporto24.model.social.SocialStoryReply;
import com.example.desporto24.repository.social.SocialStoryReplyRepository;
import com.example.desporto24.repository.social.SocialStoryLikeRepository;
import com.example.desporto24.enumeration.NotificationType;
import org.springframework.context.ApplicationEventPublisher;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.FriendRepository;
import com.example.desporto24.repository.community.CommunityMemberRepository;
import com.example.desporto24.repository.community.CommunityRepository;
import com.example.desporto24.repository.social.ProfileFollowRepository;
import com.example.desporto24.repository.social.SocialStoryRepository;
import com.example.desporto24.repository.social.SocialStoryViewRepository;
import com.example.desporto24.storage.MediaStorage;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.HashMap;
import java.util.stream.Collectors;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class SocialStoryService {
    private static final int FEED_LIMIT = 100;
    private final SocialStoryRepository stories;
    private final SocialStoryLikeRepository likes;
    private final SocialStoryReplyRepository replies;
    private final SocialStoryViewRepository views;
    private final ApplicationEventPublisher events;
    private final UserBlockService userBlockService;
    private final ProfileRepository profiles;
    private final FriendRepository friends;
    private final CommunityRepository communities;
    private final CommunityMemberRepository memberships;
    private final ProfileFollowRepository follows;
    private final MediaStorage storage;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.example.desporto24.repository.community.CommunityFollowRepository followedCommunities;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.example.desporto24.repository.team.SportsTeamFollowRepository teamFollowers;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.example.desporto24.repository.team.SportsTeamRepository teams;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.example.desporto24.repository.team.SportsTeamMemberRepository teamMembers;

    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.example.desporto24.storage.PrivateProfileMediaStorage privateMedia;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private ProfileMediaDeletionOutbox mediaDeletionOutbox;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.example.desporto24.repository.social.StoryHighlightRepository highlights;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.example.desporto24.repository.social.StoryHighlightItemRepository highlightItems;

    public static final int MAX_HIGHLIGHTS = 20, MAX_HIGHLIGHT_STORIES = 50;
    public record HighlightSummary(Long id, String title, String coverUrl, boolean coverVideo, long count) {}
    public record HighlightDetail(Long id, String title, String ownerUsername, boolean canEdit, List<StoryResponse> stories) {}

    private Profile highlightOwnerVisibleTo(String ownerUsername, Profile viewer) {
        Profile owner = profiles.findUserByUsernameIgnoreCase(ownerUsername)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Perfil não encontrado"));
        if (userBlockService.isBlockedBetween(viewer, owner) || !canViewPersonalStories(viewer, owner))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Perfil não encontrado");
        return owner;
    }

    private void requireHighlights() {
        if (highlights == null || highlightItems == null)
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Destaques indisponíveis");
    }

    private static String highlightTitle(String raw) {
        String title = raw == null ? "" : raw.strip().replaceAll("\\s+", " ");
        if (title.isEmpty() || title.length() > 40 || title.codePoints().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("O nome do destaque pode ter até 40 caracteres");
        return title;
    }

    /** Profile highlights, visible to whoever can see the author's personal Stories. */
    @Transactional(readOnly = true)
    public List<HighlightSummary> profileHighlights(String ownerUsername, String username) {
        requireHighlights();
        Profile viewer = actor(username);
        Profile owner = highlightOwnerVisibleTo(ownerUsername, viewer);
        return highlights.findByProfileIdOrderByCreatedAtAsc(owner.getId()).stream().map(h -> {
            List<com.example.desporto24.model.social.StoryHighlightItem> items = highlightItems.findByHighlightIdOrderByCreatedAtAsc(h.getId());
            SocialStory cover = items.isEmpty() ? null : stories.findById(items.get(items.size() - 1).getStoryId()).orElse(null);
            String coverUrl = cover == null ? null
                    : com.example.desporto24.storage.PrivateProfileMediaStorage.isPrivateKey(cover.getMediaStorageKey())
                    ? "/api/profile-media/stories/" + cover.getId() : cover.getMediaUrl();
            return new HighlightSummary(h.getId(), h.getTitle(), coverUrl, cover != null && cover.isVideo(), items.size());
        }).filter(h -> h.count() > 0).toList();
    }

    @Transactional(readOnly = true)
    public HighlightDetail highlight(Long highlightId, String username) {
        requireHighlights();
        Profile viewer = actor(username);
        var highlight = highlights.findById(highlightId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Destaque não encontrado"));
        Profile owner = profiles.findById(highlight.getProfileId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Destaque não encontrado"));
        highlightOwnerVisibleTo(owner.getUsername(), viewer);
        List<StoryResponse> list = highlightItems.findByHighlightIdOrderByCreatedAtAsc(highlightId).stream()
                .map(item -> stories.findById(item.getStoryId()).orElse(null))
                .filter(java.util.Objects::nonNull)
                .filter(story -> story.getAuthor().getId().equals(owner.getId()) && story.getCommunity() == null && story.getTeam() == null)
                .map(story -> response(story, viewer)).toList();
        return new HighlightDetail(highlight.getId(), highlight.getTitle(), owner.getUsername(),
                owner.getId().equals(viewer.getId()), list);
    }

    /** Adds one of the author's own personal Stories to a highlight (a new one when highlightId is null). */
    @Transactional
    public HighlightSummary addToHighlight(String username, Long highlightId, String newTitle, Long storyId) {
        requireHighlights();
        Profile actor = actor(username);
        SocialStory story = stories.findById(storyId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Story não encontrada"));
        if (!story.getAuthor().getId().equals(actor.getId()) || story.getCommunity() != null || story.getTeam() != null)
            throw new AccessDeniedException("Só podes destacar as tuas Stories pessoais");
        com.example.desporto24.model.social.StoryHighlight highlight;
        if (highlightId == null) {
            if (highlights.countByProfileId(actor.getId()) >= MAX_HIGHLIGHTS)
                throw new IllegalArgumentException("Podes ter até " + MAX_HIGHLIGHTS + " destaques");
            highlight = new com.example.desporto24.model.social.StoryHighlight();
            highlight.setProfileId(actor.getId());
            highlight.setTitle(highlightTitle(newTitle));
            highlight.setCreatedAt(Instant.now());
            highlight = highlights.save(highlight);
        } else {
            highlight = highlights.findById(highlightId)
                    .filter(h -> h.getProfileId().equals(actor.getId()))
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Destaque não encontrado"));
        }
        if (!highlightItems.existsByHighlightIdAndStoryId(highlight.getId(), story.getId())) {
            if (highlightItems.countByHighlightId(highlight.getId()) >= MAX_HIGHLIGHT_STORIES)
                throw new IllegalArgumentException("Cada destaque pode ter até " + MAX_HIGHLIGHT_STORIES + " Stories");
            var item = new com.example.desporto24.model.social.StoryHighlightItem();
            item.setHighlightId(highlight.getId());
            item.setStoryId(story.getId());
            item.setCreatedAt(Instant.now());
            highlightItems.save(item);
        }
        long count = highlightItems.countByHighlightId(highlight.getId());
        return new HighlightSummary(highlight.getId(), highlight.getTitle(), null, story.isVideo(), count);
    }

    @Transactional
    public void removeFromHighlight(String username, Long highlightId, Long storyId) {
        requireHighlights();
        Profile actor = actor(username);
        highlights.findById(highlightId).filter(h -> h.getProfileId().equals(actor.getId()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Destaque não encontrado"));
        highlightItems.deleteByHighlightIdAndStoryId(highlightId, storyId);
        if (highlightItems.countByHighlightId(highlightId) == 0) highlights.deleteById(highlightId);
    }

    @Transactional
    public void deleteHighlight(String username, Long highlightId) {
        requireHighlights();
        Profile actor = actor(username);
        highlights.findById(highlightId).filter(h -> h.getProfileId().equals(actor.getId()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Destaque não encontrado"));
        // Expired Stories that are no longer kept anywhere are removed by the hourly cleanup.
        highlightItems.deleteByHighlightId(highlightId);
        highlights.deleteById(highlightId);
    }

    @Transactional(readOnly = true)
    public List<HighlightSummary> myHighlights(String username) {
        return profileHighlights(username, username);
    }

    private boolean canViewPersonalStories(Profile viewer,Profile author) {
        return !author.isPrivateProfile() || viewer.getId().equals(author.getId())
          || follows.existsByFollowerIdAndFollowingId(viewer.getId(),author.getId());
    }

    @Transactional(readOnly = true)
    public List<StoryResponse> feed(String username) {
        Profile actor = actor(username);
        Set<Long> authors = new LinkedHashSet<>();
        authors.add(actor.getId());
        follows.findByFollowerIdOrderByCreatedAtDesc(actor.getId())
                .forEach(follow -> authors.add(follow.getFollowing().getId()));

        Set<Long> groups = new LinkedHashSet<>();
        memberships.findByProfileIdOrderByJoinedAtDesc(actor.getId())
                .forEach(member -> {
                    if (member.getCommunity().getVisibility() == CommunityVisibility.PUBLIC) {
                        groups.add(member.getCommunity().getId());
                    }
                });
        communities.findByOwnerId(actor.getId()).stream()
                .filter(group -> group.getVisibility() == CommunityVisibility.PUBLIC)
                .forEach(group -> groups.add(group.getId()));
        // A follow is a public subscription, not membership: subscribed
        // community Stories join the discovery rail, never private content.
        if (followedCommunities != null) {
            groups.addAll(followedCommunities.followedPublicCommunityIds(actor.getId()));
        }
        Set<Long> teamIds = new LinkedHashSet<>();
        if (teams != null && teamFollowers != null && teamMembers != null) {
            teams.findByOwnerIdOrderByIdDesc(actor.getId()).forEach(team -> teamIds.add(team.getId()));
            teamMembers.findByProfileIdAndStatusOrderByIdDesc(actor.getId(),
                com.example.desporto24.model.team.SportsTeamMember.Status.ACTIVE)
                .forEach(member -> teamIds.add(member.getTeam().getId()));
            teamIds.addAll(teamFollowers.followedTeamIds(actor.getId()));
        }
        if (teamIds.isEmpty()) teamIds.add(-1L);
        // Avoid passing an empty collection into JPQL IN on different databases.
        if (groups.isEmpty()) groups.add(-1L);
        Set<Long> blockedAuthors = new LinkedHashSet<>(userBlockService.blockedProfileIds(actor));
        // JPQL IN must never receive an empty collection.
        if (blockedAuthors.isEmpty()) blockedAuthors.add(-1L);
        authors.removeAll(blockedAuthors);
        return responses(stories.findActiveFeed(
                Instant.now(), authors, groups, teamIds, blockedAuthors, PageRequest.of(0, FEED_LIMIT))
                .stream().filter(story -> story.getCommunity() != null || story.getTeam() != null ||
                  canViewPersonalStories(actor,story.getAuthor())).toList(), actor);
    }

    @Transactional(readOnly = true)
    public List<StoryResponse> mine(String username) {
        Profile actor = actor(username);
        return responses(stories.findTop20ByAuthorIdAndExpiresAtAfterOrderByCreatedAtDesc(actor.getId(), Instant.now()), actor);
    }

    /** Personal active Stories visible from the author's profile, even without following. */
    @Transactional(readOnly = true)
    public List<StoryResponse> profileStories(String authorUsername, String viewerUsername) {
        Profile viewer = actor(viewerUsername);
        Profile author = profiles.findUserByUsernameIgnoreCase(authorUsername)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Perfil indisponível"));
        if (userBlockService.isBlockedBetween(viewer, author) ||
            !canViewPersonalStories(viewer,author))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Stories indisponíveis");
        return responses(stories.findTop20ByAuthorIdAndExpiresAtAfterOrderByCreatedAtDesc(
                author.getId(), Instant.now()).stream().filter(story -> story.getCommunity() == null).toList(), viewer);
    }

    @Transactional(readOnly = true)
    public StoryResponse view(Long id, String username) {
        Profile actor = actor(username);
        SocialStory story = visibleStory(id, actor);
        return response(story, actor);
    }

    /** Record a unique, authenticated view after the client actually renders media.
     * The endpoint does not return private audience details.
     */
    @Transactional
    public void recordView(Long storyId,String username) {
        Profile viewer = actor(username);
        SocialStory story = visibleStory(storyId,viewer);
        if (!story.getAuthor().getId().equals(viewer.getId()))
            views.recordUniqueView(story.getId(),viewer.getId());
    }

    public record StoryViewerInfo(String username,String displayName,String avatarUrl,Instant viewedAt) {}
    public record StoryAudience(long viewCount,List<StoryViewerInfo> viewers) {}

    /** Community moderators may delete Stories but cannot inspect a creator's audience. */
    @Transactional(readOnly = true)
    public StoryAudience audience(Long storyId,String username) {
        Profile viewer = actor(username);
        SocialStory story = activeStory(storyId);
        if (!story.getAuthor().getId().equals(viewer.getId()))
            throw new AccessDeniedException("Só o autor pode consultar as visualizações da Story");
        Set<Long> blockedIds = new LinkedHashSet<>(userBlockService.blockedProfileIds(viewer));
        List<StoryViewerInfo> audience = views.recentViewers(storyId,PageRequest.of(0,100))
          .stream().filter(item -> !blockedIds.contains(item.getProfile().getId()))
          .map(item -> {
              Profile person=item.getProfile();
              String name=person.getNickname()!=null&&!person.getNickname().isBlank()
                  ?person.getNickname():person.getUsername();
              return new StoryViewerInfo(person.getUsername(),name,person.getProfilePicUrl(),item.getViewedAt());
          }).toList();
        return new StoryAudience(views.countByStoryId(storyId),audience);
    }

    @Transactional
    public StoryResponse create(String username, Long communityId, String caption,
                                MultipartFile image, MultipartFile video) {
        return create(username, communityId, caption, image, video, null, null, null, null, false);
    }

    @Transactional
    public StoryResponse create(String username, Long communityId, String caption,
                                MultipartFile image, MultipartFile video,
                                String position, String scale, String style) {
        return create(username, communityId, caption, image, video, position, scale, style, null, false);
    }

    @Transactional
    public StoryResponse create(String username, Long communityId, String caption,
                                MultipartFile image, MultipartFile video,
                                String position, String scale, String style,
                                String altText, boolean showTime) {
        return create(username, communityId, caption, image, video,
                position, scale, style, altText, showTime, null, null);
    }

    @Transactional
    public StoryResponse create(String username, Long communityId, String caption,
                                MultipartFile image, MultipartFile video,
                                String position, String scale, String style,
                                String altText, boolean showTime,
                                String locationLabel, String taggedUsernames) {
        return create(username, communityId, caption, image, video, position, scale, style,
                altText, showTime, locationLabel, taggedUsernames, null, null, null, null);
    }

    @Transactional
    public StoryResponse create(String username, Long communityId, String caption,
                                MultipartFile image, MultipartFile video,
                                String position, String scale, String style,
                                String altText, boolean showTime,
                                String locationLabel, String taggedUsernames,
                                Double textX, Double textY, Double textRotation, Double textZoom) {
        return create(username, communityId, caption, image, video, position, scale, style,
                altText, showTime, locationLabel, taggedUsernames,
                textX, textY, textRotation, textZoom, null, null, null);
    }

    @Transactional
    public StoryResponse create(String username, Long communityId, String caption,
                                MultipartFile image, MultipartFile video,
                                String position, String scale, String style,
                                String altText, boolean showTime,
                                String locationLabel, String taggedUsernames,
                                Double textX, Double textY, Double textRotation, Double textZoom,
                                String textColor, String textBackground, String textFont) {
        return create(username,communityId,null,caption,image,video,position,scale,style,altText,showTime,
                locationLabel,taggedUsernames,textX,textY,textRotation,textZoom,
                textColor,textBackground,textFont);
    }

    /** Only the owner can publish publicly as this permanent team. */
    @Transactional
    public StoryResponse create(String username, Long communityId, Long teamId, String caption,
                                MultipartFile image, MultipartFile video,
                                String position, String scale, String style,
                                String altText, boolean showTime,
                                String locationLabel, String taggedUsernames,
                                Double textX, Double textY, Double textRotation, Double textZoom,
                                String textColor, String textBackground, String textFont) {
        Profile actor = actor(username);
        if (communityId != null && teamId != null)
            throw new IllegalArgumentException("A Story só pode pertencer a uma entidade.");
        SportsTeam team = null;
        if (teamId != null) {
            if (teams == null)
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Equipas indisponíveis");
            team = teams.findById(teamId).orElseThrow(() ->
                    new ResponseStatusException(HttpStatus.NOT_FOUND, "Equipa não encontrada"));
            if (!team.getOwner().getId().equals(actor.getId())
                    && !(team.isMembersCanPost() && activeTeamMember(team, actor)))
                throw new AccessDeniedException("Só o responsável pode publicar Stories nesta equipa");
        }
        String safeTextColor = allowedStoryOption(textColor,
                Set.of("white", "black", "yellow", "mint", "pink", "blue"), "white");
        String safeTextBackground = allowedStoryOption(textBackground,
                Set.of("dark", "light", "none"), "dark");
        String safeTextFont = allowedStoryOption(textFont,
                Set.of("modern", "classic", "mono"), "modern");
        if (!isValidPlacement(textX, 0, 100) || !isValidPlacement(textY, 0, 100)
                || !isValidPlacement(textRotation, -3600, 3600)
                || !isValidPlacement(textZoom, .5, 3))
            throw new IllegalArgumentException("Invalid Story text geometry");
        String safeLocation = locationLabel == null ? "" : locationLabel.trim();
        if (safeLocation.length() > 160) throw new IllegalArgumentException("Story location is too long");
        String safeTags = taggedUsernames == null ? "" : taggedUsernames.trim();
        if (safeTags.length() > 500) throw new IllegalArgumentException("Too many Story tags");
        Set<String> tags = new LinkedHashSet<>();
        for (String tag : safeTags.isBlank() ? new String[0] : safeTags.split(",")) {
            String normalized = tag.trim().replaceFirst("^@", "").toLowerCase(java.util.Locale.ROOT);
            if (!normalized.matches("[a-z0-9_.-]{2,45}") || !tags.add(normalized) || tags.size() > 5)
                throw new IllegalArgumentException("Invalid Story profile tag");
            Profile target = profiles.findUserByUsernameIgnoreCase(normalized)
                    .orElseThrow(() -> new IllegalArgumentException("Tagged profile not found"));
            if (userBlockService.isBlockedBetween(actor, target))
                throw new AccessDeniedException("Cannot tag a blocked profile");
            // Users may tag other discoverable profiles, not only friends.
            // Blocking restrictions remain enforced on the server.
        }
        String serializedTags = String.join(",", tags);
        String safePosition = allowedStoryOption(position, Set.of("top", "center", "bottom"), "bottom");
        String safeScale = allowedStoryOption(scale, Set.of("small", "medium", "large"), "medium");
        String safeStyle = allowedStoryOption(style, Set.of("plain", "pill"), "pill");
        String safeAlt = altText == null ? null : altText.trim();
        if (safeAlt != null && safeAlt.length() > 350) {
            throw new IllegalArgumentException("Story alternative text must not exceed 350 characters");
        }
        boolean hasImage = image != null && !image.isEmpty();
        boolean hasVideo = video != null && !video.isEmpty();
        if (hasImage == hasVideo) {
            throw new IllegalArgumentException("Choose exactly one photo or video");
        }
        String text = caption == null ? "" : caption.trim();
        if (text.length() > 180) {
            throw new IllegalArgumentException("Story text must not exceed 180 characters");
        }
        Community group = null;
        if (communityId != null) {
            group = communities.findById(communityId).orElseThrow(() ->
                    new ResponseStatusException(HttpStatus.NOT_FOUND, "Community not found"));
            boolean memberMayPost = group.isMembersCanPost() && isMemberOrOwner(group, actor);
            if (!canManage(group, actor) && !memberMayPost) {
                throw new AccessDeniedException("Só os organizadores podem publicar Stories nesta comunidade");
            }
            // Media storage serves public URLs; do not leak PRIVATE community stories.
            // Private group stories require an authenticated media delivery mechanism.
            if (group.getVisibility() != CommunityVisibility.PUBLIC) {
                throw new AccessDeniedException("Private community stories are not available yet");
            }
        }
        boolean protectedStory = group == null && team == null && actor.isPrivateProfile();
        if (protectedStory && (privateMedia == null || !privateMedia.isConfigured()))
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Protected media unavailable");
        String objectKey;
        URI uri;
        if (protectedStory) {
            objectKey = privateMedia.store("stories", actor.getId(), hasVideo ? video : image, hasVideo);
            // The response mapper substitutes the authenticated URL once the story ID exists.
            uri = URI.create("/api/profile-media/stories/pending");
        } else {
            String key = "stories/" + actor.getId() + "/" + UUID.randomUUID();
            uri = hasVideo ? storage.storeVideo(key, video) : storage.store(key, image);
            objectKey = storageKey(uri);
        }
        Instant now = Instant.now();
        try {
            SocialStory story = stories.save(SocialStory.builder()
                    .author(actor).community(group).team(team).caption(text)
                    .textPosition(safePosition).textScale(safeScale).textStyle(safeStyle)
                    .textX(textX).textY(textY).textRotation(textRotation).textZoom(textZoom)
                    .textColor(safeTextColor).textBackground(safeTextBackground).textFont(safeTextFont)
                    .altText(safeAlt == null || safeAlt.isBlank() ? null : safeAlt)
                    .locationLabel(safeLocation.isBlank() ? null : safeLocation)
                    .taggedUsernames(serializedTags.isBlank() ? null : serializedTags)
                    .showTime(showTime)
                    .mediaUrl(uri.toString()).mediaStorageKey(objectKey)
                    .video(hasVideo).createdAt(now).expiresAt(now.plus(24, ChronoUnit.HOURS))
                    .build());
            if (protectedStory) {
                story.setMediaUrl("/api/profile-media/stories/" + story.getId());
                stories.saveAndFlush(story);
            }
            return response(story, actor);
        } catch (RuntimeException ex) {
            if (protectedStory) privateMedia.delete(objectKey);
            else storage.delete(objectKey);
            throw ex;
        }
    }

    @Transactional
    public StoryResponse like(Long id, String username) {
        Profile viewer = actor(username);
        SocialStory story = visibleStoryForInteraction(id, viewer);
        if (!likes.existsByStoryIdAndProfileId(id, viewer.getId())) {
            likes.save(SocialStoryLike.builder().story(story).profile(viewer)
                    .createdAt(Instant.now()).build());
            notifyAuthor(story, viewer, NotificationType.SOCIAL_STORY_LIKED,
                    viewer.getUsername() + " gostou da tua Story.");
        }
        return response(story, viewer);
    }

    @Transactional
    public StoryResponse unlike(Long id, String username) {
        Profile viewer = actor(username);
        SocialStory story = visibleStoryForInteraction(id, viewer);
        likes.deleteByStoryIdAndProfileId(id, viewer.getId());
        return response(story, viewer);
    }

    /**
     * A story reply is private: notify the author only. Never publish it as
     * a public comment or attach it to the story response/feed.
     */
    @Transactional
    public void reply(Long id, String username, String content) {
        Profile viewer = actor(username);
        SocialStory story = visibleStory(id, viewer);
        if (content == null || content.trim().isEmpty() || content.trim().length() > 500) {
            throw new IllegalArgumentException("A resposta deve ter entre 1 e 500 caracteres.");
        }
        if (viewer.getId().equals(story.getAuthor().getId())) {
            throw new IllegalArgumentException("Não podes responder à tua própria Story.");
        }
        userBlockService.ensureInteractionAllowed(viewer, story.getAuthor());
        // The private reply is durable even if notifications are disabled.
        replies.save(SocialStoryReply.builder().storyId(story.getId()).sender(viewer)
                .recipient(story.getAuthor()).content(content.trim())
                .createdAt(Instant.now()).build());
        notifyAuthor(story, viewer, NotificationType.SOCIAL_STORY_REPLIED,
                viewer.getUsername() + " respondeu à tua Story: " + content.trim());
    }

    public record PrivateReply(Long id, Long storyId, String senderUsername,
                               String content, Instant createdAt) {}

    @Transactional(readOnly = true)
    public List<PrivateReply> myPrivateReplies(String username, int page) {
        if (page < 0 || page > 1000) throw new IllegalArgumentException("Página inválida");
        Profile recipient = actor(username);
        Set<Long> blockedIds = new LinkedHashSet<>(userBlockService.blockedProfileIds(recipient));
        // Never pass an empty collection to JPQL IN/NOT IN.
        if (blockedIds.isEmpty()) blockedIds.add(-1L);
        return replies.findVisibleReplies(recipient.getId(), blockedIds, PageRequest.of(page, 20))
                .stream().map(reply -> new PrivateReply(reply.getId(), reply.getStoryId(),
                        reply.getSender().getUsername(), reply.getContent(),
                        reply.getCreatedAt())).toList();
    }

    private void notifyAuthor(SocialStory story, Profile viewer, NotificationType type, String message) {
        // The event is handled only AFTER a successful DB commit, in a separate
        // transaction; delivery failures cannot roll back a Story reply or like.
        events.publishEvent(new SocialStoryNotificationDispatcher.StoryNotice(
                story.getId(), story.getAuthor().getUsername(),
                viewer.getUsername(), type, message));
    }

    private SocialStory visibleStoryForInteraction(Long id, Profile viewer) {
        SocialStory story = stories.findByIdForInteraction(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Story not found"));
        return validateStoryVisibility(story, viewer);
    }

    private SocialStory visibleStory(Long id, Profile viewer) {
        return validateStoryVisibility(activeStory(id), viewer);
    }

    private SocialStory validateStoryVisibility(SocialStory story, Profile viewer) {
        if (!story.getExpiresAt().isAfter(Instant.now())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Story expired");
        }
        // Deep links must not expose Stories from profiles blocked in either direction.
        if (userBlockService.isBlockedBetween(viewer, story.getAuthor())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Story not found");
        }
        if (story.getCommunity() == null && story.getTeam() == null && !canViewPersonalStories(viewer,story.getAuthor()))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Story not found");
        if (story.getCommunity() != null &&
                story.getCommunity().getVisibility() != CommunityVisibility.PUBLIC &&
                !isMemberOrOwner(story.getCommunity(), viewer)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Story not found");
        }
        return story;
    }

    /** Protected personal stories must be removed from their private bucket. */
    private void deleteStoryMedia(String key) {
        if (com.example.desporto24.storage.PrivateProfileMediaStorage.isPrivateKey(key)) {
            if (privateMedia == null || !privateMedia.isConfigured())
                throw new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                        "Protected story storage unavailable");
            privateMedia.delete(key);
        } else {
            storage.delete(key);
        }
    }

    @Transactional
    public void delete(Long id, String username) {
        Profile actor = actor(username);
        SocialStory story = activeStory(id);
        if (!story.getAuthor().getId().equals(actor.getId())
                && (story.getCommunity() == null || !canManage(story.getCommunity(), actor))
                && (story.getTeam() == null || !story.getTeam().getOwner().getId().equals(actor.getId()))) {
            throw new AccessDeniedException("Cannot delete another person's story");
        }
        String mediaKey=story.getMediaStorageKey();
        if (com.example.desporto24.storage.PrivateProfileMediaStorage.isPrivateKey(mediaKey)
                && (privateMedia == null || !privateMedia.isConfigured()))
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Protected story storage unavailable");
        if (mediaDeletionOutbox == null)
            throw new IllegalStateException("Durable Story media cleanup is not configured");
        stories.delete(story);
        stories.flush();
        // Persist the cleanup row in the same transaction as Story deletion.
        mediaDeletionOutbox.enqueue(mediaKey);
    }

    // Expiration is enforced on every read, even if scheduled cleanup is delayed.
    @Scheduled(cron = "0 17 * * * *")
    @Transactional
    public void removeExpired() {
        // Stories kept in a profile highlight stay; the rest are removed after 24 hours.
        List<SocialStory> expired = stories.findExpiredNotHighlighted(Instant.now(), PageRequest.of(0, 200));
        if (expired.isEmpty()) return;
        if (mediaDeletionOutbox == null)
            throw new IllegalStateException("Durable Story media cleanup is not configured");
        for (SocialStory story : expired) {
            String key=story.getMediaStorageKey();
            // Each outbox entry is committed atomically with removal of the
            // referencing story. Failed R2 deletes can be retried after a crash.
            mediaDeletionOutbox.enqueue(key);
            stories.delete(story);
        }
    }

    private SocialStory activeStory(Long id) {
        SocialStory story = stories.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Story not found"));
        if (!story.getExpiresAt().isAfter(Instant.now())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Story expired");
        }
        return story;
    }

    private boolean activeTeamMember(SportsTeam team, Profile actor) {
        if (teamMembers == null) return false;
        return teamMembers.findByTeamIdAndProfileId(team.getId(), actor.getId())
                .filter(member -> member.getStatus() == com.example.desporto24.model.team.SportsTeamMember.Status.ACTIVE)
                .isPresent();
    }

    private boolean isMemberOrOwner(Community group, Profile actor) {
        return group.getOwner().getId().equals(actor.getId())
                || memberships.existsByCommunityIdAndProfileId(group.getId(), actor.getId());
    }

    private boolean canManage(Community group, Profile actor) {
        if (group.getOwner().getId().equals(actor.getId())) return true;
        return memberships.findByCommunityIdAndProfileId(group.getId(), actor.getId())
                .map(CommunityMember::getRole).filter(role -> role == CommunityRole.ADMIN || role == CommunityRole.OWNER)
                .isPresent();
    }

    private List<StoryResponse> responses(List<SocialStory> page, Profile actor) {
        if (page.isEmpty()) return List.of();
        Set<Long> ids = page.stream().map(SocialStory::getId).collect(Collectors.toSet());
        Map<Long, Long> counts = new HashMap<>();
        for (Object[] row : likes.countByStoryIds(ids)) {
            counts.put(((Number) row[0]).longValue(), ((Number) row[1]).longValue());
        }
        Set<Long> liked = likes.likedStoryIds(ids, actor.getId());
        return page.stream().map(story -> response(story, actor,
                counts.getOrDefault(story.getId(), 0L), liked.contains(story.getId()))).toList();
    }

    private StoryResponse response(SocialStory story, Profile actor) {
        return response(story, actor, likes.countByStoryId(story.getId()),
                likes.existsByStoryIdAndProfileId(story.getId(), actor.getId()));
    }

    private StoryResponse response(SocialStory story, Profile actor, long likeCount, boolean likedByMe) {
        Profile author = story.getAuthor();
        Community group = story.getCommunity();
        SportsTeam team = story.getTeam();
        String name = author.getNickname() != null && !author.getNickname().isBlank()
                ? author.getNickname()
                : author.getFullName() != null && !author.getFullName().isBlank()
                ? author.getFullName() : author.getUsername();
        return new StoryResponse(story.getId(), author.getUsername(), name,
                author.getProfilePicUrl(), group == null ? null : group.getId(),
                group == null ? null : group.getName(),
                group == null ? null : group.getPhotoUrl(),
                story.getCaption(),
                com.example.desporto24.storage.PrivateProfileMediaStorage.isPrivateKey(story.getMediaStorageKey())
                    ? "/api/profile-media/stories/" + story.getId() : story.getMediaUrl(),
                story.isVideo(),
                story.getCreatedAt(), story.getExpiresAt(),
                author.getId().equals(actor.getId()) || (group != null && canManage(group, actor))
                   || (team != null && team.getOwner().getId().equals(actor.getId())),
                likeCount, likedByMe,
                story.getTextPosition() == null ? "bottom" : story.getTextPosition(),
                story.getTextScale() == null ? "medium" : story.getTextScale(),
                story.getTextStyle() == null ? "pill" : story.getTextStyle(),
                story.getAltText(), story.isShowTime(),
                story.getLocationLabel(), story.getTaggedUsernames(),
                story.getTextX(), story.getTextY(), story.getTextRotation(), story.getTextZoom(),
                story.getTextColor(), story.getTextBackground(), story.getTextFont(),
                team == null ? null : team.getId(), team == null ? null : team.getName(),
                team == null ? null : team.getLogoUrl(), story.getStickers());
    }

    /** Stickers are attached right after publication, already cleaned by StoryStickers. Author only. */
    @Transactional
    public StoryResponse attachStickers(Long storyId, String username, String cleanStickers) {
        Profile actor = actor(username);
        SocialStory story = stories.findById(storyId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Story não encontrada"));
        if (!story.getAuthor().getId().equals(actor.getId()))
            throw new AccessDeniedException("Só o autor pode alterar esta Story");
        story.setStickers(cleanStickers);
        stories.save(story);
        return response(story, actor);
    }

    private static boolean isValidPlacement(Double value, double min, double max) {
        return value == null || (Double.isFinite(value) && value >= min && value <= max);
    }

    private static String allowedStoryOption(String choice, Set<String> allowed, String fallback) {
        if (choice == null || choice.isBlank()) return fallback;
        if (!allowed.contains(choice))
            throw new IllegalArgumentException("Invalid Story caption formatting");
        return choice;
    }

    private Profile actor(String username) {
        return profiles.findUserByUsernameIgnoreCase(username)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Login required"));
    }

    private String storageKey(URI uri) {
        String path = uri.getPath();
        int pos = path == null ? -1 : path.indexOf("stories/");
        if (pos < 0) throw new IllegalStateException("Unexpected media storage path");
        return path.substring(pos);
    }
}
