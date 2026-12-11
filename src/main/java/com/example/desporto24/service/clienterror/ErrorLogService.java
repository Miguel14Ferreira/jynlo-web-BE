package com.example.desporto24.service.clienterror;

import com.example.desporto24.email.EmailSender;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Keeps errors from the app, the website and the server grouped (one row per distinct error, with a
 * count), so the team can see them in the administration and gets one email a day when there are any.
 * Only already-cleaned text is stored (no usernames, emails, tokens or phone numbers). Kept 30 days.
 */
@Service
public class ErrorLogService {
    static final String TEAM_INBOX = "geral@jynlosports.com";
    static final int MAX_ROWS = 5000;
    static final int KEEP_DAYS = 30;
    private static final Logger log = LoggerFactory.getLogger(ErrorLogService.class);
    private static final Pattern NUMBER_SEGMENT = Pattern.compile("/\\d+(?=/|$)");

    private final JdbcTemplate jdbc;
    private final Clock clock;
    @Autowired(required = false)
    private EmailSender emails;

    @Autowired
    public ErrorLogService(JdbcTemplate jdbc) { this(jdbc, Clock.systemUTC()); }

    ErrorLogService(JdbcTemplate jdbc, Clock clock) { this.jdbc = jdbc; this.clock = clock; }

    void setEmails(EmailSender emails) { this.emails = emails; }

    public record ErrorItem(long id, String platform, String appVersion, String route, String message, String stack,
                            boolean fatal, long occurrences, Instant firstSeen, Instant lastSeen, Instant resolvedAt) {}

    /** /api/venues/7104/claims → /api/venues/{id}/claims, so the same error on different ids groups together. */
    static String normaliseRoute(String route) {
        if (route == null) return "";
        String r = route.split("[?#]", 2)[0];
        return NUMBER_SEGMENT.matcher(r).replaceAll("/{id}");
    }

    static String fingerprint(String platform, String message, String stack, String route) {
        String firstFrame = stack == null || stack.isBlank() ? "" : stack.lines().findFirst().orElse("");
        String digits = message.replaceAll("\\d+", "#");
        String key = platform + '|' + digits + '|' + firstFrame.replaceAll(":\\d+", "") + '|' + ("server".equals(platform) ? route : "");
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            return Integer.toHexString(key.hashCode());
        }
    }

    /** Fields must already be cleaned by {@link ClientErrorReporter#clean}. Never throws. */
    public void record(String platform, String appVersion, String route, String message, String stack, boolean fatal) {
        try {
            if (message == null || message.isBlank()) return;
            String p = platform == null ? "web" : platform.toLowerCase(Locale.ROOT);
            String r = normaliseRoute(route);
            String fp = fingerprint(p, message, stack, r);
            Timestamp now = Timestamp.from(clock.instant());
            int updated = jdbc.update("""
                    UPDATE desporto24.error_report SET occurrences = occurrences + 1, last_seen = ?, resolved_at = NULL,
                      app_version = COALESCE(?, app_version), fatal = fatal OR ?
                    WHERE fingerprint = ?""", now, blankToNull(appVersion), fatal, fp);
            if (updated > 0) return;
            Long rows = jdbc.queryForObject("SELECT COUNT(*) FROM desporto24.error_report", Long.class);
            if (rows != null && rows >= MAX_ROWS) return;
            jdbc.update("""
                    INSERT INTO desporto24.error_report (fingerprint, platform, app_version, route, message, stack, fatal,
                      occurrences, first_seen, last_seen) VALUES (?, ?, ?, ?, ?, ?, ?, 1, ?, ?)
                    ON CONFLICT (fingerprint) DO UPDATE SET occurrences = desporto24.error_report.occurrences + 1,
                      last_seen = EXCLUDED.last_seen, resolved_at = NULL""",
                    fp, p, blankToNull(appVersion), blankToNull(r), message, blankToNull(stack), fatal, now, now);
        } catch (RuntimeException e) {
            log.debug("Could not store error report: {}", e.getClass().getSimpleName());
        }
    }

    /** An unhandled exception in a request: stored with the exception type, message and our own top frames. */
    public void recordServer(Throwable error, String path) {
        if (error == null) return;
        StringBuilder stack = new StringBuilder();
        int frames = 0;
        for (StackTraceElement f : error.getStackTrace()) {
            if (!f.getClassName().startsWith("com.example.desporto24")) continue;
            stack.append(f.getClassName().replace("com.example.desporto24.", "")).append('.').append(f.getMethodName())
                    .append(':').append(f.getLineNumber()).append('\n');
            if (++frames >= 8) break;
        }
        String message = error.getClass().getSimpleName() + (error.getMessage() == null ? "" : ": " + error.getMessage());
        record("server", null, ClientErrorReporter.clean(path, ClientErrorReporter.MAX_ROUTE, false),
                ClientErrorReporter.clean(message, ClientErrorReporter.MAX_MESSAGE, false),
                ClientErrorReporter.clean(stack.toString(), ClientErrorReporter.MAX_STACK, true), true);
    }

    public List<ErrorItem> list(int days, boolean includeResolved) {
        Instant since = clock.instant().minus(Duration.ofDays(Math.max(1, Math.min(days, KEEP_DAYS))));
        return jdbc.query("""
                SELECT id, platform, app_version, route, message, stack, fatal, occurrences, first_seen, last_seen, resolved_at
                FROM desporto24.error_report WHERE last_seen >= ? AND (? OR resolved_at IS NULL)
                ORDER BY (resolved_at IS NULL) DESC, last_seen DESC LIMIT 300""",
                (rs, i) -> new ErrorItem(rs.getLong("id"), rs.getString("platform"), rs.getString("app_version"),
                        rs.getString("route"), rs.getString("message"), rs.getString("stack"), rs.getBoolean("fatal"),
                        rs.getLong("occurrences"), rs.getTimestamp("first_seen").toInstant(),
                        rs.getTimestamp("last_seen").toInstant(),
                        rs.getTimestamp("resolved_at") == null ? null : rs.getTimestamp("resolved_at").toInstant()),
                Timestamp.from(since), includeResolved);
    }

    /** Marked as dealt with; if it happens again it reopens by itself. */
    public void resolve(long id) {
        jdbc.update("UPDATE desporto24.error_report SET resolved_at = ? WHERE id = ?", Timestamp.from(clock.instant()), id);
    }

    public int resolveAll() {
        return jdbc.update("UPDATE desporto24.error_report SET resolved_at = ? WHERE resolved_at IS NULL", Timestamp.from(clock.instant()));
    }

    /** Every morning: one email to the team if anything went wrong in the last 24 hours; then old rows are removed. */
    @Scheduled(cron = "0 43 8 * * *", zone = "Europe/Lisbon")
    public void dailyDigest() {
        try {
            jdbc.update("DELETE FROM desporto24.error_report WHERE last_seen < ?",
                    Timestamp.from(clock.instant().minus(Duration.ofDays(KEEP_DAYS))));
            if (emails == null) return;
            List<ErrorItem> open = list(1, false);
            if (open.isEmpty()) return;
            long total = open.stream().mapToLong(ErrorItem::occurrences).sum();
            StringBuilder html = new StringBuilder("<p>Erros nas últimas 24 horas na Jynlo: <b>")
                    .append(open.size()).append("</b> diferentes.</p><ul>");
            open.stream().limit(20).forEach(e -> html.append("<li><b>").append(HtmlUtils.htmlEscape(label(e.platform())))
                    .append("</b> · ").append(e.occurrences()).append("× · ")
                    .append(HtmlUtils.htmlEscape(e.message())).append(e.route() == null ? "" : " <i>(" + HtmlUtils.htmlEscape(e.route()) + ")</i>")
                    .append("</li>"));
            html.append("</ul><p>Vê os detalhes e marca como resolvidos em Administração → Erros.</p>");
            emails.send(TEAM_INBOX, "Jynlo: " + open.size() + " erro(s) nas últimas 24 h (" + total + " ocorrências)", html.toString());
        } catch (RuntimeException e) {
            log.warn("Error digest failed: {}", e.getClass().getSimpleName());
        }
    }

    static String label(String platform) {
        return switch (platform) {
            case "server" -> "Servidor";
            case "android" -> "App Android";
            case "ios" -> "App iPhone";
            default -> "Site";
        };
    }

    private static String blankToNull(String s) { return s == null || s.isBlank() ? null : s; }
}
