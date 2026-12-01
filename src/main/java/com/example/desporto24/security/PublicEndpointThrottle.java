package com.example.desporto24.security;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Small in-memory limits for public (no sign-in) endpoints that write data, so nobody can fill
 * the database with fake rows. Per instance and bounded in size; a restart simply resets it.
 */
@Component
public class PublicEndpointThrottle {
    private final Cache<String, AtomicInteger> hourly = CacheBuilder.newBuilder()
            .expireAfterWrite(1, TimeUnit.HOURS).maximumSize(50_000).build();
    private final Cache<String, AtomicInteger> daily = CacheBuilder.newBuilder()
            .expireAfterWrite(Duration.ofDays(1)).maximumSize(1_000).build();

    /** True when this caller (e.g. an IP) is still under maxPerHour for this action. */
    public boolean allowPerHour(String action, String caller, int maxPerHour) {
        return count(hourly, action + '|' + (caller == null ? "?" : caller)) <= maxPerHour;
    }

    /** True while the whole action is still under maxPerDay. */
    public boolean allowPerDay(String action, int maxPerDay) {
        return count(daily, action) <= maxPerDay;
    }

    private static int count(Cache<String, AtomicInteger> cache, String key) {
        try {
            return cache.get(key, AtomicInteger::new).incrementAndGet();
        } catch (java.util.concurrent.ExecutionException e) {
            return Integer.MAX_VALUE;
        }
    }
}
