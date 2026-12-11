package com.example.desporto24.service;

import com.example.desporto24.enumeration.ParticipantState;
import com.example.desporto24.model.Profile;
import com.example.desporto24.model.Session;
import com.example.desporto24.model.session.SessionParticipant;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.SessionRepository;
import com.example.desporto24.repository.moderation.UserBlockRepository;
import com.example.desporto24.repository.session.SessionParticipantRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class WhosGoingServiceTest {
    private final SessionRepository sessions = mock(SessionRepository.class);
    private final SessionParticipantRepository participants = mock(SessionParticipantRepository.class);
    private final ProfileRepository profiles = mock(ProfileRepository.class);
    private final UserBlockRepository blocks = mock(UserBlockRepository.class);
    private final WhosGoingService service = new WhosGoingService(sessions, participants, profiles, blocks);

    private static Profile person(long id, String username, String fullName, boolean privateProfile) {
        Profile p = new Profile(); p.setId(id); p.setUsername(username); p.setFullName(fullName);
        p.setPrivateProfile(privateProfile); p.setProfilePicUrl("https://img/" + username);
        return p;
    }

    private static SessionParticipant in(Profile p) {
        SessionParticipant sp = new SessionParticipant(); sp.setProfile(p); return sp;
    }

    private void game(boolean privateGame, Profile... players) {
        Session s = new Session(); s.setId(9L); s.setPrivateGame(privateGame); s.setProfile(person(1, "org", "Org Anizador", false));
        when(sessions.findById(9L)).thenReturn(Optional.of(s));
        when(participants.findBySessionIdAndStateOrderByJoinedAtAsc(9L, ParticipantState.ACTIVE))
                .thenReturn(java.util.Arrays.stream(players).map(WhosGoingServiceTest::in).toList());
    }

    @Test
    void showsFirstNamesAndPhotosButHidesPrivateProfilesAndBlockedPeople() {
        Profile viewer = person(50, "eu", "Eu Mesmo", false);
        when(profiles.findUserByUsername("eu")).thenReturn(Optional.of(viewer));
        when(blocks.findBlockedProfileIds(50L)).thenReturn(Set.of(4L));
        game(false, person(2, "joao", "João Silva", false), person(3, "ana", "Ana Costa", true), person(4, "rui", "Rui Dias", false));
        var r = service.whosGoing(9L, "eu");
        assertThat(r.total()).isEqualTo(3);
        assertThat(r.people()).extracting(WhosGoingService.Person::firstName).containsExactly("João");
        assertThat(r.anonymous()).isEqualTo(2);
    }

    @Test
    void privateGamesOnlyShowTheirPlayersToInsiders() {
        Profile outsider = person(60, "fora", "De Fora", false);
        when(profiles.findUserByUsername("fora")).thenReturn(Optional.of(outsider));
        when(blocks.findBlockedProfileIds(anyLong())).thenReturn(Set.of());
        game(true, person(2, "joao", "João Silva", false));
        assertThat(service.whosGoing(9L, "fora").people()).isEmpty();
        when(profiles.findUserByUsername("joao")).thenReturn(Optional.of(person(2, "joao", "João Silva", false)));
        assertThat(service.whosGoing(9L, "joao").people()).hasSize(1);
    }

    @Test
    void someoneWhoCannotOpenTheGameSeesNobody() {
        var access = mock(com.example.desporto24.service.interfaces.SessionService.class);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "sessionAccess", access);
        when(access.getById(9L, "fora")).thenThrow(new org.springframework.security.access.AccessDeniedException("reservada"));
        org.junit.jupiter.api.Assertions.assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> service.whosGoing(9L, "fora"));
        verifyNoInteractions(participants);
    }
}
