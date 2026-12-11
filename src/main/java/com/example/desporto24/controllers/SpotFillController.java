package com.example.desporto24.controllers;

import com.example.desporto24.service.spotfill.SpotFillService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** «Procurar substitutos automaticamente» for one game (on by default; the organiser can turn it off). */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/sessions/{sessionId}/auto-fill")
public class SpotFillController {
    private final SpotFillService spotFill;

    public record AutoFill(boolean enabled) {}

    @GetMapping
    public AutoFill get(@PathVariable long sessionId) { return new AutoFill(spotFill.enabled(sessionId)); }

    @PutMapping
    public AutoFill set(@PathVariable long sessionId, @RequestBody AutoFill body, Authentication auth) {
        return new AutoFill(spotFill.setEnabled(auth.getName(), sessionId, body != null && body.enabled()));
    }
}
