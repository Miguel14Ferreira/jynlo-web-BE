package com.example.desporto24.controllers;

import com.example.desporto24.service.PeopleSuggestionsService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** "Sugestões para ti" (Ver todos) and "Não me interessa". */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/people/suggestions")
public class PeopleSuggestionsController {

    private final PeopleSuggestionsService suggestions;

    @GetMapping
    public List<PeopleSuggestionsService.Suggestion> list(@RequestParam(defaultValue = "30") int limit,
                                                          Authentication authentication) {
        return suggestions.suggestions(authentication.getName(), limit);
    }

    @PostMapping("/{username}/dismiss")
    public ResponseEntity<Void> dismiss(@PathVariable String username, Authentication authentication) {
        suggestions.dismiss(authentication.getName(), username);
        return ResponseEntity.noContent().build();
    }
}
