package com.example.desporto24.websocket;

import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.service.SessionGuestRequestService;
import com.example.desporto24.service.interfaces.SessionService;
import com.example.desporto24.utility.JWTokenProvider;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Live «who is going»: only people who may read the game are told it changed, and only after commit. */
class SessionLiveGatewayTest {
    private final JWTokenProvider jwt = mock(JWTokenProvider.class);
    private final ProfileRepository profiles = mock(ProfileRepository.class);
    private final SessionService sessions = mock(SessionService.class);
    private final SessionGuestRequestService guests = mock(SessionGuestRequestService.class);
    private final SessionLiveGateway gateway = new SessionLiveGateway(jwt, profiles, sessions, guests);

    private WebSocketSession socket(String id) {
        WebSocketSession s = mock(WebSocketSession.class);
        when(s.getId()).thenReturn(id);
        when(s.isOpen()).thenReturn(true);
        return s;
    }

    @Test
    void guestWithTheInvitationLinkIsToldWhenTheRosterChanges() throws Exception {
        WebSocketSession guest = socket("g");
        gateway.handleTextMessage(guest, new TextMessage("{\"type\":\"WATCH\",\"sessionId\":7,\"guestToken\":\"tok\"}"));
        verify(guests).preview(7L, "tok");
        verify(guest).sendMessage(new TextMessage("{\"type\":\"WATCHING\",\"sessionId\":7}"));

        SessionLiveGateway.changed(7L);
        verify(guest).sendMessage(new TextMessage("{\"type\":\"SESSION_CHANGED\",\"sessionId\":7}"));
    }

    @Test
    void wrongLinkOrPrivateGameIsRefusedAndNeverSignalled() throws Exception {
        when(guests.preview(eq(8L), anyString())).thenThrow(new RuntimeException("bad link"));
        when(sessions.publicPreview(8L)).thenThrow(new RuntimeException("not public"));
        WebSocketSession stranger = socket("s");
        gateway.handleTextMessage(stranger, new TextMessage("{\"type\":\"WATCH\",\"sessionId\":8,\"guestToken\":\"x\"}"));
        gateway.handleTextMessage(stranger, new TextMessage("{\"type\":\"WATCH\",\"sessionId\":8}"));
        gateway.publish(8L);
        verify(stranger, times(2)).sendMessage(new TextMessage("{\"type\":\"WATCH_REFUSED\",\"sessionId\":8}"));
        verify(stranger, never()).sendMessage(new TextMessage("{\"type\":\"SESSION_CHANGED\",\"sessionId\":8}"));
    }

    @Test
    void malformedFramesCloseTheSocketAndClosingStopsSignals() throws Exception {
        WebSocketSession bad = socket("b");
        gateway.handleTextMessage(bad, new TextMessage("{\"type\":\"AUTH\"}"));
        verify(bad).close(CloseStatus.BAD_DATA);

        WebSocketSession viewer = socket("v");
        gateway.handleTextMessage(viewer, new TextMessage("{\"type\":\"WATCH\",\"sessionId\":9}"));
        gateway.afterConnectionClosed(viewer, CloseStatus.NORMAL);
        gateway.publish(9L);
        assertFalse(gateway.watchers.containsKey(9L));
        verify(viewer, never()).sendMessage(new TextMessage("{\"type\":\"SESSION_CHANGED\",\"sessionId\":9}"));
    }

    @Test
    void oneSocketWatchesAFewGamesAtMost() throws Exception {
        WebSocketSession many = socket("m");
        for (int i = 1; i <= SessionLiveGateway.MAX_WATCHES_PER_SOCKET + 1; i++) {
            gateway.handleTextMessage(many, new TextMessage("{\"type\":\"WATCH\",\"sessionId\":" + (100 + i) + "}"));
        }
        verify(many).sendMessage(new TextMessage("{\"type\":\"WATCH_REFUSED\",\"sessionId\":"
                + (100 + SessionLiveGateway.MAX_WATCHES_PER_SOCKET + 1) + "}"));
    }

    @Test
    void cancellingOrEditingTheGameAndTheWaitingListAreSignalledToo() throws Exception {
        WebSocketSession guest = socket("w");
        gateway.handleTextMessage(guest, new TextMessage("{\"type\":\"WATCH\",\"sessionId\":9,\"guestToken\":\"tok\"}"));
        var game = new com.example.desporto24.model.Session(); game.setId(9L);
        new SessionLiveEntityListener().changed(game);
        var wait = new com.example.desporto24.model.session.SessionWaitlist();
        org.springframework.test.util.ReflectionTestUtils.setField(wait, "session", game);
        new SessionLiveEntityListener().changed(wait);
        verify(guest, times(2)).sendMessage(new TextMessage("{\"type\":\"SESSION_CHANGED\",\"sessionId\":9}"));
    }
}
