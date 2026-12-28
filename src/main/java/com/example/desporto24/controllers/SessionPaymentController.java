package com.example.desporto24.controllers;

import com.example.desporto24.service.SessionPaymentService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** "Quem já pagou?" — MB WAY directly to the organiser, bookkeeping in Jynlo. */
@RestController
@RequestMapping("/api/sessions/{id}/payments")
@RequiredArgsConstructor
public class SessionPaymentController {
    private final SessionPaymentService service;

    public record MethodRequest(String method, String phone, String iban, String ibanHolder) {}
    public record PaidRequest(Boolean paid) {}
    public record BatchRequest(java.util.List<String> usernames, Boolean paid) {}

    @GetMapping
    public SessionPaymentService.Payments get(@PathVariable Long id, Authentication auth) {
        return service.get(id, auth.getName());
    }

    @PutMapping("/method")
    public SessionPaymentService.Payments method(@PathVariable Long id, @RequestBody MethodRequest request,
                                                 Authentication auth) {
        return service.setMethod(id, auth.getName(),
                request == null ? null : request.method(), request == null ? null : request.phone(),
                request == null ? null : request.iban(), request == null ? null : request.ibanHolder());
    }

    @GetMapping("/previous-unpaid")
    public SessionPaymentService.PreviousUnpaid previousUnpaid(@PathVariable Long id, Authentication auth) {
        return service.previousUnpaid(id, auth.getName());
    }

    @PostMapping("/remind")
    public SessionPaymentService.Payments remind(@PathVariable Long id, Authentication auth) {
        return service.remindUnpaid(id, auth.getName());
    }

    /** Organiser: automatic payment follow-ups on or off for this game. */
    @PutMapping("/auto-reminders")
    public SessionPaymentService.Payments autoReminders(@PathVariable Long id, @RequestBody AutoRemindersRequest request,
                                                        Authentication auth) {
        return service.setAutoReminders(id, auth.getName(), request != null && Boolean.TRUE.equals(request.off()));
    }

    public record AutoRemindersRequest(Boolean off) {}

    @PutMapping("/me")
    public SessionPaymentService.Payments claim(@PathVariable Long id, @RequestBody PaidRequest request,
                                                Authentication auth) {
        return service.claim(id, auth.getName(), request != null && Boolean.TRUE.equals(request.paid()));
    }

    @PutMapping("/players/{username}")
    public SessionPaymentService.Payments confirm(@PathVariable Long id, @PathVariable String username,
                                                  @RequestBody PaidRequest request, Authentication auth) {
        return service.confirm(id, auth.getName(), username, request != null && Boolean.TRUE.equals(request.paid()));
    }

    /** Before signing up: games paid in the app still owed (blocking = same organiser/community). */
    @GetMapping("/unpaid-check")
    public SessionPaymentService.UnpaidCheck unpaidCheck(@PathVariable Long id, Authentication auth) {
        return service.unpaidCheck(id, auth.getName(), java.time.Instant.now());
    }

    /** Organiser: "Não recebi" — clears the player's "já paguei" and tells them. */
    @PostMapping("/players/{username}/not-received")
    public SessionPaymentService.Payments notReceived(@PathVariable Long id, @PathVariable String username, Authentication auth) {
        return service.notReceived(id, auth.getName(), username);
    }

    /** "Marcar todos como pago": every player still unpaid (or just the ones listed, e.g. to undo). */
    @PostMapping("/players/batch")
    public SessionPaymentService.Payments batch(@PathVariable Long id, @RequestBody BatchRequest request, Authentication auth) {
        return service.confirmMany(id, auth.getName(), request == null ? null : request.usernames(),
                request == null || request.paid() == null || request.paid());
    }
}
