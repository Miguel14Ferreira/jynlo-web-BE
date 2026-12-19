package com.example.desporto24.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * Games paid in the app: a guest without an account who confirmed but did not pay within 15 minutes
 * loses the place, which goes to the waiting list. Guests who created an account, who are paying right
 * now, or whose game already started are never released.
 */
@Slf4j
@Component
@org.springframework.context.annotation.Lazy(false)
public class UnpaidGuestReleaseJob {
    private final SessionGuestRequestService guests;

    public UnpaidGuestReleaseJob(SessionGuestRequestService guests) {
        this.guests = guests;
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 90_000)
    public void run() {
        Instant now = Instant.now();
        for (Long id : guests.unpaidGuestsDue(now)) {
            try {
                if (guests.releaseUnpaidGuest(id, now)) log.info("Released unpaid guest place {}", id);
            } catch (RuntimeException e) {
                log.warn("Could not release unpaid guest {}: {}", id, e.getMessage());
            }
        }
    }
}
