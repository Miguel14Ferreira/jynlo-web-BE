package com.example.desporto24.service;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ProfileActivityStreakTest {
    private static final LocalDate WED = LocalDate.of(2026, 12, 16); // a Wednesday
    private static LocalDate w(int weeksAgo) { return ProfileActivityService.weekStart(WED).minusWeeks(weeksAgo); }

    @Test
    void countsThisWeekAndTheWeeksBefore() {
        assertEquals(3, ProfileActivityService.weeklyStreak(Set.of(w(0), w(1), w(2), w(4)), WED));
    }

    @Test
    void anEmptyCurrentWeekDoesNotBreakTheRunYet() {
        assertEquals(2, ProfileActivityService.weeklyStreak(Set.of(w(1), w(2)), WED));
    }

    @Test
    void aMissedWeekEndsTheRun() {
        assertEquals(0, ProfileActivityService.weeklyStreak(Set.of(w(2), w(3)), WED));
    }

    @Test
    void bestRunIsTheLongestEver() {
        assertEquals(4, ProfileActivityService.bestWeeklyStreak(Set.of(w(0), w(2), w(3), w(4), w(5), w(9))));
    }
}
