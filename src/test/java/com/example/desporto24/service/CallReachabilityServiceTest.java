package com.example.desporto24.service;

import com.example.desporto24.model.MobilePushDevice;
import com.example.desporto24.repository.MobilePushDeviceRepository;
import com.example.desporto24.websocket.ChatRealtimeGateway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CallReachabilityServiceTest {
    private final MobilePushDeviceRepository devices = mock(MobilePushDeviceRepository.class);
    private final ChatRealtimeGateway gateway = mock(ChatRealtimeGateway.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final CallReachabilityService service = new CallReachabilityService(devices, gateway, jdbc);

    private static MobilePushDevice phone(String owner, String token) {
        MobilePushDevice d = new MobilePushDevice();
        d.setUsername(owner);
        d.setPushToken(token);
        return d;
    }

    @Test
    void phoneWithAlertsIsReachable() {
        when(devices.findTop20ByUsernameOrderByUpdatedAtDesc("monica")).thenReturn(List.of(phone("monica", "ExponentPushToken[x]")));
        assertTrue(service.reachable("Monica"));
        verifyNoInteractions(gateway, jdbc);
    }

    @Test
    void noPhoneNothingOpenIsNotReachable() {
        when(devices.findTop20ByUsernameOrderByUpdatedAtDesc("monica")).thenReturn(List.of(phone("monica", null)));
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any(), any())).thenReturn(0);
        assertFalse(service.reachable("monica"));
    }

    @Test
    void openSiteOrAppIsReachable() {
        when(devices.findTop20ByUsernameOrderByUpdatedAtDesc("monica")).thenReturn(List.of());
        when(gateway.isConnected("monica")).thenReturn(true);
        assertTrue(service.reachable("monica"));
        when(gateway.isConnected("monica")).thenReturn(false);
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any(), any())).thenReturn(1);
        assertTrue(service.reachable("monica"));
    }

    @Test
    void lookupFailureNeverWarnsTheCaller() {
        when(devices.findTop20ByUsernameOrderByUpdatedAtDesc("monica")).thenThrow(new IllegalStateException("db"));
        assertTrue(service.reachable("monica"));
    }
}
