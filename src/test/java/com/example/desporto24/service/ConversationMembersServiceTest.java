package com.example.desporto24.service;

import com.example.desporto24.enumeration.ParticipantState;
import com.example.desporto24.model.Profile;
import com.example.desporto24.model.session.SessionGuestRequest;
import com.example.desporto24.model.session.SessionParticipant;
import com.example.desporto24.repository.PrivateGroupMemberRepository;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.community.CommunityMemberRepository;
import com.example.desporto24.repository.session.SessionGuestRequestRepository;
import com.example.desporto24.repository.session.SessionParticipantRepository;
import com.example.desporto24.repository.team.SportsTeamMemberRepository;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ConversationMembersServiceTest {
    @Test
    void gameChatListsAccountsAndConfirmedGuestsOnlyForMembers() {
        InboxSummaryService inbox = mock(InboxSummaryService.class);
        SessionParticipantRepository participants = mock(SessionParticipantRepository.class);
        SessionGuestRequestRepository guests = mock(SessionGuestRequestRepository.class);
        Profile miguel = mock(Profile.class);
        when(miguel.getUsername()).thenReturn("TMF14");
        when(miguel.getFullName()).thenReturn("Miguel Ferreira");
        SessionParticipant p = mock(SessionParticipant.class);
        when(p.getProfile()).thenReturn(miguel);
        when(participants.findBySessionIdAndStateOrderByJoinedAtAsc(1302L, ParticipantState.ACTIVE)).thenReturn(List.of(p));
        SessionGuestRequest approved = mock(SessionGuestRequest.class);
        when(approved.getStatus()).thenReturn(SessionGuestRequest.State.APPROVED);
        when(approved.getDisplayName()).thenReturn("Vasquinho");
        SessionGuestRequest pending = mock(SessionGuestRequest.class);
        when(pending.getStatus()).thenReturn(SessionGuestRequest.State.PENDING);
        when(guests.findBySessionIdOrderByCreatedAtAsc(1302L)).thenReturn(List.of(approved, pending));
        doThrow(new RuntimeException("no")).when(inbox).requireConversationAccess(eq("stranger"), anyString(), anyString());
        var service = new ConversationMembersService(inbox, mock(CommunityMemberRepository.class), participants, guests,
                mock(SportsTeamMemberRepository.class), mock(PrivateGroupMemberRepository.class), mock(ProfileRepository.class));

        var result = service.members("TMF14", "session", "1302");
        assertEquals(2, result.total());
        assertEquals("Miguel Ferreira", result.members().get(0).fullName());
        assertTrue(result.members().get(1).guest());
        assertThrows(ResponseStatusException.class, () -> service.members("stranger", "session", "1302"));
        assertThrows(ResponseStatusException.class, () -> service.members("TMF14", "direct", "rui"));
    }
}
