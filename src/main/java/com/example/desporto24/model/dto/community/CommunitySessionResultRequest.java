package com.example.desporto24.model.dto.community;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import java.math.BigDecimal;
import java.util.List;

/**
 * Explicit post-game report; no final score is required or inferred.
 * Team and duel sports send an outcome and a team per player. Race sports
 * (corrida, ciclismo, natação…) send no outcome and a finishing position per player.
 */
public record CommunitySessionResultRequest(
        Outcome outcome,
        @NotEmpty List<@Valid Player> players,
        @Min(0) @Max(99) Integer scoreA,
        @Min(0) @Max(99) Integer scoreB
) {
    // Existing clients that only report W/D/L remain source- and JSON-compatible.
    public CommunitySessionResultRequest(Outcome outcome, List<Player> players) {
        this(outcome, players, null, null);
    }
    public enum Outcome { A, B, DRAW }
    public record Player(@NotBlank String username, Team team,
                         @Min(0) @Max(99) Integer goals,
                         @Min(0) @Max(99) Integer assists,
                         @Min(1) @Max(500) Integer position,
                         @DecimalMin("0.001") @Digits(integer = 8, fraction = 3) BigDecimal elapsedSeconds) {
        // Keep existing callers (and older app payloads) fully compatible.
        public Player(String username, Team team) { this(username, team, null, null, null, null); }
        public Player(String username, Team team, Integer goals, Integer assists) {
            this(username, team, goals, assists, null, null);
        }
        /** A finisher in a race-sport game. */
        public static Player finisher(String username, int position, BigDecimal elapsedSeconds) {
            return new Player(username, null, null, null, position, elapsedSeconds);
        }
    }
    public enum Team { A, B }
}
