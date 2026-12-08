package com.example.desporto24.service.payment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * The few Stripe calls Jynlo needs, over plain HTTPS. Connected accounts (Accounts v2, merchant configuration,
 * full Stripe Dashboard): each organiser or venue has their own Stripe account, Stripe collects its fees from
 * them and they receive the money directly through direct charges; Jynlo never holds it.
 * Disabled (and every payment UI hidden) until STRIPE_SECRET_KEY and STRIPE_WEBHOOK_SECRET are set.
 */
@Component
public class StripeClient {
    static final String API = "https://api.stripe.com/v1";
    static final String API_V2 = "https://api.stripe.com/v2";
    /** Accounts v2 needs an explicit version; this is the account's default version. */
    static final String V2_VERSION = "2026-11-18.endive";
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(StripeClient.class);
    static final long WEBHOOK_TOLERANCE_SECONDS = 300;

    public record CheckoutLink(String id, String url) {}

    private final String secretKey;
    private final String webhookSecret;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final ObjectMapper json = new ObjectMapper();

    public StripeClient(@Value("${desporto.stripe.secret-key:}") String secretKey,
                        @Value("${desporto.stripe.webhook-secret:}") String webhookSecret) {
        this.secretKey = secretKey == null ? "" : secretKey.trim();
        this.webhookSecret = webhookSecret == null ? "" : webhookSecret.trim();
    }

    /** Live keys (real money) or test keys. */
    public boolean live() { return secretKey.startsWith("sk_live_") || secretKey.startsWith("rk_live_"); }

    public boolean enabled() { return !secretKey.isEmpty() && !webhookSecret.isEmpty(); }

    /** A connected account (Accounts v2) that accepts cards and MB WAY and has its own full Stripe Dashboard. */
    public String createAccount(String email) {
        Map<String, Object> body = new LinkedHashMap<>();
        if (email != null && !email.isBlank()) body.put("contact_email", email.strip());
        body.put("identity", Map.of("country", "PT"));
        body.put("dashboard", "full");
        // MB WAY is what most people in Portugal pay with: requested from the start, next to cards.
        body.put("configuration", Map.of("merchant", Map.of("capabilities",
                Map.of("card_payments", Map.of("requested", true),
                        "mb_way_payments", Map.of("requested", true)))));
        body.put("defaults", Map.of("currency", "eur",
                "responsibilities", Map.of("fees_collector", "stripe", "losses_collector", "stripe")));
        return postV2("/core/accounts", body).path("id").asText();
    }

    /** Stripe's own onboarding form for the merchant configuration. */
    public String onboardingLink(String accountId, String refreshUrl, String returnUrl) {
        Map<String, Object> onboarding = new LinkedHashMap<>();
        // The configurations to collect come from the account itself (merchant); this API version takes no list.
        onboarding.put("refresh_url", refreshUrl);
        onboarding.put("return_url", returnUrl);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("account", accountId);
        body.put("use_case", Map.of("type", "account_onboarding", "account_onboarding", onboarding));
        return postV2("/core/account_links", body).path("url").asText();
    }

    /** True once the account's card payments capability is active (v2 replaces charges_enabled). */
    public boolean chargesEnabled(String accountId) {
        JsonNode account = sendWithVersion(baseV2("/core/accounts/" + URLEncoder.encode(accountId, StandardCharsets.UTF_8)
                + "?include=configuration.merchant").GET().build());
        return "active".equals(account.path("configuration").path("merchant").path("capabilities")
                .path("card_payments").path("status").asText());
    }

    /** Stripe-hosted page on the organiser's account, with the payment methods they have turned on. */
    public CheckoutLink checkout(String accountId, int amountCents, String name, String successUrl, String cancelUrl,
                                 Map<String, String> metadata) {
        return checkout(accountId, amountCents, name, successUrl, cancelUrl, metadata, null);
    }

    /** expiresAt: when Stripe closes the payment page (at least 30 minutes ahead; null = Stripe's default). */
    public CheckoutLink checkout(String accountId, int amountCents, String name, String successUrl, String cancelUrl,
                                 Map<String, String> metadata, java.time.Instant expiresAt) {
        Map<String, String> form = new LinkedHashMap<>();
        if (expiresAt != null) form.put("expires_at", String.valueOf(expiresAt.getEpochSecond()));
        form.put("mode", "payment");
        // Payment methods come from the connected account's own Dashboard settings (card, MB WAY when it is on):
        // this API version no longer accepts payment_method_types on Checkout Sessions.
        form.put("line_items[0][quantity]", "1");
        form.put("line_items[0][price_data][currency]", "eur");
        form.put("line_items[0][price_data][unit_amount]", String.valueOf(amountCents));
        form.put("line_items[0][price_data][product_data][name]", name);
        form.put("success_url", successUrl);
        form.put("cancel_url", cancelUrl);
        form.put("locale", "pt");
        metadata.forEach((k, v) -> {
            form.put("metadata[" + k + "]", v);
            form.put("payment_intent_data[metadata][" + k + "]", v);
        });
        JsonNode node = post("/checkout/sessions", form, accountId);
        return new CheckoutLink(node.path("id").asText(), node.path("url").asText());
    }

    /**
     * Full refund of a payment made on a connected account. The idempotency key makes a repeated call
     * (retry, double click) return the same refund instead of refunding twice.
     */
    public void refund(String accountId, String paymentIntentId, String idempotencyKey) {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("payment_intent", paymentIntentId);
        String body = form.entrySet().stream()
                .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        HttpRequest.Builder request = base("/refunds").header("Content-Type", "application/x-www-form-urlencoded")
                .header("Idempotency-Key", idempotencyKey)
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (accountId != null) request.header("Stripe-Account", accountId);
        send(request.build());
    }

    /** Checks the Stripe-Signature header and returns the parsed event, or throws 400. */
    public JsonNode verifiedEvent(String payload, String signatureHeader) {
        if (!enabled()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        if (!validSignature(payload, signatureHeader, webhookSecret, Instant.now())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Assinatura inválida");
        }
        try {
            return json.readTree(payload);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Evento inválido");
        }
    }

    static boolean validSignature(String payload, String header, String secret, Instant now) {
        if (payload == null || header == null || secret == null || secret.isEmpty()) return false;
        Long timestamp = null;
        java.util.List<String> signatures = new java.util.ArrayList<>();
        for (String part : header.split(",")) {
            String[] kv = part.trim().split("=", 2);
            if (kv.length != 2) continue;
            if (kv[0].equals("t")) {
                try { timestamp = Long.parseLong(kv[1]); } catch (NumberFormatException ignored) { return false; }
            } else if (kv[0].equals("v1")) {
                signatures.add(kv[1]);
            }
        }
        if (timestamp == null || signatures.isEmpty()) return false;
        if (Math.abs(now.getEpochSecond() - timestamp) > WEBHOOK_TOLERANCE_SECONDS) return false;
        String expected = hmac(secret, timestamp + "." + payload);
        byte[] expectedBytes = expected.getBytes(StandardCharsets.UTF_8);
        return signatures.stream().anyMatch(s -> MessageDigest.isEqual(expectedBytes, s.getBytes(StandardCharsets.UTF_8)));
    }

    static String hmac(String secret, String message) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(message.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private JsonNode post(String path, Map<String, String> form, String stripeAccount) {
        String body = form.entrySet().stream()
                .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        HttpRequest.Builder request = base(path).header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (stripeAccount != null) request.header("Stripe-Account", stripeAccount);
        return send(request.build());
    }

    private JsonNode postV2(String path, Map<String, Object> body) {
        try {
            return sendWithVersion(baseV2(path).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build());
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private HttpRequest.Builder baseV2(String path) {
        if (!enabled()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Os pagamentos na app ainda não estão ativos.");
        return HttpRequest.newBuilder(URI.create(API_V2 + path))
                .timeout(Duration.ofSeconds(20))
                .header("Authorization", "Bearer " + secretKey)
                .header("Stripe-Version", V2_VERSION);
    }

    private JsonNode sendWithVersion(HttpRequest request) { return send(request); }

    private JsonNode get(String path) {
        return send(base(path).GET().build());
    }

    private HttpRequest.Builder base(String path) {
        if (!enabled()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Os pagamentos na app ainda não estão ativos.");
        return HttpRequest.newBuilder(URI.create(API + path))
                .timeout(Duration.ofSeconds(20))
                .header("Authorization", "Bearer " + secretKey);
    }

    private JsonNode send(HttpRequest request) {
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            JsonNode node = json.readTree(response.body());
            if (response.statusCode() >= 300) {
                // Stripe's own explanation (never contains our keys) so problems can be fixed from the logs.
                log.warn("Stripe {} {} -> {}: {}", request.method(), request.uri().getPath(), response.statusCode(),
                        node.path("error").path("message").asText(node.path("error").path("code").asText("")));
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "O serviço de pagamentos não respondeu como esperado. Tenta daqui a pouco.");
            }
            return node;
        } catch (ResponseStatusException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "O serviço de pagamentos não respondeu.");
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "O serviço de pagamentos não respondeu.");
        }
    }
}
