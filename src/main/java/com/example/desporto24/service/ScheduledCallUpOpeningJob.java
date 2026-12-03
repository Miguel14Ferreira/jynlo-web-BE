package com.example.desporto24.service;

import com.example.desporto24.repository.SessionRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * "Inscrições abertas": a scheduled call-up tells the community members when it opens.
 * Openings older than six hours (e.g. the server was down) are skipped rather than sent late.
 */
@Slf4j
// Production beans are lazy: without this the job would never be created.
@Component
@org.springframework.context.annotation.Lazy(false)
public class ScheduledCallUpOpeningJob {
    static final Duration TOO_LATE = Duration.ofHours(6);

    private final SessionRepository sessions;
    private final CallUpOpeningAnnouncer announcer;
    private final boolean enabled;
    Clock clock = Clock.systemUTC();

    public ScheduledCallUpOpeningJob(SessionRepository sessions, CallUpOpeningAnnouncer announcer,
                                     @Value("${jynlo.callups.opening-alerts-enabled:true}") boolean enabled) {
        this.sessions = sessions;
        this.announcer = announcer;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${jynlo.callups.opening-check-ms:60000}",
               initialDelayString = "${jynlo.callups.opening-initial-delay-ms:120000}")
    public void run() {
        if (!enabled) return;
        Instant now = clock.instant();
        List<Long> due = sessions.findScheduledCallUpsToAnnounce(
                now, now.minus(TOO_LATE), Date.from(now), PageRequest.of(0, 20));
        for (Long id : due) {
            try {
                int sent = announcer.announce(id, now);
                log.info("callup_opening_alerts session={} recipients={}", id, sent);
            } catch (RuntimeException failed) {
                log.warn("Call-up opening alert failed for session {}", id, failed);
            }
        }
    }
}
