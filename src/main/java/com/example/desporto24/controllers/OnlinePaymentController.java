package com.example.desporto24.controllers;

import com.example.desporto24.service.payment.OnlinePaymentService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** Paying games inside Jynlo, straight to the organiser's own Stripe account. */
@RestController
@RequiredArgsConstructor
public class OnlinePaymentController {
    private final OnlinePaymentService service;
    private final com.example.desporto24.service.SessionPaymentService sessionPayments;

    public record OnboardingRequest(String returnPath) {}

    /** Games the signed-in player can pay now (feed card «Tens jogos por pagar»). */
    /** Before creating a game: games paid in the app still owed (creating waits until they are paid). */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.service.EmailConfirmationService emailConfirmation;

    @GetMapping("/api/payments/unpaid-check")
    public com.example.desporto24.service.SessionPaymentService.UnpaidCheck unpaidCheck(
            org.springframework.security.core.Authentication auth) {
        return sessionPayments.unpaidCheck(auth.getName(), java.time.Instant.now());
    }

    @GetMapping("/api/payments/due")
    public java.util.List<com.example.desporto24.service.SessionPaymentService.DuePayment> due(
            org.springframework.security.core.Authentication auth) {
        return sessionPayments.dueFor(auth.getName(), java.time.Instant.now());
    }

    @GetMapping("/api/payments/online/status")
    public OnlinePaymentService.Status status(Authentication auth) {
        return service.status(auth.getName());
    }

    @PostMapping("/api/payments/online/onboarding")
    public OnlinePaymentService.Link onboarding(@RequestBody(required = false) OnboardingRequest request, Authentication auth) {
        if (emailConfirmation != null) emailConfirmation.requireConfirmed(auth.getName(), "ativares os pagamentos na app");
        return service.onboarding(auth.getName(), request == null ? null : request.returnPath());
    }

    @PostMapping("/api/sessions/{id}/payments/checkout")
    public OnlinePaymentService.Link checkout(@PathVariable Long id,
            @RequestBody(required = false) OnboardingRequest request, Authentication auth) {
        return service.checkout(id, auth.getName(), request == null ? null : request.returnPath());
    }

    /** Organiser: refund one player's in-app payment. */
    public record RefundRequest(String username) {}

    @PostMapping("/api/sessions/{id}/payments/refund")
    public java.util.Map<String, Integer> refund(@PathVariable Long id, @RequestBody RefundRequest body, Authentication auth) {
        if (body == null || body.username() == null || body.username().isBlank())
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST, "Indica o jogador");
        return java.util.Map.of("refunded", service.refundPlayer(id, body.username().strip(), auth.getName()));
    }

    /** Called by Stripe; trusted only through the signature check. */
    @PostMapping("/api/payments/online/stripe-webhook")
    public ResponseEntity<Void> webhook(@RequestBody String payload,
                                        @RequestHeader(value = "Stripe-Signature", required = false) String signature) {
        service.handleWebhook(payload, signature);
        return ResponseEntity.ok().build();
    }
}
