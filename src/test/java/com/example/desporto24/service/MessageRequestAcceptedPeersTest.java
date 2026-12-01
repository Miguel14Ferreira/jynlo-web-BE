package com.example.desporto24.service;

import com.example.desporto24.model.Friend;
import com.example.desporto24.model.Profile;
import com.example.desporto24.repository.FriendRepository;
import com.example.desporto24.repository.ProfileRepository;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class MessageRequestAcceptedPeersTest {
    private Profile profile(long id, String username, String email) {
        Profile p = new Profile();
        p.setId(id);
        p.setUsername(username);
        p.setFullName(username.toUpperCase());
        p.setEmail(email);
        return p;
    }

    @Test void acceptedRequestsShowBothWaysWithoutBlockedOrDeletedAccounts() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ProfileRepository profiles = mock(ProfileRepository.class);
        UserBlockService blocks = mock(UserBlockService.class);
        FriendRepository friends = mock(FriendRepository.class);
        Profile me = profile(1, "miguel", "m@example.com");
        Profile mae = profile(2, "monica", "mo@example.com");
        Profile blocked = profile(3, "chato", "c@example.com");
        Profile gone = profile(4, "apagado", "x@deleted.invalid");
        when(profiles.findUserByUsernameIgnoreCase("miguel")).thenReturn(Optional.of(me));
        when(jdbc.queryForList(anyString(), eq(Long.class), any(), any(), any())).thenReturn(List.of(2L, 3L, 4L, 2L));
        when(profiles.findById(2L)).thenReturn(Optional.of(mae));
        when(profiles.findById(3L)).thenReturn(Optional.of(blocked));
        when(profiles.findById(4L)).thenReturn(Optional.of(gone));
        when(blocks.isBlockedBetween(me, blocked)).thenReturn(true);
        when(friends.findConnection(1L, 2L)).thenReturn(Optional.empty());

        var peers = new MessageRequestService(jdbc, profiles, blocks, friends).acceptedPeers("miguel");

        assertEquals(1, peers.size());
        assertEquals("monica", peers.get(0).username());
        assertFalse(peers.get(0).friend(), "accepting a message does not make them friends");
    }

    @Test void marksPeersWhoAreAlsoFriends() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ProfileRepository profiles = mock(ProfileRepository.class);
        FriendRepository friends = mock(FriendRepository.class);
        Profile me = profile(1, "miguel", "m@example.com");
        Profile ana = profile(5, "ana", "a@example.com");
        when(profiles.findUserByUsernameIgnoreCase("miguel")).thenReturn(Optional.of(me));
        when(jdbc.queryForList(anyString(), eq(Long.class), any(), any(), any())).thenReturn(List.of(5L));
        when(profiles.findById(5L)).thenReturn(Optional.of(ana));
        when(friends.findConnection(1L, 5L)).thenReturn(Optional.of(new Friend()));
        var peers = new MessageRequestService(jdbc, profiles, mock(UserBlockService.class), friends).acceptedPeers("miguel");
        assertTrue(peers.get(0).friend());
    }
}
