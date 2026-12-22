package com.example.desporto24.controllers;

import com.example.desporto24.model.dto.session.SessionMvpResponse;
import com.example.desporto24.model.dto.session.SessionMvpVoteRequest;
import com.example.desporto24.service.SessionMvpService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** Optional MVP vote after a game («Quem foi o MVP?» with «Agora não»). */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/sessions")
public class SessionMvpController {

    private final SessionMvpService service;

    /** The most recent game the signed-in player can still vote on; 204 when there is none. */
    @GetMapping("/mvp/pending")
    public ResponseEntity<SessionMvpResponse> pending(Authentication authentication) {
        return service.pending(authentication.getName())
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @GetMapping("/{sessionId}/mvp")
    public SessionMvpResponse view(@PathVariable Long sessionId, Authentication authentication) {
        return service.view(sessionId, authentication.getName());
    }

    @PutMapping("/{sessionId}/mvp/vote")
    public SessionMvpResponse vote(@PathVariable Long sessionId, @RequestBody SessionMvpVoteRequest request,
                                   Authentication authentication) {
        return service.vote(sessionId, authentication.getName(), request == null ? null : request.candidate());
    }

    @PutMapping("/{sessionId}/mvp/skip")
    public SessionMvpResponse skip(@PathVariable Long sessionId, Authentication authentication) {
        return service.skip(sessionId, authentication.getName());
    }
}
