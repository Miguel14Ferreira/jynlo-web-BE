package com.example.desporto24.controllers;

import com.example.desporto24.model.dto.session.SessionSummaryResponse;
import com.example.desporto24.repository.SessionRepository;
import com.example.desporto24.service.SessionOrganizerExclusionService;
import com.example.desporto24.service.SessionTeamSuggestionService;
import com.example.desporto24.service.interfaces.SessionService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class SessionControllerReviewerGamesTest {

    private static SessionSummaryResponse game(long id) {
        SessionSummaryResponse s = mock(SessionSummaryResponse.class);
        when(s.id()).thenReturn(id);
        return s;
    }

    @Test
    void visitorsDoNotSeeTheGamesCreatedByTheStoreRobots() {
        SessionService service = mock(SessionService.class);
        SessionRepository repo = mock(SessionRepository.class);
        SessionController controller = new SessionController(service, mock(SessionTeamSuggestionService.class),
                mock(SessionOrganizerExclusionService.class));
        ReflectionTestUtils.setField(controller, "sessionRepository", repo);
        when(repo.findIdsCreatedByReviewAccounts()).thenReturn(List.of(2L));
        List<SessionSummaryResponse> result = controller.withoutReviewerGames(List.of(game(1), game(2), game(3)));
        assertThat(result).extracting(SessionSummaryResponse::id).containsExactly(1L, 3L);
    }
}
