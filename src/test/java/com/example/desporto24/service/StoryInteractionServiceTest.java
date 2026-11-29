package com.example.desporto24.service;

import com.example.desporto24.model.Profile;
import com.example.desporto24.model.dto.social.StoryResponse;
import com.example.desporto24.model.social.SocialStoryVote;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.social.SocialStoryAnswerRepository;
import com.example.desporto24.repository.social.SocialStoryVoteRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class StoryInteractionServiceTest {
    @Mock SocialStoryService stories;
    @Mock ProfileRepository profiles;
    @Mock SocialStoryVoteRepository votes;
    @Mock SocialStoryAnswerRepository answers;
    @InjectMocks StoryInteractionService service;
    Profile ana;

    @BeforeEach
    void setUp() {
        ana = new Profile(); ana.setId(7L); ana.setUsername("ana");
        when(profiles.findUserByUsernameIgnoreCase("ana")).thenReturn(Optional.of(ana));
        String stickers = StoryStickers.sanitize("[{\"type\":\"POLL\",\"text\":\"Quem ganha?\",\"options\":[\"A\",\"B\"]},{\"type\":\"QUESTION\",\"text\":\"Porquê?\"}]");
        StoryResponse story = new StoryResponse(1L, "miguel", "Miguel", null, null, null, null, null, "/m", false,
                Instant.now(), Instant.now(), false, 0, false, null, null, null, null, false, null, null,
                null, null, null, null, null, null, null, null, null, null, stickers);
        when(stories.view(1L, "ana")).thenReturn(story);
        when(votes.findByStoryIdAndStickerIndexAndProfileId(any(), anyInt(), any())).thenReturn(Optional.empty());
    }

    @Test
    void votesOnlyOnAPollAndReturnsTotals() {
        SocialStoryVote saved = new SocialStoryVote();
        saved.setStickerIndex(0); saved.setOptionIndex(1); saved.setProfileId(7L);
        when(votes.findByStoryId(1L)).thenReturn(List.of(saved));
        var result = service.vote(1L, 0, "ana", 1);
        verify(votes).save(any());
        assertEquals(1, result.polls().get(0).counts()[1]);
        assertEquals(1, result.polls().get(0).myVote());
        assertTrue(result.answers().isEmpty(), "only the author sees answers");
        assertThrows(ResponseStatusException.class, () -> service.vote(1L, 1, "ana", 0));
        assertThrows(IllegalArgumentException.class, () -> service.vote(1L, 0, "ana", 2));
    }

    @Test
    void answersAreLimitedAndOnlyForQuestions() {
        service.answer(1L, 1, "ana", "  Porque sim  ");
        verify(answers).save(argThat(a -> a.getContent().equals("Porque sim") && a.getStickerIndex() == 1));
        assertThrows(ResponseStatusException.class, () -> service.answer(1L, 0, "ana", "x"));
        when(answers.countByStoryIdAndStickerIndexAndProfileId(1L, 1, 7L)).thenReturn(5L);
        assertThrows(ResponseStatusException.class, () -> service.answer(1L, 1, "ana", "outra"));
    }
}
