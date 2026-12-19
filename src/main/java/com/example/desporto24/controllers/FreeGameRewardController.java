package com.example.desporto24.controllers;

import com.example.desporto24.service.payment.FreeGameRewardService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;

/** «Jogo por conta da Jynlo»: the player's progress, and the admin list of organisers to reimburse each month. */
@RestController
@RequiredArgsConstructor
public class FreeGameRewardController {
    private final FreeGameRewardService rewards;

    @GetMapping("/api/payments/free-game")
    public FreeGameRewardService.Progress progress(Authentication auth) {
        return rewards.progress(auth.getName());
    }

    /** Organiser: where Jynlo sends the reimbursement of free games played in their games. */
    @GetMapping("/api/payments/payout-details")
    public FreeGameRewardService.MyPayout myPayout(Authentication auth) {
        return rewards.myPayout(auth.getName());
    }

    @PutMapping("/api/payments/payout-details")
    public FreeGameRewardService.MyPayout savePayout(Authentication auth, @RequestBody FreeGameRewardService.PayoutRequest body) {
        return rewards.savePayout(auth.getName(), body);
    }

    @GetMapping("/api/admin/free-games")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    public FreeGameRewardService.Month month(@RequestParam(required = false) String month) {
        return rewards.month(parse(month));
    }

    public record ReimburseBody(String organiser, String month) {}

    @PostMapping("/api/admin/free-games/reimbursed")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
    public FreeGameRewardService.Month reimbursed(@RequestBody ReimburseBody body) {
        if (body == null || body.organiser() == null || body.organiser().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Organizador em falta");
        }
        YearMonth month = parse(body.month());
        rewards.markReimbursed(body.organiser().trim(), month);
        return rewards.month(month);
    }

    static YearMonth parse(String month) {
        if (month == null || month.isBlank()) return YearMonth.now(ZoneId.of("Europe/Lisbon"));
        try {
            return YearMonth.parse(month.trim());
        } catch (DateTimeParseException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Mês inválido (AAAA-MM)");
        }
    }
}
