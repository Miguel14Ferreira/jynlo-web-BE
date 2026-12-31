package com.example.desporto24.service.impl;

import com.example.desporto24.mapper.ProfileMapper;
import com.example.desporto24.model.Profile;
import com.example.desporto24.repository.NotificationsRepository;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.social.ProfileFollowRepository;
import com.example.desporto24.security.PasswordHashService;
import com.example.desporto24.service.EmailService;
import com.example.desporto24.service.UserBlockService;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ProfileSearchRankingTest {

    private static Profile person(long id, String username, String fullName, String location) {
        Profile p = new Profile();
        p.setId(id);
        p.setUsername(username);
        p.setFullName(fullName);
        p.setLocation(location);
        p.setEnabled(true);
        return p;
    }

    @Test
    void wordsIgnoreAccentsCaseAndTheAt() {
        assertEquals(List.of("joao", "tomas"), ProfileServiceImpl.searchWords("  @João  TOMÁS "));
        assertEquals(List.of(), ProfileServiceImpl.searchWords(null));
        Profile dima = person(1, "Dumitru", "Dumitru Timbuc", "Cacém");
        assertTrue(ProfileServiceImpl.containsAllWords(dima, List.of("timbuc", "dumitru")));
        assertFalse(ProfileServiceImpl.containsAllWords(dima, List.of("timbuc", "silva")));
    }

    @Test
    void bestMatchesAndPeopleYouKnowComeFirst() {
        ProfileRepository repository = mock(ProfileRepository.class);
        UserBlockService blocks = mock(UserBlockService.class);
        ProfileFollowRepository follows = mock(ProfileFollowRepository.class);
        Profile actor = person(100, "miguel", "Miguel Ferreira", "Lisboa");
        Profile newestStranger = person(9, "ruizinho99", "Rui Costa", "Porto");
        Profile friend = person(5, "rvarela", "Rui Varela", "Lisboa");
        Profile exact = person(3, "rui", "Rui Santos", "Faro");
        Profile notAllWords = person(8, "ruimartins", "Rui Martins", "Lisboa");
        when(repository.findUserByUsernameIgnoreCase("miguel")).thenReturn(Optional.of(actor));
        when(blocks.blockedProfileIds(actor)).thenReturn(Set.of());
        when(follows.followingIdsOf(100L)).thenReturn(List.of(5L));
        when(follows.followerIdsOf(100L)).thenReturn(List.of());
        when(repository.searchPublicCandidates(eq("miguel"), eq("rui"), eq(""), eq(""), eq(""), any(Pageable.class)))
                .thenReturn(List.of(newestStranger, notAllWords, friend, exact));
        ProfileMapper mapper = mock(ProfileMapper.class);
        when(mapper.toDto(any(Profile.class))).thenAnswer(call -> {
            Profile p = call.getArgument(0);
            com.example.desporto24.model.dto.ProfileDTO dto = new com.example.desporto24.model.dto.ProfileDTO();
            dto.setUsername(p.getUsername());
            dto.setFullName(p.getFullName());
            return dto;
        });
        ProfileServiceImpl service = new ProfileServiceImpl(repository, mapper, mock(EmailService.class),
                mock(NotificationsRepository.class), mock(PasswordHashService.class), blocks);
        ReflectionTestUtils.setField(service, "follows", follows);
        ReflectionTestUtils.setField(service, "uiAppUrl", "https://jynlosports.com");

        var single = service.searchPublicProfiles("miguel", "Rui", null, null, null, null, null);
        assertEquals("rui", single.get(0).username(), "exact @ first");
        assertEquals("rvarela", single.get(1).username(), "someone you follow, same city, next");

        when(repository.searchPublicCandidates(eq("miguel"), eq("varela"), eq(""), eq(""), eq(""), any(Pageable.class)))
                .thenReturn(List.of(newestStranger, friend));
        var twoWords = service.searchPublicProfiles("miguel", "varela rui", null, null, null, null, null);
        assertEquals(List.of("rvarela"), twoWords.stream().map(r -> r.username()).toList(), "words in any order");
    }
}
