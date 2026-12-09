package com.example.desporto24.service;

import com.example.desporto24.model.Profile;
import com.example.desporto24.repository.FriendRepository;
import com.example.desporto24.repository.ProfileRepository;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class MessageRequestWithdrawTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final ProfileRepository profiles = mock(ProfileRepository.class);
    private final MessageRequestService service =
            new MessageRequestService(jdbc, profiles, mock(UserBlockService.class), mock(FriendRepository.class));

    private void sender() {
        Profile me = new Profile();
        me.setId(1L);
        me.setUsername("miguel");
        when(profiles.findUserByUsernameIgnoreCase("miguel")).thenReturn(Optional.of(me));
    }

    private void row(String status) {
        when(jdbc.queryForList(anyString(), eq(7L), eq(1L))).thenReturn(List.of(Map.of("status", status, "username", "jimmy1005")));
    }

    @Test void aPendingRequestIsWithdrawnSoTheOtherPersonNoLongerSeesIt() {
        sender(); row("PENDING");
        service.withdraw(7L, "miguel");
        verify(jdbc).update(contains("status = 'WITHDRAWN'"), any(), eq(7L));
    }

    @Test void aDeclinedRequestIsOnlyHiddenAndStaysDeclined() {
        sender(); row("DECLINED");
        service.withdraw(7L, "miguel");
        verify(jdbc).update(contains("DECLINED_HIDDEN"), eq(7L));
        verify(jdbc, never()).update(contains("WITHDRAWN"), any(), any());
    }

    @Test void anAcceptedRequestCannotBeWithdrawn() {
        sender(); row("ACCEPTED");
        assertThrows(ResponseStatusException.class, () -> service.withdraw(7L, "miguel"));
    }
}
