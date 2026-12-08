package com.example.desporto24.controllers;

import com.example.desporto24.service.interfaces.SessionService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.Map;

/** Administrators withdraw games that should not be public (test games, abuse). */
@RestController
@RequestMapping("/api/admin/sessions")
public class AdminSessionController {
    private final SessionService sessions;

    public AdminSessionController(SessionService sessions) {
        this.sessions = sessions;
    }

    public record WithdrawBody(String reason) {}

    @PostMapping("/{id}/withdraw")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN') and @adminCurrentRoleGuard.admin(authentication)")
    public ResponseEntity<Void> withdraw(@PathVariable Long id, @RequestBody(required = false) WithdrawBody body, Principal principal) {
        sessions.withdrawByAdmin(id, principal.getName(), body == null ? null : body.reason());
        return ResponseEntity.noContent().build();
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> invalid(IllegalArgumentException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("message", ex.getMessage()));
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<Map<String, String>> conflict(IllegalStateException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", "Este jogo já terminou."));
    }
}
