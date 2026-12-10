package com.example.desporto24.util;

import java.net.URI;
import java.util.Locale;
import java.util.Set;

/**
 * Links to competing booking platforms are never shown to players: the venue's
 * phone (or a search for how to book) is offered instead. Stored data is kept as is.
 */
public final class CompetitorLinks {
    private static final Set<String> HOSTS = Set.of("playtomic.io", "playtomic.com", "app.playtomic.io");

    private CompetitorLinks() {}

    public static boolean isCompetitor(String url) {
        if (url == null || url.isBlank()) return false;
        String value = url.trim();
        if (!value.matches("(?i)^[a-z][a-z0-9+.-]*://.*")) value = "https://" + value;
        try {
            String host = URI.create(value).getHost();
            if (host == null) return value.toLowerCase(Locale.ROOT).contains("playtomic");
            host = host.toLowerCase(Locale.ROOT);
            for (String h : HOSTS) if (host.equals(h) || host.endsWith("." + h)) return true;
            return host.contains("playtomic");
        } catch (IllegalArgumentException e) {
            return value.toLowerCase(Locale.ROOT).contains("playtomic");
        }
    }

    /** The URL, or null when it points to a competing platform. */
    public static String visible(String url) {
        return isCompetitor(url) ? null : url;
    }
}
