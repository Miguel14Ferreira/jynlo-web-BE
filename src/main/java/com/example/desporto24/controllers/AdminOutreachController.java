package com.example.desporto24.controllers;

import com.example.desporto24.service.EmailService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Personal outreach to venues sent from geral@jynlosports.com through Resend (signed for the domain, so it is
 * not marked as spam). One email per call, administrators only, at most {@value #DAILY_LIMIT} a day; each batch
 * is approved by the owner before it is sent.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/admin/outreach")
@PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN') and @adminCurrentRoleGuard.admin(authentication)")
public class AdminOutreachController {
    static final int DAILY_LIMIT = 90;
    static final String FROM_ADDRESS = "geral@jynlosports.com";

    private final EmailService email;
    private LocalDate day = LocalDate.now(ZoneOffset.UTC);
    private final AtomicInteger sentToday = new AtomicInteger();

    public record OutreachEmail(@NotBlank @Email @Size(max = 254) String to,
                                @NotBlank @Size(max = 200) String subject,
                                @NotBlank @Size(max = 60_000) String html,
                                @Size(max = 2_000_000) String inlineImageBase64) {}
    public record OutreachReceipt(String id, int sentToday, int dailyLimit) {}

    @PostMapping("/send")
    @ResponseStatus(HttpStatus.CREATED)
    public synchronized OutreachReceipt send(@Valid @RequestBody OutreachEmail body) {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        if (!today.equals(day)) { day = today; sentToday.set(0); }
        if (sentToday.get() >= DAILY_LIMIT) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Limite diário de envios atingido");
        }
        String id = email.sendOutreach("Miguel Ferreira · Jynlo", FROM_ADDRESS, FROM_ADDRESS,
                body.to().trim(), body.subject(), body.html(), body.inlineImageBase64());
        return new OutreachReceipt(id, sentToday.incrementAndGet(), DAILY_LIMIT);
    }
}
