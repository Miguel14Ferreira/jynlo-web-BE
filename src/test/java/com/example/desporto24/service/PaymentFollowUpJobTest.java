package com.example.desporto24.service;

import com.example.desporto24.repository.session.SessionPaymentSetupRepository;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class PaymentFollowUpJobTest {
    private final SessionPaymentSetupRepository setups = mock(SessionPaymentSetupRepository.class);
    private final SessionPaymentService payments = mock(SessionPaymentService.class);

    @Test
    void sendsDuringTheDayAndKeepsGoingWhenOneGameFails() {
        PaymentFollowUpJob job = new PaymentFollowUpJob(setups, payments, true);
        job.clock = Clock.fixed(Instant.parse("2026-12-21T19:05:00Z"), ZoneOffset.UTC);
        when(setups.findDueForPaymentFollowUp(any(), any())).thenReturn(List.of(1L, 2L));
        when(payments.sendFollowUp(eq(1L), any())).thenThrow(new RuntimeException("boom"));
        job.run();
        verify(payments).sendFollowUp(eq(2L), any());
    }

    @Test
    void staysQuietAtNightAndWhenSwitchedOff() {
        PaymentFollowUpJob night = new PaymentFollowUpJob(setups, payments, true);
        night.clock = Clock.fixed(Instant.parse("2026-12-21T23:30:00Z"), ZoneOffset.UTC);
        night.run();
        PaymentFollowUpJob off = new PaymentFollowUpJob(setups, payments, false);
        off.clock = Clock.fixed(Instant.parse("2026-12-21T19:05:00Z"), ZoneOffset.UTC);
        off.run();
        verifyNoInteractions(setups, payments);
    }
}
