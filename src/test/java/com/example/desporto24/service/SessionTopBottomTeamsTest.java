package com.example.desporto24.service;

import com.example.desporto24.model.dto.session.SessionTeamPlayerResponse;
import com.example.desporto24.model.dto.session.SessionTeamSuggestionResponse;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SessionTopBottomTeamsTest {
    private static SessionTeamPlayerResponse p(String name, double strength) {
        return new SessionTeamPlayerResponse(name, strength, true, 5, 3, 0, 0);
    }

    @Test
    void bestHalfAgainstTheRestWithTheExtraPlayerOnTheWeakerSide() {
        var balanced = new SessionTeamSuggestionResponse(
                List.of(p("vasquinho", 2.4), p("estanqueiro", 1.5), p("esteves", 1.13)),
                List.of(p("borralho", 2.0), p("graca", 1.8), p("varela", 0.82), p("novo", 0.0)),
                5.03, 4.62, 6, 7);
        var teams = SessionTeamSuggestionService.topVersusBottom(balanced);
        assertEquals(List.of("vasquinho", "borralho", "graca"), teams.teamA().stream().map(SessionTeamPlayerResponse::username).toList());
        assertEquals(List.of("estanqueiro", "esteves", "varela", "novo"), teams.teamB().stream().map(SessionTeamPlayerResponse::username).toList());
        assertEquals(6.2, teams.teamAScore(), 0.001);
        assertEquals(7, teams.totalPlayers());
    }
}
