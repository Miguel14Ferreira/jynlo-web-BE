package com.example.desporto24.controllers;

import com.example.desporto24.service.WebPushService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** Browser notifications with the site closed. Only the signed-in account can add or remove its own browser. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/notifications/me/web-push")
public class WebPushController {
    private final WebPushService webPush;

    public record Config(boolean enabled, String publicKey) {}
    public record Removal(String endpoint) {}

    @GetMapping("/config")
    public Config config(Authentication authentication) {
        authentication.getName();
        return new Config(webPush.enabled(), webPush.publicKey());
    }

    @PutMapping
    public ResponseEntity<Void> subscribe(Authentication authentication, @RequestBody WebPushService.Subscription subscription) {
        return webPush.subscribe(authentication.getName(), subscription)
                ? ResponseEntity.noContent().build() : ResponseEntity.badRequest().build();
    }

    @PostMapping("/remove")
    public ResponseEntity<Void> unsubscribe(Authentication authentication, @RequestBody Removal removal) {
        webPush.unsubscribe(authentication.getName(), removal == null ? null : removal.endpoint());
        return ResponseEntity.noContent().build();
    }
}
