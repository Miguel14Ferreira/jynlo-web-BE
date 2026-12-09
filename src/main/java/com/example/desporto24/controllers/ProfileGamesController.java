package com.example.desporto24.controllers;

import com.example.desporto24.service.ProfileGamesService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/profile-games")
public class ProfileGamesController {
    private final ProfileGamesService service;

    public record Visibility(Boolean show) {}

    @GetMapping("/{username}")
    public ProfileGamesService.ProfileGames games(@PathVariable String username, Authentication auth) {
        return service.games(username, auth == null ? null : auth.getName());
    }

    /** «Mostrar os meus jogos no perfil». */
    @PutMapping("/me/visibility")
    public Visibility setVisibility(@RequestBody Visibility body, Authentication auth) {
        return new Visibility(service.setShowGames(auth.getName(), body == null || !Boolean.FALSE.equals(body.show())));
    }
}
