package com.example.desporto24.service;

import com.example.desporto24.model.WebPushSubscription;
import com.example.desporto24.repository.WebPushSubscriptionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Browser notifications with the site closed (Web Push). Off until VAPID keys are set
 * (JYNLO_WEB_PUSH_PUBLIC_KEY / JYNLO_WEB_PUSH_PRIVATE_KEY); then every alert that goes to the phones
 * also goes to the browsers the person turned notifications on in.
 */
@Slf4j
@Service
public class WebPushService {
    /** Only real browser push services: never send requests to an address someone made up. */
    static final List<String> PUSH_HOSTS = List.of("fcm.googleapis.com", "updates.push.services.mozilla.com",
            "push.services.mozilla.com", ".push.apple.com", ".notify.windows.com");
    private static final int MAX_PER_ACCOUNT = 10;

    private final WebPushSubscriptionRepository subscriptions;
    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final ECPublicKey publicKey;
    private final ECPrivateKey privateKey;
    private final String publicKeyText;
    private final String subject;

    public WebPushService(WebPushSubscriptionRepository subscriptions, ObjectMapper json,
                          @Value("${JYNLO_WEB_PUSH_PUBLIC_KEY:}") String publicKey,
                          @Value("${JYNLO_WEB_PUSH_PRIVATE_KEY:}") String privateKey,
                          @Value("${JYNLO_WEB_PUSH_SUBJECT:mailto:suporte@jynlosports.com}") String subject) {
        this.subscriptions = subscriptions;
        this.json = json;
        ECPublicKey pub = null;
        ECPrivateKey priv = null;
        try {
            if (!publicKey.isBlank() && !privateKey.isBlank()) {
                pub = WebPushCrypto.publicKey(WebPushCrypto.b64(publicKey));
                priv = WebPushCrypto.privateKey(WebPushCrypto.b64(privateKey));
                if (!WebPushCrypto.matches(pub, priv)) { pub = null; priv = null; log.warn("JYNLO_WEB_PUSH_CONFIG keys do not match"); }
            }
        } catch (Exception e) {
            pub = null; priv = null;
            log.warn("JYNLO_WEB_PUSH_CONFIG invalid keys");
        }
        this.publicKey = pub;
        this.privateKey = priv;
        this.publicKeyText = pub == null ? null : WebPushCrypto.b64(WebPushCrypto.raw(pub));
        this.subject = subject.startsWith("mailto:") || subject.startsWith("https://") ? subject : "mailto:suporte@jynlosports.com";
        log.info("JYNLO_WEB_PUSH_CONFIG enabled={}", pub != null);
    }

    public boolean enabled() { return publicKey != null; }

    /** The public VAPID key the browser needs to subscribe; null while browser notifications are off. */
    public String publicKey() { return publicKeyText; }

    public record Subscription(String endpoint, String p256dh, String auth, String language) {}

    static boolean allowedEndpoint(String endpoint) {
        if (endpoint == null || endpoint.length() > 1024) return false;
        try {
            URI uri = URI.create(endpoint);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            if (!"https".equals(uri.getScheme()) || uri.getUserInfo() != null || (uri.getPort() != -1 && uri.getPort() != 443)) return false;
            return PUSH_HOSTS.stream().anyMatch(h -> h.startsWith(".") ? host.endsWith(h) && host.length() > h.length() : host.equals(h));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** Saves (or moves to this account) one browser. Returns false for anything that is not a real push subscription. */
    @Transactional
    public boolean subscribe(String username, Subscription request) {
        if (!enabled() || username == null || request == null || !allowedEndpoint(request.endpoint())) return false;
        byte[] key, auth;
        try {
            key = WebPushCrypto.b64(request.p256dh());
            auth = WebPushCrypto.b64(request.auth());
            WebPushCrypto.publicKey(key);
        } catch (Exception e) {
            return false;
        }
        if (auth.length != 16) return false;
        String account = username.toLowerCase(Locale.ROOT);
        WebPushSubscription row = subscriptions.findByEndpoint(request.endpoint()).orElseGet(WebPushSubscription::new);
        if (row.getId() == null && subscriptions.countByUsername(account) >= MAX_PER_ACCOUNT) {
            // Oldest browser makes room: someone who keeps clearing data should not lose notifications.
            var all = subscriptions.findTop10ByUsernameOrderByUpdatedAtDesc(account);
            if (!all.isEmpty()) subscriptions.delete(all.get(all.size() - 1));
        }
        row.setUsername(account);
        row.setEndpoint(request.endpoint());
        row.setP256dh(WebPushCrypto.b64(key));
        row.setAuth(WebPushCrypto.b64(auth));
        String lang = request.language() == null ? "pt" : request.language().toLowerCase(Locale.ROOT);
        row.setLanguage(lang.startsWith("en") ? "en" : lang.startsWith("es") ? "es" : "pt");
        row.setUpdatedAt(Instant.now());
        subscriptions.save(row);
        return true;
    }

    /** Only the account that owns the browser can remove it. */
    @Transactional
    public void unsubscribe(String username, String endpoint) {
        if (username == null || endpoint == null) return;
        subscriptions.findByEndpoint(endpoint)
                .filter(row -> row.getUsername().equalsIgnoreCase(username))
                .ifPresent(subscriptions::delete);
    }

    /** Where a click on the notification takes the person on the site. */
    static String urlFor(String category) {
        if (category == null) return "/menu/notifications";
        if (category.startsWith("CHAT_") || category.startsWith("CALL_")) return "/menu/messages";
        return "/menu/notifications";
    }

    /**
     * Sends the same alert the phones get to every browser of this account. Text per browser language;
     * gone browsers (404/410) are removed. Never throws.
     */
    public void send(String account, Long notificationId, String category, String[] preview, String conv, String caller) {
        if (!enabled() || account == null) return;
        List<WebPushSubscription> targets;
        try { targets = subscriptions.findTop10ByUsernameOrderByUpdatedAtDesc(account); } catch (RuntimeException e) { return; }
        for (WebPushSubscription target : targets) {
            if (!account.equalsIgnoreCase(target.getUsername()) || !allowedEndpoint(target.getEndpoint())) continue;
            String[] text = "CALL_INCOMING".equals(category) && caller != null
                    ? MobilePushDeliveryService.callText(caller, target.getLanguage())
                    : preview != null ? preview : MobilePushDeliveryService.text(category, target.getLanguage());
            var payload = new LinkedHashMap<String, Object>();
            payload.put("title", text[0]);
            payload.put("body", text[1]);
            payload.put("url", urlFor(category));
            payload.put("tag", conv != null ? conv : "jynlo-" + (category == null ? "alert" : category.toLowerCase(Locale.ROOT)));
            payload.put("id", notificationId);
            if ("CALL_INCOMING".equals(category)) payload.put("call", true);
            deliver(target, payload, category);
        }
    }

    void deliver(WebPushSubscription target, Map<String, Object> payload, String category) {
        try {
            byte[] body = WebPushCrypto.encrypt(json.writeValueAsBytes(payload),
                    WebPushCrypto.b64(target.getP256dh()), WebPushCrypto.b64(target.getAuth()));
            boolean urgent = category != null && (category.startsWith("CALL_") || "CHAT_MESSAGE".equals(category));
            HttpRequest request = HttpRequest.newBuilder(URI.create(target.getEndpoint()))
                    .timeout(Duration.ofSeconds(5))
                    .header("Authorization", WebPushCrypto.vapidAuthorization(target.getEndpoint(), subject, publicKey, privateKey,
                            Instant.now().getEpochSecond()))
                    .header("Content-Encoding", "aes128gcm")
                    .header("Content-Type", "application/octet-stream")
                    // A call is only useful while it rings.
                    .header("TTL", "CALL_INCOMING".equals(category) ? "60" : "86400")
                    .header("Urgency", urgent ? "high" : "normal")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build();
            int status = http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
            if (status == 404 || status == 410) {
                subscriptions.delete(target);
                log.info("JYNLO_WEB_PUSH_GONE");
            } else if (status >= 200 && status < 300) {
                log.info("JYNLO_WEB_PUSH_SENT");
            } else {
                log.warn("JYNLO_WEB_PUSH_HTTP status={}", status);
            }
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            log.warn("JYNLO_WEB_PUSH_FAILED type={}", e.getClass().getSimpleName());
        }
    }
}
