package com.example.desporto24.service;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.junit.jupiter.api.Assertions.*;

class StoryStickersTest {
    @Test
    void keepsOnlyKnownFieldsAndClampsPositions() {
        String clean = StoryStickers.sanitize("[{\"type\":\"TEXT\",\"text\":\"  Bora   jogar \",\"x\":150,\"y\":-4,\"color\":\"mint\",\"evil\":\"<script>\"}]");
        assertTrue(clean.contains("\"text\":\"Bora jogar\""));
        assertTrue(clean.contains("\"x\":100.0"));
        assertTrue(clean.contains("\"y\":0.0"));
        assertFalse(clean.contains("evil"));
    }

    @Test
    void acceptsGameMentionAndFutureCountdown() {
        String ends = Instant.now().plus(2, ChronoUnit.DAYS).toString();
        String clean = StoryStickers.sanitize("[{\"type\":\"GAME\",\"sessionId\":952},{\"type\":\"MENTION\",\"username\":\"@TMF14\"},"
                + "{\"type\":\"COUNTDOWN\",\"text\":\"Final\",\"endsAt\":\"" + ends + "\"}]");
        assertTrue(clean.contains("\"sessionId\":952"));
        assertTrue(clean.contains("\"username\":\"TMF14\""));
        assertTrue(clean.contains("COUNTDOWN"));
    }

    @Test
    void rejectsUnknownTypesPastCountdownsAndTooMany() {
        assertThrows(IllegalArgumentException.class, () -> StoryStickers.sanitize("[{\"type\":\"LINK\",\"url\":\"x\"}]"));
        assertThrows(IllegalArgumentException.class, () -> StoryStickers.sanitize(
                "[{\"type\":\"COUNTDOWN\",\"text\":\"x\",\"endsAt\":\"2020-01-01T00:00:00Z\"}]"));
        assertThrows(IllegalArgumentException.class, () -> StoryStickers.sanitize("[" + "{\"type\":\"TEXT\",\"text\":\"a\"},".repeat(8) + "{\"type\":\"TEXT\",\"text\":\"a\"}]"));
        assertThrows(IllegalArgumentException.class, () -> StoryStickers.sanitize("{\"type\":\"TEXT\"}"));
        assertNull(StoryStickers.sanitize(" "));
        assertNull(StoryStickers.sanitize("[]"));
    }

    @Test
    void pollNeedsTwoShortOptionsAndQuestionNeedsAPrompt() {
        String clean = StoryStickers.sanitize("[{\"type\":\"POLL\",\"text\":\"Quem ganha?\",\"options\":[\"Azuis\",\"Brancos\"]},{\"type\":\"QUESTION\",\"text\":\"Que campo preferes?\"}]");
        assertEquals("Azuis", StoryStickers.at(clean, 0).path("options").get(0).asText());
        assertEquals("QUESTION", StoryStickers.at(clean, 1).path("type").asText());
        assertNull(StoryStickers.at(clean, 2));
        assertThrows(IllegalArgumentException.class, () -> StoryStickers.sanitize("[{\"type\":\"POLL\",\"text\":\"x\",\"options\":[\"a\"]}]"));
        assertThrows(IllegalArgumentException.class, () -> StoryStickers.sanitize("[{\"type\":\"POLL\",\"text\":\"x\",\"options\":[\"a\",\"" + "b".repeat(26) + "\"]}]"));
        assertThrows(IllegalArgumentException.class, () -> StoryStickers.sanitize("[{\"type\":\"QUESTION\",\"text\":\"  \"}]"));
    }
}
