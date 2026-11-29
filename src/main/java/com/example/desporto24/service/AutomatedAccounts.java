package com.example.desporto24.service;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Accounts that look like automatic test robots (e.g. store pre-launch testers): Gmail-style address with a
 * long random number, no photo and signing in from outside Portugal. They are kept out of people suggestions
 * until an admin looks at them; nothing else changes for them.
 */
public final class AutomatedAccounts {
    static final Pattern GENERATED_EMAIL = Pattern.compile("^[a-z]+[._-]?[a-z]*[._-]?\\d{4,}@.*$");

    private AutomatedAccounts() {}

    public static boolean looksAutomated(String email, String profilePicUrl, String loginCountry) {
        String e = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        boolean noPhoto = profilePicUrl == null || profilePicUrl.isBlank();
        boolean abroad = loginCountry != null && !loginCountry.isBlank() && !"PT".equalsIgnoreCase(loginCountry.trim());
        return GENERATED_EMAIL.matcher(e).matches() && noPhoto && abroad;
    }
}
