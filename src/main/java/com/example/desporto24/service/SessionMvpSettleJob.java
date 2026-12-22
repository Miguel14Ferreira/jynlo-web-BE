package com.example.desporto24.service;

import com.example.desporto24.repository.session.SessionMvpVoteRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.Date;
import java.util.List;

/** Closes finished MVP votes and copies a clear winner to the community round of the game. */
@Slf4j
// Production beans are lazy: without this the job would never be created.
@Component
@org.springframework.context.annotation.Lazy(false)
public class SessionMvpSettleJob {

    private final SessionMvpVoteRepository votes;
    private final SessionMvpService mvp;
    private final boolean enabled;
    Clock clock = Clock.systemUTC();

    public SessionMvpSettleJob(SessionMvpVoteRepository votes, SessionMvpService mvp,
                               @Value("${jynlo.mvp.settle-enabled:true}") boolean enabled) {
        this.votes = votes;
        this.mvp = mvp;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${jynlo.mvp.settle-check-ms:600000}",
               initialDelayString = "${jynlo.mvp.settle-initial-delay-ms:240000}")
    public void run() {
        if (!enabled) return;
        Instant now = clock.instant();
        Date closedBefore = Date.from(now.minus(SessionMvpService.OPENS_AFTER_START).minus(SessionMvpService.WINDOW));
        List<Long> due = votes.dueForSettlement(closedBefore, PageRequest.of(0, 50));
        for (Long id : due) {
            try {
                mvp.settle(id, now);
            } catch (RuntimeException failed) {
                log.warn("MVP settle failed for session {}", id, failed);
            }
        }
    }
}
