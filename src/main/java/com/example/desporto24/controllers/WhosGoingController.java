package com.example.desporto24.controllers;

import com.example.desporto24.service.WhosGoingService;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** «Quem vai jogar» on the game page, for signed-in people. */
@RestController
@RequestMapping("/api/sessions")
public class WhosGoingController {
    private final WhosGoingService service;

    public WhosGoingController(WhosGoingService service) { this.service = service; }

    @GetMapping("/{id}/whos-going")
    public WhosGoingService.WhosGoing whosGoing(@PathVariable Long id, Authentication authentication) {
        if (authentication == null || authentication.getName() == null)
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Entra para veres quem vai jogar");
        try {
            return service.whosGoing(id, authentication.getName());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
        } catch (org.springframework.security.access.AccessDeniedException e) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Não tens acesso a este jogo");
        }
    }
}
