package com.example.desporto24.controllers;

import com.example.desporto24.model.dto.social.StoryResponse;
import com.example.desporto24.service.SocialStoryService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.util.List;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/stories")
public class SocialStoryController {
    private final SocialStoryService stories;
    private final com.example.desporto24.service.StoryInteractionService interactions;

    public record VoteRequest(Integer option) {}
    public record AnswerRequest(String text) {}

    @GetMapping("/{id}/stickers/results")
    public com.example.desporto24.service.StoryInteractionService.Results stickerResults(@PathVariable Long id, Authentication auth) {
        return interactions.results(id, auth.getName());
    }

    @PostMapping("/{id}/stickers/{index}/vote")
    public com.example.desporto24.service.StoryInteractionService.Results vote(@PathVariable Long id, @PathVariable int index,
            @RequestBody VoteRequest request, Authentication auth) {
        return interactions.vote(id, index, auth.getName(), request == null || request.option() == null ? -1 : request.option());
    }

    @PostMapping("/{id}/stickers/{index}/answer")
    public com.example.desporto24.service.StoryInteractionService.Results answer(@PathVariable Long id, @PathVariable int index,
            @RequestBody AnswerRequest request, Authentication auth) {
        return interactions.answer(id, index, auth.getName(), request == null ? null : request.text());
    }

    @GetMapping
    public List<StoryResponse> feed(Authentication auth) {
        return stories.feed(auth.getName());
    }

    // Only the signed-in author can inspect their own still-active publications.
    @GetMapping("/profile/{username}")
    public List<StoryResponse> profileStories(@PathVariable String username, Authentication auth) {
        return stories.profileStories(username, auth.getName());
    }

    @GetMapping("/mine")
    public List<StoryResponse> mine(Authentication auth) {
        return stories.mine(auth.getName());
    }

    @GetMapping("/{id}")
    public StoryResponse view(@PathVariable Long id, Authentication auth) {
        return stories.view(id, auth.getName());
    }

    @PostMapping("/{id}/views")
    public ResponseEntity<Void> viewed(@PathVariable Long id,Authentication auth) {
        stories.recordView(id,auth.getName());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{id}/audience")
    public SocialStoryService.StoryAudience audience(@PathVariable Long id,Authentication auth) {
        return stories.audience(id,auth.getName());
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public StoryResponse publish(@RequestParam(value = "caption", required = false) String caption,
                                 @RequestParam(value = "communityId", required = false) Long communityId,
                                 @RequestParam(value = "teamId", required = false) Long teamId,
                                 @RequestPart(value = "image", required = false) MultipartFile image,
                                 @RequestPart(value = "video", required = false) MultipartFile video,
                                 @RequestParam(value = "textPosition", required = false) String textPosition,
                                 @RequestParam(value = "textScale", required = false) String textScale,
                                 @RequestParam(value = "textStyle", required = false) String textStyle,
                                 @RequestParam(value = "altText", required = false) String altText,
                                 @RequestParam(value = "showTime", required = false) Boolean showTime,
                                 @RequestParam(value = "locationLabel", required = false) String locationLabel,
                                 @RequestParam(value = "taggedUsernames", required = false) String taggedUsernames,
                                 @RequestParam(value = "textX", required = false) Double textX,
                                 @RequestParam(value = "textY", required = false) Double textY,
                                 @RequestParam(value = "textRotation", required = false) Double textRotation,
                                 @RequestParam(value = "textZoom", required = false) Double textZoom,
                                 @RequestParam(value = "textColor", required = false) String textColor,
                                 @RequestParam(value = "textBackground", required = false) String textBackground,
                                 @RequestParam(value = "textFont", required = false) String textFont,
                                 @RequestParam(value = "stickers", required = false) String stickers,
                                 Authentication auth) {
        // Checked before anything is stored, so a bad sticker never leaves a half-published Story.
        String cleanStickers = com.example.desporto24.service.StoryStickers.sanitize(stickers);
        StoryResponse created = stories.create(auth.getName(), communityId, teamId, caption, image, video,
                textPosition, textScale, textStyle, altText, Boolean.TRUE.equals(showTime),
                locationLabel, taggedUsernames, textX, textY, textRotation, textZoom,
                textColor, textBackground, textFont);
        return cleanStickers == null ? created : stories.attachStickers(created.id(), auth.getName(), cleanStickers);
    }

    @GetMapping("/me/replies")
    public List<SocialStoryService.PrivateReply> myReplies(
            @RequestParam(defaultValue = "0") int page, Authentication auth) {
        return stories.myPrivateReplies(auth.getName(), page);
    }

    @PostMapping("/{id}/likes")
    public StoryResponse like(@PathVariable Long id, Authentication auth) {
        return stories.like(id, auth.getName());
    }

    @DeleteMapping("/{id}/likes")
    public StoryResponse unlike(@PathVariable Long id, Authentication auth) {
        return stories.unlike(id, auth.getName());
    }

    public record StoryReplyRequest(String content) {}

    @PostMapping("/{id}/replies")
    public ResponseEntity<Void> reply(@PathVariable Long id,
                                      @RequestBody StoryReplyRequest request,
                                      Authentication auth) {
        stories.reply(id, auth.getName(), request == null ? null : request.content());
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id, Authentication auth) {
        stories.delete(id, auth.getName());
        return ResponseEntity.noContent().build();
    }
}
