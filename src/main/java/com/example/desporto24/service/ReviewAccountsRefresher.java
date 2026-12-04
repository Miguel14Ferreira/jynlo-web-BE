package com.example.desporto24.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Keeps {@link QaAccounts} in step with the accounts marked review_account. */
@Component
@RequiredArgsConstructor
public class ReviewAccountsRefresher {
    private final JdbcTemplate jdbc;

    @Scheduled(initialDelay = 10_000, fixedDelay = 300_000)
    public void refresh() {
        try {
            Set<String> names = new HashSet<>();
            jdbc.query("select username from desporto24.profile where review_account",
                    rs -> { String u = rs.getString(1); if (u != null) names.add(u.trim().toLowerCase(Locale.ROOT)); });
            QaAccounts.replaceReviewUsernames(names);
        } catch (RuntimeException ignored) {
            // Keep the last known list; the next run tries again.
        }
    }
}
