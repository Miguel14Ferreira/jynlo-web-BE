package com.example.desporto24.model.dto.profile;

import java.util.List;

public record ProfileActivityResponse(
        int activitiesCompleted,
        int peoplePlayedWith,
        int sportsPractised,
        long eventsCreated,
        int participantsMobilized,
        long communitiesJoined,
        List<String> achievements,
        /** Consecutive weeks (Monday to Sunday, Lisbon) with at least one game played, up to now. */
        int weeklyStreak,
        /** Longest such run ever. */
        int bestWeeklyStreak,
        /** True when this week already has a game played, so the streak is safe. */
        boolean playedThisWeek
) {
    public ProfileActivityResponse(int activitiesCompleted, int peoplePlayedWith, int sportsPractised, long eventsCreated,
                                   int participantsMobilized, long communitiesJoined, List<String> achievements) {
        this(activitiesCompleted, peoplePlayedWith, sportsPractised, eventsCreated, participantsMobilized,
                communitiesJoined, achievements, 0, 0, false);
    }
}
