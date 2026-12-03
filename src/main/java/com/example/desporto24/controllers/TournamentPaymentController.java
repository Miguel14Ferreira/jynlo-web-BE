package com.example.desporto24.controllers;

import com.example.desporto24.service.TournamentPaymentService;
import com.example.desporto24.service.TournamentPaymentService.Payments;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** Tournament entry fee paid by MB WAY to the organiser or in person; players mark it paid, organisers confirm. */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/communities/{communityId}/tournaments/{tournamentId}/payments")
public class TournamentPaymentController {
    private final TournamentPaymentService service;

    public record SetupBody(Integer entryFeeCents, String method, String phone, String iban, String ibanHolder) {}
    public record ClaimBody(Boolean paid) {}
    public record ConfirmBody(String username, Boolean paid) {}

    @GetMapping
    public Payments get(@PathVariable Long communityId, @PathVariable Long tournamentId, Authentication auth) {
        return service.get(communityId, tournamentId, auth.getName());
    }

    @PutMapping
    public Payments setup(@PathVariable Long communityId, @PathVariable Long tournamentId,
                          @RequestBody(required = false) SetupBody body, Authentication auth) {
        return service.setup(communityId, tournamentId, auth.getName(),
                body == null ? null : body.entryFeeCents(), body == null ? null : body.method(), body == null ? null : body.phone(),
                body == null ? null : body.iban(), body == null ? null : body.ibanHolder());
    }

    @PostMapping("/claim")
    public Payments claim(@PathVariable Long communityId, @PathVariable Long tournamentId,
                          @RequestBody(required = false) ClaimBody body, Authentication auth) {
        return service.claim(communityId, tournamentId, auth.getName(), body == null || body.paid() == null || body.paid());
    }

    @PostMapping("/confirm")
    public Payments confirm(@PathVariable Long communityId, @PathVariable Long tournamentId,
                            @RequestBody ConfirmBody body, Authentication auth) {
        return service.confirm(communityId, tournamentId, auth.getName(), body == null ? null : body.username(),
                body == null || body.paid() == null || body.paid());
    }

    /** Player: opens Stripe's payment page for the entry fee. */
    @PostMapping("/checkout")
    public com.example.desporto24.service.payment.OnlinePaymentService.Link checkout(
            @PathVariable Long communityId, @PathVariable Long tournamentId, Authentication auth) {
        return service.checkout(communityId, tournamentId, auth.getName());
    }

    public record RefundBody(String username) {}

    /** Organiser: gives back a player's in-app entry fee. */
    @PostMapping("/refund")
    public Payments refund(@PathVariable Long communityId, @PathVariable Long tournamentId,
                           @RequestBody RefundBody body, Authentication auth) {
        return service.refund(communityId, tournamentId, auth.getName(), body == null ? null : body.username());
    }

    public record RefundTeamBody(Long teamId) {}

    /** Organiser: gives back a team's in-app entry fee. */
    @PostMapping("/refund-team")
    public Payments refundTeam(@PathVariable Long communityId, @PathVariable Long tournamentId,
                               @RequestBody RefundTeamBody body, Authentication auth) {
        return service.refundTeam(communityId, tournamentId, auth.getName(), body == null ? null : body.teamId());
    }
}
