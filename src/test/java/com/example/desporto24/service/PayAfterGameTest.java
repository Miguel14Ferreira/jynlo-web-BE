package com.example.desporto24.service;

import com.example.desporto24.model.Session;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.*;

class PayAfterGameTest {
    @Test
    void paymentOpensWhenTheGameStartsAndTheReminderWaitsAnHour() {
        Instant start = Instant.parse("2026-12-03T20:00:00Z");
        Session game = new Session();
        game.setGameDate(Date.from(start));
        assertEquals(start, SessionPaymentService.payOpensAt(game));
        assertFalse(SessionPaymentService.payOpen(game, start.minusSeconds(60)), "not before the start");
        assertTrue(SessionPaymentService.payOpen(game, start), "open from the start, e.g. in the changing room");
        assertTrue(SessionPaymentService.payOpen(new Session(), start), "No date: never blocked");
        // "Já podes pagar" goes out when the game is over, never mid-game.
        assertEquals(Duration.ofMinutes(60), PostGamePaymentReminderJob.AFTER_START);
    }
}
