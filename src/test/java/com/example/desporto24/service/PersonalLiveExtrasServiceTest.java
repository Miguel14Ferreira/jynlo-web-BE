package com.example.desporto24.service;

import com.example.desporto24.model.Profile;
import com.example.desporto24.model.social.PersonalLiveEvent;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.social.PersonalLiveEventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class PersonalLiveExtrasServiceTest {
    private final PersonalLiveEventRepository events = mock(PersonalLiveEventRepository.class);
    private final ProfileRepository profiles = mock(ProfileRepository.class);
    private final UserBlockService blocks = mock(UserBlockService.class);
    private final PersonalLiveExtrasService service = new PersonalLiveExtrasService(events, profiles, blocks);
    private Profile host, viewer;

    @BeforeEach
    void setUp() {
        host = new Profile(); host.setId(1L); host.setUsername("ana");
        viewer = new Profile(); viewer.setId(2L); viewer.setUsername("rui");
        when(profiles.findUserByUsernameIgnoreCase("ana")).thenReturn(Optional.of(host));
        when(profiles.findUserByUsernameIgnoreCase("rui")).thenReturn(Optional.of(viewer));
        PersonalLiveEvent live = PersonalLiveEvent.builder().id(9L).host(host).title("Jogo")
                .status(PersonalLiveEvent.Status.LIVE).build();
        when(events.findById(9L)).thenReturn(Optional.of(live));
        when(blocks.isBlockedBetween(any(), any())).thenReturn(false);
    }

    @Test
    void viewersReactionsAndScoreboard() {
        service.react("rui", 9L, "⚽");
        var extras = service.extras("rui", 9L);
        assertThat(extras.viewers()).isEqualTo(1);
        assertThat(extras.reactions()).extracting(PersonalLiveExtrasService.Reaction::emoji).containsExactly("⚽");
        assertThrows(ResponseStatusException.class, () -> service.react("rui", 9L, "💩"));

        assertThrows(ResponseStatusException.class, () -> service.setScore("rui", 9L,
                new PersonalLiveExtrasService.Score("A", "B", 1, 0)), "only the host");
        service.setScore("ana", 9L, new PersonalLiveExtrasService.Score(" ", "Os de azul", 2, -3));
        var score = service.extras("ana", 9L).score();
        assertThat(score.nameA()).isEqualTo("Equipa A");
        assertThat(score.b()).isZero();
        assertThat(service.extras("ana", 9L).viewers()).isEqualTo(1);

        service.forget(9L);
        assertThat(service.extras("ana", 9L).score()).isNull();
    }
}
