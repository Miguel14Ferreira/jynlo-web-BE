package com.example.desporto24.controllers;

import com.example.desporto24.model.dto.chat.InboxReadRequest;
import com.example.desporto24.service.InboxSummaryService;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class InboxMarkAllReadTest {
    private final InboxSummaryService service = mock(InboxSummaryService.class);
    private final InboxController controller = new InboxController(service);
    private final UsernamePasswordAuthenticationToken ana = new UsernamePasswordAuthenticationToken("ana", null, List.of());

    @Test
    void marksEveryConversationInOneRequestAndSkipsOnesThatFail() {
        InboxReadRequest a = new InboxReadRequest("direct", "rui", 10L);
        InboxReadRequest b = new InboxReadRequest("community", "7", 20L);
        InboxReadRequest c = new InboxReadRequest("session", "9", 30L);
        when(service.markRead("ana", b)).thenThrow(new IllegalStateException("gone"));

        Map<String, Integer> result = controller.markAllRead(List.of(a, b, c), ana);

        assertEquals(2, result.get("marked"));
        verify(service).markRead("ana", a);
        verify(service).markRead("ana", c);
    }

    @Test
    void anEmptyListDoesNothing() {
        assertEquals(0, controller.markAllRead(List.of(), ana).get("marked"));
        verifyNoInteractions(service);
    }
}
