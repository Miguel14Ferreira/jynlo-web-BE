package com.example.desporto24.service;

import com.example.desporto24.model.Session;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.*;

class PayAfterGameTest {
    @Test
    void paymentInTheAppOpensAnHourAndAQuarterAfterTheStart() {
        Instant start = Instant.parse("2026-12-03T20:00:00Z");
        Session game = new Session();
        game.setGameDate(Date.from(start));
        assertEquals(Instant.parse("2026-12-03T21:15:00Z"), SessionPaymentService.payOpensAt(game));
        assertFalse(SessionPaymentService.payOpen(game, start.plusSeconds(70 * 60)));
        assertTrue(SessionPaymentService.payOpen(game, start.plusSeconds(75 * 60)));
        assertTrue(SessionPaymentService.payOpen(new Session(), start), "No date: never blocked");
    }
}
