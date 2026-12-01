package com.example.desporto24.controllers;

import com.example.desporto24.service.EmailService;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AdminOutreachControllerTest {
    @Test
    void sendsFromTheJynloAddressWithRepliesToItAndStopsAtTheDailyLimit() {
        EmailService email = mock(EmailService.class);
        when(email.sendOutreach(anyString(), anyString(), anyString(), anyString(), anyString(), anyString(), any()))
                .thenReturn("re_1");
        AdminOutreachController controller = new AdminOutreachController(email);
        var body = new AdminOutreachController.OutreachEmail("clube@example.com", "Olá", "<p>Olá</p>", null);
        var receipt = controller.send(body);
        assertEquals("re_1", receipt.id());
        verify(email).sendOutreach(eq("Miguel Ferreira · Jynlo"), eq("geral@jynlosports.com"), eq("geral@jynlosports.com"),
                eq("clube@example.com"), eq("Olá"), eq("<p>Olá</p>"), isNull());
        for (int i = 1; i < AdminOutreachController.DAILY_LIMIT; i++) controller.send(body);
        var limit = assertThrows(ResponseStatusException.class, () -> controller.send(body));
        assertEquals(429, limit.getStatusCode().value());
    }
}
