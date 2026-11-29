package com.example.desporto24.controllers;

import com.example.desporto24.service.SessionAddressVisibilityService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** Organiser only: show the exact address of a public game to people who have not joined yet. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/sessions/{id}/address-visibility")
public class SessionAddressVisibilityController {
    private final SessionAddressVisibilityService service;

    public record Request(Boolean everyone) {}

    @GetMapping
    public SessionAddressVisibilityService.Visibility get(@PathVariable Long id, Authentication auth) {
        return service.get(id, auth.getName());
    }

    @PutMapping
    public SessionAddressVisibilityService.Visibility set(@PathVariable Long id, @RequestBody Request request, Authentication auth) {
        return service.set(id, auth.getName(), request != null && Boolean.TRUE.equals(request.everyone()));
    }
}
