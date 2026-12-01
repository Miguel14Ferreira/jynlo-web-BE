package com.example.desporto24.service;

import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.model.Profile;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class GroupCallServiceTest {
    private GroupCallService service(InboxSummaryService inbox) {
        ProfileRepository profiles = mock(ProfileRepository.class);
        when(profiles.findUserByUsernameIgnoreCase(anyString())).thenAnswer(a -> {
            Profile p = mock(Profile.class);
            when(p.getId()).thenReturn((long) Math.abs(a.getArgument(0, String.class).hashCode()));
            when(p.getUsername()).thenReturn(a.getArgument(0, String.class));
            return Optional.of(p);
        });
        GroupCallService s = new GroupCallService(inbox, profiles);
        ReflectionTestUtils.setField(s, "serverUrl", "wss://example.livekit.cloud");
        ReflectionTestUtils.setField(s, "apiKey", "key");
        ReflectionTestUtils.setField(s, "apiSecret", "secret-secret-secret-secret-secret");
        return s;
    }

    @Test
    void firstMemberStartsTheCallOthersJoinTheSameOneAndItEndsWithTheLastToLeave() {
        var s = service(mock(InboxSummaryService.class));
        var a = s.join("ana", "community", "7", "video");
        var b = s.join("rui", "community", "7", "voice");
        assertEquals(a.callId(), b.callId());
        assertEquals("video", b.media());
        assertEquals(2, s.status("ana", "community", "7").participants());
        assertEquals(java.util.List.of("ana", "rui"),
                s.heartbeat("ana", "community", "7").members().stream().map(GroupCallService.Member::username).toList());
        s.leave("ana", "community", "7");
        assertTrue(s.status("rui", "community", "7").active());
        s.leave("rui", "community", "7");
        assertFalse(s.status("rui", "community", "7").active());
    }

    @Test
    void onlyMembersOfTheConversationAndAtMostEightPeople() {
        InboxSummaryService inbox = mock(InboxSummaryService.class);
        doThrow(new RuntimeException("no")).when(inbox).requireConversationAccess(eq("stranger"), anyString(), anyString());
        var s = service(inbox);
        assertThrows(ResponseStatusException.class, () -> s.join("stranger", "session", "1", "voice"));
        assertThrows(ResponseStatusException.class, () -> s.join("ana", "direct", "rui", "voice"));
        for (int i = 0; i < GroupCallService.MAX_PARTICIPANTS; i++) s.join("p" + i, "session", "1", "voice");
        var full = assertThrows(ResponseStatusException.class, () -> s.join("p99", "session", "1", "voice"));
        assertEquals(409, full.getStatusCode().value());
    }
}
