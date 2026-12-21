package com.example.desporto24.service;

import com.example.desporto24.repository.MobilePushDeviceRepository;
import com.example.desporto24.websocket.ChatRealtimeGateway;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Locale;

/**
 * Can a call ring for this person right now? Yes when a phone of theirs can receive the
 * call alert, or when they have the site or the app open. Used only to warn the caller
 * early ("may not get this call") instead of leaving them on «A chamar…» for a minute.
 */
@Service
public class CallReachabilityService {
    private final MobilePushDeviceRepository devices;
    private final ChatRealtimeGateway gateway;
    private final JdbcTemplate jdbc;

    public CallReachabilityService(MobilePushDeviceRepository devices, ChatRealtimeGateway gateway,
                                   JdbcTemplate jdbc) {
        this.devices = devices;
        this.gateway = gateway;
        this.jdbc = jdbc;
    }

    public boolean reachable(String username) {
        if (username == null || username.isBlank()) return false;
        String account = username.toLowerCase(Locale.ROOT);
        try {
            for (var device : devices.findTop20ByUsernameOrderByUpdatedAtDesc(account)) {
                if (account.equals(device.getUsername())
                        && (device.getPushToken() != null || device.getVoipToken() != null)) return true;
            }
            if (gateway.isConnected(username)) return true;
            Integer seen = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM desporto24.profile_presence pp
                    JOIN desporto24.profile p ON p.id = pp.profile_id
                    WHERE LOWER(p.username) = ? AND pp.last_seen_at >= ?
                    """, Integer.class, account,
                    Timestamp.from(Instant.now().minus(OnlinePresenceService.WINDOW_SECONDS, ChronoUnit.SECONDS)));
            return seen != null && seen > 0;
        } catch (RuntimeException unknown) {
            // Never warn the caller because of our own lookup failure.
            return true;
        }
    }
}
