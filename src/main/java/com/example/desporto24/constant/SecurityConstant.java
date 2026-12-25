package com.example.desporto24.constant;

public final class SecurityConstant {

    private SecurityConstant() {
    }

    public static final long EXPIRATION_TIME = 3600000;
    public static final String TOKEN_PREFIX = "Bearer ";
    public static final String JWT_TOKEN_HEADER = "Jwt-Token";
    public static final String TOKEN_CANNOT_BE_VERIFIED = "Não é possível verificar o token";
    public static final String DESPORTO_24 = "Desporto 24";
    public static final String DESPORTO_24_ADMINISTRATION = "Desporto 24 APP";
    public static final String AUTHORITIES = "Authorities";
    public static final String TOKEN_VERSION = "Token-Version";
    public static final String TOKEN_TYPE = "Token-Type";
    public static final String ACCESS_TOKEN_TYPE = "access";
    public static final String REFRESH_TOKEN_TYPE = "refresh";
    public static final String REFRESH_TOKEN_COOKIE = "desporto24_refresh";
    public static final String FORBIDDEN_MESSAGE = "Tu percisas de efetuar o login para aceder a esta página";
    public static final String ACCESS_DENIED_MESSAGE = "Tu não tens permissão para aceder a esta página";
    public static final String OPTIONS_HTTP_METHOD = "OPTIONS";

    public static final String[] PUBLIC_GET_URLS = {
            "/api/communities/search",
            "/api/public/companies/*",
            "/api/public/companies/profile/*",
            "/api/public/venues/*/company",
            "/api/communities/*/presentation",
            "/api/sessions",
            "/api/sessions/*/public-preview",
            // Opt-in public tournament page (table and results, no members list).
            "/api/public/tournaments/*",
            // Opt-in public season ranking of a community (handles and results only).
            "/api/public/communities/*/ranking",
            // Teams of one game, opened from the organiser's WhatsApp link (needs its secret token).
            "/api/public/sessions/*/teams",
            // Link-preview page for chat and social crawlers; same data as public-preview.
            "/api/share/sessions/*",
            "/api/share/sessions/*/image.png",
            "/api/public/sitemap.xml",
            "/api/public/venues/prerender",
            "/api/share/communities/*",
            "/api/share/profiles/*",
            "/api/share/profiles/*/image.png",
            "/api/share/posts/*",
            "/api/venues",
            "/api/venues/*",
            "/api/venues/*/ratings/summary",
            // Jynlo court bookings: which venues accept them, their courts and free slots.
            "/api/venues/*/booking-offer",
            "/api/venues/*/booking-slots",
            "/api/venue-bookings/accepting",
            "/api/venue-bookings/search"
    };

    public static final String[] PUBLIC_URLS = {
            "/api/auth/login",
            "/api/public/venue-onboarding",
            "/api/auth/google/**",
            "/api/auth/apple/**",
            "/api/auth/facebook/**",
            "/api/auth/refresh",
            "/api/auth/mobile/refresh",
            "/api/auth/register",
            "/api/auth/register/mobile",
            "/api/auth/register/confirm",
            "/api/auth/register/resend-confirmation",
            "/api/auth/reset-password/**",
            "/api/auth/email-change/confirm",
            "/api/auth/mfa/confirm",
            "/api/auth/mfa/resend",
            "/api/client-errors",
            // Browser CSP report-only violations (directive + blocked origin only).
            "/api/csp-report",
            "/api/payments/online/stripe-webhook",
            "/api/ideas/submit",
            "/api/ideas/submit-with-attachment",
            "/api/pilot/events/access",
            "/actuator/health",
            "/actuator/health/**",
            "/media/**",
            "/error"
    };
}
