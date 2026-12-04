package com.example.desporto24.model.dto.community;

/** «A tua liga»: the player's best real position among the tables of their communities. */
public record MyLeagueResponse(
        Long communityId,
        String communityName,
        int position,
        int total,
        int points,
        int games,
        int wins,
        Integer gapAbove,
        String aboveName
) {
}
