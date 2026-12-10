package com.example.desporto24.controllers;

import com.example.desporto24.email.EmailSender;
import com.example.desporto24.security.SensitiveActionRateLimiter;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class VenueOnboardingControllerTest {
    private final EmailSender emails = mock(EmailSender.class);
    private final SensitiveActionRateLimiter limiter = mock(SensitiveActionRateLimiter.class);
    private final VenueOnboardingController controller = new VenueOnboardingController(emails, limiter);

    private VenueOnboardingController.OnboardingRequest request(String website, String email) {
        return new VenueOnboardingController.OnboardingRequest("Clube <b>X</b>", "Rua A, Lisboa", "2 padel interior",
                "90 min, 24 €", "Seg-Sex 9-23", "Ana", "912345678", email, "MB WAY", "", website);
    }

    @Test
    void sendsEscapedDetailsToTheTeam() {
        controller.submit(request(null, "ana@clube.pt"));
        ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);
        verify(emails).send(eq("geral@jynlosports.com"), eq("Pedido de recinto: Clube <b>X</b>"), html.capture());
        assertThat(html.getValue()).contains("Clube &lt;b&gt;X&lt;/b&gt;").contains("912345678");
    }

    @Test
    void dropsBotsAndRejectsBadEmail() {
        controller.submit(request("http://spam", "ana@clube.pt"));
        verifyNoInteractions(emails);
        assertThatThrownBy(() -> controller.submit(request(null, "não-é-email"))).isInstanceOf(ResponseStatusException.class);
        verify(emails, never()).send(anyString(), anyString(), anyString());
    }
}
