package com.example.desporto24.controllers;

import com.example.desporto24.service.SocialStoryService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** "Destaques": the author's own Stories kept on their profile after the 24 hours. */
@RestController
@RequiredArgsConstructor
public class StoryHighlightController {
    private final SocialStoryService stories;

    public record AddRequest(Long highlightId, String title, Long storyId) {}

    @GetMapping("/api/stories/highlights/profile/{username}")
    public List<SocialStoryService.HighlightSummary> profile(@PathVariable String username, Authentication auth) {
        return stories.profileHighlights(username, auth.getName());
    }

    @GetMapping("/api/stories/highlights/{id}")
    public SocialStoryService.HighlightDetail detail(@PathVariable Long id, Authentication auth) {
        return stories.highlight(id, auth.getName());
    }

    @PostMapping("/api/stories/highlights")
    public SocialStoryService.HighlightSummary add(@RequestBody AddRequest request, Authentication auth) {
        if (request == null || request.storyId() == null) throw new IllegalArgumentException("Escolhe uma Story");
        return stories.addToHighlight(auth.getName(), request.highlightId(), request.title(), request.storyId());
    }

    @DeleteMapping("/api/stories/highlights/{id}/stories/{storyId}")
    public ResponseEntity<Void> remove(@PathVariable Long id, @PathVariable Long storyId, Authentication auth) {
        stories.removeFromHighlight(auth.getName(), id, storyId);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/api/stories/highlights/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id, Authentication auth) {
        stories.deleteHighlight(auth.getName(), id);
        return ResponseEntity.noContent().build();
    }
}
