package com.example.desporto24.service;

import com.example.desporto24.repository.session.SessionPaymentSetupRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.Date;
import java.util.List;

/**
 * Payment follow-ups for players who still owe: the day after the game and three days after (19:00 Lisbon),
 * then one summary to the organiser. Runs every 10 minutes during the day only (09:00–23:00 Lisbon).
 */
@Slf4j
@Component
@org.springframework.context.annotation.Lazy(false)
public class PaymentFollowUpJob {
    private final SessionPaymentSetupRepository setups;
    private final SessionPaymentService payments;
    private final boolean enabled;
    Clock clock = Clock.systemUTC();

    public PaymentFollowUpJob(SessionPaymentSetupRepository setups, SessionPaymentService payments,
                              @Value("${jynlo.payments.follow-ups-enabled:true}") boolean enabled) {
        this.setups = setups;
        this.payments = payments;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${jynlo.payments.follow-up-check-ms:600000}",
               initialDelayString = "${jynlo.payments.follow-up-initial-delay-ms:240000}")
    public void run() {
        if (!enabled) return;
        Instant now = clock.instant();
        if (!PostGamePaymentReminderJob.daytime(now)) return;
        List<Long> candidates = setups.findDueForPaymentFollowUp(
                Date.from(now.minus(SessionPaymentService.FOLLOW_UP_WINDOW).minus(java.time.Duration.ofDays(1))),
                PageRequest.of(0, 200));
        for (Long id : candidates) {
            try {
                payments.sendFollowUp(id, now);
            } catch (RuntimeException failed) {
                log.warn("Payment follow-up failed for session {}", id, failed);
            }
        }
    }
}
