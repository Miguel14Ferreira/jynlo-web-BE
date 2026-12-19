package com.example.desporto24.service;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Accounts kept for end-to-end testing (and store review). They can sign in and be opened by link,
 * but never appear in any search, mention list or suggestion, so other people cannot find them.
 * Besides our own test accounts, this covers the automated test devices Google Play signs in with
 * (marked review_account in the database and loaded by {@link ReviewAccountsRefresher}).
 */
public final class QaAccounts {
    private static final Set<String> HIDDEN = Set.of("jynloteste01", "jynloteste02");
    /** Google Play pre-launch robots sign in with Google as firstname.lastname.12345@gmail.com. */
    private static final Pattern STORE_REVIEWER_EMAIL = Pattern.compile("^[a-z]+\\.[0-9]{5}@gmail\\.com$");
    private static volatile Set<String> reviewUsernames = Set.of();

    private QaAccounts() {}

    public static boolean isHidden(String username) {
        if (username == null) return false;
        String key = username.trim().toLowerCase(Locale.ROOT);
        return HIDDEN.contains(key) || reviewUsernames.contains(key);
    }

    public static boolean looksLikeStoreReviewer(String email) {
        return email != null && STORE_REVIEWER_EMAIL.matcher(email.trim().toLowerCase(Locale.ROOT)).matches();
    }

    /** Hides a robot the moment it signs up, instead of at the next refresh (up to 5 minutes later). */
    public static synchronized void addReviewUsername(String username) {
        if (username == null || username.isBlank()) return;
        java.util.Set<String> next = new java.util.HashSet<>(reviewUsernames);
        next.add(username.trim().toLowerCase(Locale.ROOT));
        reviewUsernames = Set.copyOf(next);
    }

    static void replaceReviewUsernames(Set<String> usernames) {
        reviewUsernames = Set.copyOf(usernames);
    }
}
