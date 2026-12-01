package com.example.desporto24.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Collects Content-Security-Policy report-only violations from browsers while a stricter policy is trialled.
 * Only the directive and the blocked origin (never paths, query strings or the page user) are kept, in memory,
 * with a fixed cap, so the public endpoint cannot be used to store data or grow memory.
 */
@Slf4j
@Service
public class CspReportService {
    public static final int MAX_BODY = 16_384;
    static final int MAX_KEYS = 300;
    private final ObjectMapper mapper = new ObjectMapper();
    private final Map<String, Entry> entries = new ConcurrentHashMap<>();

    public record Summary(String directive, String blocked, long count, Instant firstSeen, Instant lastSeen) {}

    private static final class Entry {
        final AtomicLong count = new AtomicLong();
        final Instant firstSeen = Instant.now();
        volatile Instant lastSeen = Instant.now();
    }

    public void record(String body) {
        if (body == null || body.isBlank() || body.length() > MAX_BODY) return;
        JsonNode root;
        try { root = mapper.readTree(body); } catch (Exception ignored) { return; }
        // Old format {"csp-report":{…}}; Reporting API sends an array of {"type":"csp-violation","body":{…}}.
        if (root.isArray()) { for (JsonNode item : root) one(item.path("body"), true); return; }
        one(root.path("csp-report"), false);
    }

    private void one(JsonNode r, boolean modern) {
        if (r == null || r.isMissingNode() || !r.isObject()) return;
        String directive = text(r, modern ? "effectiveDirective" : "effective-directive");
        if (directive.isBlank()) directive = text(r, modern ? "violatedDirective" : "violated-directive");
        directive = directive.split(" ")[0].toLowerCase(Locale.ROOT);
        if (!directive.matches("[a-z-]{2,40}")) return;
        String blocked = origin(text(r, modern ? "blockedURL" : "blocked-uri"));
        String key = directive + " " + blocked;
        Entry entry = entries.get(key);
        if (entry == null) {
            if (entries.size() >= MAX_KEYS) return;
            entry = entries.computeIfAbsent(key, k -> new Entry());
            if (entry.count.get() == 0) log.info("CSP report-only: {} would block {}", directive, blocked);
        }
        entry.count.incrementAndGet();
        entry.lastSeen = Instant.now();
    }

    /** "inline", "eval", "data", "blob" or scheme://host[:port]; never a path or query. */
    static String origin(String raw) {
        String v = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (v.isEmpty()) return "(empty)";
        if (v.equals("inline") || v.equals("eval") || v.equals("wasm-eval") || v.equals("self")) return v;
        if (v.startsWith("data:") || v.equals("data")) return "data";
        if (v.startsWith("blob:") || v.equals("blob")) return "blob";
        try {
            URI uri = URI.create(v.length() > 500 ? v.substring(0, 500) : v);
            if (uri.getScheme() == null || uri.getHost() == null) return "(other)";
            String o = uri.getScheme() + "://" + uri.getHost() + (uri.getPort() > 0 ? ":" + uri.getPort() : "");
            return o.length() > 120 ? "(other)" : o;
        } catch (Exception e) {
            return "(other)";
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? "" : v.asText("");
    }

    public List<Summary> summary() {
        return entries.entrySet().stream()
                .map(e -> {
                    String[] parts = e.getKey().split(" ", 2);
                    return new Summary(parts[0], parts[1], e.getValue().count.get(), e.getValue().firstSeen, e.getValue().lastSeen);
                })
                .sorted(Comparator.comparingLong(Summary::count).reversed())
                .toList();
    }
}
