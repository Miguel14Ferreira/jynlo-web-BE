package com.example.desporto24.controllers;

import com.example.desporto24.service.PersonalLiveExtrasService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** Reactions, viewer count and scoreboard of a personal live. */
@RestController
@RequestMapping("/api/live/{id}")
@RequiredArgsConstructor
public class PersonalLiveExtrasController {
    private final PersonalLiveExtrasService extras;

    public record ReactionRequest(String emoji) {}
    public record ScoreRequest(Boolean visible, String nameA, String nameB, Integer a, Integer b) {}

    @GetMapping("/extras")
    public PersonalLiveExtrasService.Extras extras(@PathVariable long id, Authentication auth) {
        return extras.extras(auth.getName(), id);
    }

    @PostMapping("/reactions")
    public PersonalLiveExtrasService.Reaction react(@PathVariable long id, @RequestBody ReactionRequest request, Authentication auth) {
        return extras.react(auth.getName(), id, request == null ? null : request.emoji());
    }

    @PutMapping("/score")
    public ResponseEntity<PersonalLiveExtrasService.Score> score(@PathVariable long id, @RequestBody ScoreRequest request, Authentication auth) {
        if (request == null || !Boolean.TRUE.equals(request.visible())) {
            extras.setScore(auth.getName(), id, null);
            return ResponseEntity.noContent().build();
        }
        return ResponseEntity.ok(extras.setScore(auth.getName(), id, new PersonalLiveExtrasService.Score(
                request.nameA(), request.nameB(), request.a() == null ? 0 : request.a(), request.b() == null ? 0 : request.b())));
    }
}
