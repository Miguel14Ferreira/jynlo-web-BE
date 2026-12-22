package com.example.desporto24.model.dto.session;

import java.time.Instant;
import java.util.List;

/**
 * The optional MVP vote of one game, as one player sees it.
 * status: UNAVAILABLE (not for this game or this person), NOT_YET (game not over), OPEN, CLOSED.
 * Who voted for whom is never returned; the count and winners only after the vote closes.
 */
public record SessionMvpResponse(
        Long sessionId,
        String sport,
        Instant gameDate,
        String status,
        Instant closesAt,
        boolean canVote,
        boolean answered,
        String myChoice,
        List<Candidate> candidates,
        Long votes,
        List<Candidate> winners
) {
    public record Candidate(String username, String name, String profilePicUrl) {}

    public static SessionMvpResponse unavailable(Long sessionId) {
        return new SessionMvpResponse(sessionId, null, null, "UNAVAILABLE", null,
                false, false, null, List.of(), null, List.of());
    }
}
