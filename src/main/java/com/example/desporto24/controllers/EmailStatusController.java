package com.example.desporto24.controllers;

import com.example.desporto24.service.EmailConfirmationService;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Signed in: whether the email is confirmed yet (for the «Confirma o teu email» banner). */
@RestController
public class EmailStatusController {
    private final EmailConfirmationService emails;

    public EmailStatusController(EmailConfirmationService emails) {
        this.emails = emails;
    }

    @GetMapping("/api/account/email-status")
    public EmailConfirmationService.Status status(Authentication auth) {
        return emails.status(auth.getName());
    }
}
