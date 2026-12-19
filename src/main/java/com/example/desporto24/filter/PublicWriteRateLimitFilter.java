package com.example.desporto24.filter;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

/**
 * Per-IP hourly limits for the endpoints anyone can call without signing in (sign-up, sign-in,
 * password reset, guest joins and chat, idea submissions). Stops bots from creating accounts in
 * bulk, guessing passwords across many usernames or filling games with fake guests.
 * The limits are generous for real people sharing one network (a café, a sports club).
 * Per instance and in memory; the per-account limits elsewhere still apply.
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class PublicWriteRateLimitFilter extends OncePerRequestFilter {

    record Rule(String bucket, Pattern path, int maxPerHour) {}

    static final List<Rule> RULES = List.of(
            new Rule("register", Pattern.compile("^/api/auth/(register(/mobile)?|(google|apple|facebook)/register)$"), 10),
            new Rule("login", Pattern.compile("^/api/auth/(login|(google|apple|facebook)(/.*)?)$"), 120),
            new Rule("mfa", Pattern.compile("^/api/auth/mfa/(confirm|resend)$"), 30),
            new Rule("reset", Pattern.compile("^/api/auth/reset-password/.*$"), 10),
            new Rule("resend", Pattern.compile("^/api/auth/register/resend-confirmation$"), 10),
            new Rule("guest-join", Pattern.compile("^/api/sessions/[^/]+/guest-requests$"), 40),
            new Rule("guest-chat", Pattern.compile("^/api/sessions/[^/]+/messages/guest-chat/send$"), 150),
            new Rule("guest", Pattern.compile("^/api/sessions/[^/]+/(guest-.*|messages/guest-chat/.*)$"), 6000),
            new Rule("ideas", Pattern.compile("^/api/ideas/submit.*$"), 10),
            new Rule("venue-onboarding", Pattern.compile("^/api/public/venue-onboarding$"), 10),
            new Rule("reports", Pattern.compile("^/api/(client-errors|csp-report)$"), 300)
    );

    private final Cache<String, AtomicInteger> counters = CacheBuilder.newBuilder()
            .expireAfterWrite(1, TimeUnit.HOURS)
            .maximumSize(200_000)
            .build();

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !"POST".equalsIgnoreCase(request.getMethod()) && !"PUT".equalsIgnoreCase(request.getMethod());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Rule rule = match(request.getRequestURI());
        if (rule != null && !allow(rule, clientAddress(request))) {
            log.warn("JYNLO_RATE_LIMITED bucket={}", rule.bucket());
            response.setStatus(429);
            response.setHeader("Retry-After", "3600");
            response.setContentType("application/json;charset=UTF-8");
            response.getWriter().write("{\"message\":\"Demasiados pedidos. Tenta novamente mais tarde.\"}");
            return;
        }
        chain.doFilter(request, response);
    }

    static Rule match(String uri) {
        if (uri == null) return null;
        for (Rule rule : RULES) {
            if (rule.path().matcher(uri).matches()) return rule;
        }
        return null;
    }

    boolean allow(Rule rule, String ip) {
        try {
            return counters.get(rule.bucket() + '|' + ip, AtomicInteger::new).incrementAndGet() <= rule.maxPerHour();
        } catch (ExecutionException e) {
            return true;
        }
    }

    /** Client address behind Cloudflare/Render: Cloudflare overwrites CF-Connecting-IP, so a client cannot fake it. */
    public static String clientAddress(HttpServletRequest request) {
        String cf = request.getHeader("CF-Connecting-IP");
        if (cf != null && !cf.isBlank()) return cf.trim();
        String trueClient = request.getHeader("True-Client-IP");
        if (trueClient != null && !trueClient.isBlank()) return trueClient.trim();
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            String[] hops = forwarded.split(",");
            return hops[hops.length - 1].trim();
        }
        return request.getRemoteAddr();
    }
}
