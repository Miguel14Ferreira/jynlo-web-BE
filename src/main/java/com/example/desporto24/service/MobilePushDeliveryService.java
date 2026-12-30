package com.example.desporto24.service;

import com.example.desporto24.repository.MobilePushDeviceRepository;
import com.example.desporto24.register.Notifications.Notifications;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Fail-closed, optional Expo transport. Chat alerts show the sender and a short preview
 * (like WhatsApp) unless the person turned previews off; everything else stays generic.
 */
@Service
@RequiredArgsConstructor
@lombok.extern.slf4j.Slf4j
public class MobilePushDeliveryService {
    private static final URI EXPO_SEND = URI.create("https://exp.host/--/api/v2/push/send");
    private final MobilePushDeviceRepository devices;
    private final com.example.desporto24.repository.MobilePushReceiptRepository receipts;
    private final NotificationPreferencesService preferences;
    private final ConversationNotificationMuteService mutes;
    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3)).build();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private ApnsVoipSender voip;

    /** Browser notifications with the site closed: same alert, same rules, sent to the person's browsers. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private WebPushService webPush;

    /** iPhone: VoIP push straight to Apple so the native call screen rings. False = use the normal alert. */
    boolean ringIphone(com.example.desporto24.model.MobilePushDevice device, String caller) {
        if (caller == null || !caller.matches("[A-Za-z0-9._@-]{1,128}")) return false;
        var result = voip.ring(device.getVoipToken(), Map.of("kind", "call", "caller", caller));
        if (result == ApnsVoipSender.Result.BAD_TOKEN) {
            device.setVoipToken(null);
            try { devices.save(device); } catch (RuntimeException ignored) { /* next registration fixes it */ }
        }
        return result == ApnsVoipSender.Result.SENT;
    }

    /** Optional so older wiring and tests keep working; without it chat alerts stay generic. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.repository.NotificationsRepository storedAlerts;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.repository.ProfileRepository profilesForAvatar;
    @Value("${desporto.public-api-url:https://api.jynlosports.com}")
    private String publicApiUrl = "https://api.jynlosports.com";
    @Value("${desporto.media.public-base-url:}")
    private String publicMediaBase = "";
    @Value("${jynlo.push.enabled:false}")
    private boolean enabled;
    @Value("${jynlo.push.access-token:}")
    private String accessToken;

    public record StoredNotification(String username, Long notificationId,
            String category, Long sessionId, Long communityId, String relatedUsername,
            boolean permitted, Long privateGroupId, Long sportsTeamId) {
        /** Preserve callers that predate team chat alerts. */
        public StoredNotification(String username, Long notificationId,
                String category, Long sessionId, Long communityId, String relatedUsername,
                boolean permitted, Long privateGroupId) {
            this(username, notificationId, category, sessionId, communityId, relatedUsername, permitted, privateGroupId, null);
        }
        /** Preserve callers that predate private group alerts. */
        public StoredNotification(String username, Long notificationId,
                String category, Long sessionId, Long communityId, String relatedUsername,
                boolean permitted) {
            this(username, notificationId, category, sessionId, communityId, relatedUsername, permitted, null, null);
        }
    }

    /**
     * No delivery on transaction rollback. Notifications are only a cue to reopen
     * the authenticated inbox, never a transport for message bodies or addresses.
     */
    @Async("jynloPushExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterCommit(StoredNotification event) {
        boolean phones = enabled && accessToken != null && !accessToken.isBlank();
        boolean browsers = webPush != null && webPush.enabled();
        if ((!phones && !browsers) || !event.permitted()
                || event.username() == null || event.username().isBlank()
                || event.notificationId() == null || event.notificationId() <= 0
                // Mobile parses push IDs with JavaScript Number.isSafeInteger.
                || event.notificationId() > 9_007_199_254_740_991L) return;
        String account = event.username().toLowerCase(Locale.ROOT);
        // Re-evaluate account preferences at delivery time.
        var rules = preferences.get(account);
        if (!rules.inAppEnabled() || rules.disabledInAppTypes().contains(event.category())) return;
        String conv = null;
        if ("CHAT_MESSAGE".equals(event.category())) {
            // A chat push without a trustworthy conversation reference cannot
            // be checked against per-conversation mutes: fail closed.
            String kind;
            String key;
            if (event.sportsTeamId()!=null && event.sportsTeamId()>0) {
                kind="team"; key=event.sportsTeamId().toString();
            } else if (event.privateGroupId()!=null && event.privateGroupId()>0) {
                kind="private"; key=event.privateGroupId().toString();
            } else if (event.sessionId()!=null && event.sessionId()>0) {
                kind="session"; key=event.sessionId().toString();
            } else if (event.communityId()!=null && event.communityId()>0) {
                kind="community"; key=event.communityId().toString();
            } else if (event.relatedUsername()!=null
                    && event.relatedUsername().toLowerCase(Locale.ROOT).matches("[a-z0-9._ @-]{1,128}")) {
                kind="direct"; key=event.relatedUsername().toLowerCase(Locale.ROOT);
            } else return;
            if (mutes.silenced(account,kind,key)) return;
            conv = kind + ":" + key;
        }
        if (("CALL_INCOMING".equals(event.category()) || "CALL_MISSED".equals(event.category()))
                && event.relatedUsername() != null
                && mutes.muted(account, "direct", event.relatedUsername().toLowerCase(Locale.ROOT))) return;
        String[] preview0 = "CHAT_MESSAGE".equals(event.category())
                && !rules.disabledInAppTypes().contains(NotificationPreferencesService.CHAT_PREVIEW)
                ? chatPreview(event.notificationId(), account) : null;
        String[] preview = preview0;
        // Like WhatsApp: the sender's public profile photo next to a chat alert (only with previews on).
        String avatar = preview0 != null ? senderAvatar(event.relatedUsername()) : null;
        if (browsers) webPush.send(account, event.notificationId(), event.category(), preview0, conv,
                event.relatedUsername() != null && event.relatedUsername().matches("[A-Za-z0-9._@-]{1,128}") ? event.relatedUsername() : null);
        if (!phones) return;
        List<com.example.desporto24.model.MobilePushDevice> recipients =
                devices.findTop20ByUsernameOrderByUpdatedAtDesc(account);
        if ("CALL_INCOMING".equals(event.category())) {
            log.info("JYNLO_CALL_PUSH devices={}", recipients.size());
            String caller = event.relatedUsername();
            if (caller != null && caller.matches("[A-Za-z0-9._@-]{1,128}")) preview = callText(caller, null);
        }
        for (var device : recipients) {
            if (!account.equals(device.getUsername())) continue;
            if ("CALL_INCOMING".equals(event.category()) && device.isCallRinger()) {
                // The ring is a data-only push handled by the app in the background. Android can stop that task
                // (battery savers, app swiped away), so a visible call notification always goes too.
                boolean rang = ringFor(device.getPushToken(), event.relatedUsername(), device.getLanguage());
                log.info("JYNLO_CALL_RING sent={}", rang);
            }
            if ("CALL_INCOMING".equals(event.category()) && device.getVoipToken() != null && voip != null
                    && ringIphone(device, event.relatedUsername())) continue;
            String[] text = "CALL_INCOMING".equals(event.category()) && preview != null
                    ? callText(event.relatedUsername(), device.getLanguage()) : preview;
            deliver(device.getDeviceId(),device.getPushToken(), event.notificationId(), event.category(), device.getLanguage(), text, avatar, conv,
                    device.isChannels() ? channelFor(event.category()) : "jynlo-messages");
        }
    }

    /**
     * Read on the website or another phone: a silent data push tells every phone of this account to remove that
     * conversation's alerts from the notification tray (like WhatsApp). Carries only the conversation reference.
     */
    @Async("jynloPushExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void conversationRead(com.example.desporto24.websocket.InboxOwnReadUpdatedEvent event) {
        if (!enabled || accessToken == null || accessToken.isBlank() || event == null || event.username() == null
                || event.kind() == null || event.conversationId() == null) return;
        String conv = readReference(event.kind(), event.conversationId());
        if (conv == null) return;
        String account = event.username().toLowerCase(Locale.ROOT);
        for (var device : devices.findTop20ByUsernameOrderByUpdatedAtDesc(account)) {
            if (!account.equals(device.getUsername()) || device.getPushToken() == null) continue;
            sendSilent(device.getPushToken(), Map.of("kind", "chat-read", "conv", conv));
        }
    }

    /** A message was deleted for everyone: its alert must leave the recipients' phones too. */
    public record ChatMessageDeleted(java.util.Collection<String> recipients, String kind, String conversationId) {}

    /**
     * «Apagar para todos»: the same silent push as a read tells the recipients' phones to remove that conversation's
     * alerts from the tray, so the deleted text does not stay visible there. Works with the apps already installed.
     * For a direct chat, conversationId is the sender (the conversation as the recipient sees it).
     */
    @Async("jynloPushExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void messageDeleted(ChatMessageDeleted event) {
        if (!enabled || accessToken == null || accessToken.isBlank() || event == null || event.recipients() == null
                || event.kind() == null || event.conversationId() == null) return;
        String conv = readReference(event.kind(), event.conversationId());
        if (conv == null) return;
        int sent = 0;
        for (String recipient : new java.util.LinkedHashSet<>(event.recipients())) {
            if (recipient == null || sent > 200) continue;
            String account = recipient.toLowerCase(Locale.ROOT);
            for (var device : devices.findTop20ByUsernameOrderByUpdatedAtDesc(account)) {
                if (!account.equals(device.getUsername()) || device.getPushToken() == null) continue;
                try { sendSilent(device.getPushToken(), Map.of("kind", "chat-read", "conv", conv)); sent++; }
                catch (RuntimeException ignored) { /* one phone must never block the others */ }
            }
        }
    }

    /** Same reference the chat alerts carry ("direct:joao", "session:12"…); null for anything unexpected. */
    static String readReference(String kind, String id) {
        String k = kind.trim().toLowerCase(Locale.ROOT);
        String v = id.trim();
        if (k.equals("direct")) {
            v = v.toLowerCase(Locale.ROOT);
            return v.matches("[a-z0-9._ @-]{1,128}") ? "direct:" + v : null;
        }
        if (!java.util.Set.of("session", "community", "private", "team").contains(k) || !v.matches("[1-9][0-9]{0,18}")) return null;
        return k + ":" + v;
    }

    /** The callee answered elsewhere, declined, or the caller gave up: stop the phone ringing. */
    public record CallRingStopped(String username, String caller) {}

    @Async("jynloPushExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void ringStopped(CallRingStopped event) {
        if (!enabled || accessToken == null || accessToken.isBlank() || event.username() == null) return;
        String account = event.username().toLowerCase(Locale.ROOT);
        for (var device : devices.findTop20ByUsernameOrderByUpdatedAtDesc(account)) {
            if (!account.equals(device.getUsername()) || !device.isCallRinger()) continue;
            sendData(device.getPushToken(), Map.of("kind", "call-ended",
                    "caller", event.caller() == null ? "" : event.caller()), 60);
        }
    }

    /**
     * Data-only push: the app wakes up in the background and shows a full-screen,
     * continuously ringing call (Android). Carries only the caller's username,
     * which the callee already sees on the lock screen of any normal call alert.
     */
    /** «📞 ana está a ligar-te» / «Toca para atender», in the phone's language. */
    static String[] callText(String caller, String language) {
        boolean en = "en".equals(language), es = "es".equals(language);
        return new String[]{
                "📞 " + caller + (en ? " is calling you" : es ? " te está llamando" : " está a ligar-te"),
                en ? "Tap to answer on Jynlo." : es ? "Toca para contestar en Jynlo." : "Toca para atender na Jynlo."};
    }

    boolean ringFor(String token, String caller, String language) {
        if (caller == null || !caller.matches("[A-Za-z0-9._@-]{1,128}")) return false;
        boolean en = "en".equals(language), es = "es".equals(language);
        return sendData(token, Map.of("kind", "call", "caller", caller,
                "title", en ? "Incoming call" : es ? "Llamada entrante" : "Chamada a entrar",
                "body", en ? caller + " is calling you" : es ? caller + " te está llamando" : caller + " está a ligar-te"), 45);
    }

    /** Nothing shown: Android delivers it to the app's background task; iOS wakes the app (content-available). */
    boolean sendSilent(String token, Map<String, Object> data) {
        try {
            var payload = new java.util.LinkedHashMap<String, Object>();
            payload.put("to", token);
            payload.put("data", data);
            // Normal priority: Android throttles apps that send high-priority pushes without showing anything.
            payload.put("priority", "normal");
            payload.put("_contentAvailable", true);
            payload.put("ttl", 3600);
            HttpRequest request = HttpRequest.newBuilder(EXPO_SEND)
                    .timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + accessToken)
                    .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(payload))).build();
            return http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode() == 200;
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            return false;
        }
    }

    private boolean sendData(String token, Map<String, Object> data, int ttl) {
        try {
            var payload = new java.util.LinkedHashMap<String, Object>();
            payload.put("to", token);
            payload.put("data", data);
            payload.put("priority", "high");
            payload.put("ttl", ttl);
            HttpRequest request = HttpRequest.newBuilder(EXPO_SEND)
                    .timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + accessToken)
                    .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(payload))).build();
            return http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode() == 200;
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            return false;
        }
    }

    /** Title = who wrote (or the group), body = the stored short preview. Null falls back to generic text. */
    String[] chatPreview(Long notificationId, String account) {
        if (storedAlerts == null) return null;
        try {
            var stored = storedAlerts.findById(notificationId).orElse(null);
            if (stored == null || stored.getUsername() == null || !account.equalsIgnoreCase(stored.getUsername())) return null;
            return previewText(stored.getSubject(), stored.getMessage());
        } catch (RuntimeException e) {
            return null;
        }
    }

    static String[] previewText(String subject, String message) {
        if (message == null || message.isBlank()) return null;
        String title = subject == null ? "" : subject.strip();
        for (String prefix : new String[]{"Nova mensagem de ", "Novas mensagens em ", "Nova mensagem em "}) {
            if (title.startsWith(prefix)) { title = title.substring(prefix.length()).strip(); break; }
        }
        if (title.isEmpty()) title = "Jynlo";
        String body = message.strip().replaceAll("\\s+", " ");
        if (body.length() > 180) body = body.substring(0, 177).strip() + "…";
        if (title.length() > 80) title = title.substring(0, 79).strip() + "…";
        return new String[]{title, body};
    }

    /** Only public photos: our own /media files or the configured public media host, over https. */
    String senderAvatar(String username) {
        if (profilesForAvatar == null || username == null || username.isBlank()) return null;
        try {
            var profile = profilesForAvatar.findUserByUsernameIgnoreCase(username.trim()).orElse(null);
            return publicPhotoUrl(profile == null ? null : profile.getProfilePicUrl(), publicApiUrl, publicMediaBase);
        } catch (RuntimeException e) {
            return null;
        }
    }

    static String publicPhotoUrl(String raw, String apiUrl, String mediaBase) {
        if (raw == null) return null;
        String url = raw.trim();
        if (url.isEmpty() || url.length() > 600 || url.contains("..") || url.matches(".*\\s.*")) return null;
        if (url.startsWith("/media/") && apiUrl != null && apiUrl.startsWith("https://"))
            return apiUrl.replaceAll("/+$", "") + url;
        String base = mediaBase == null ? "" : mediaBase.trim().replaceAll("/+$", "");
        if (!base.isEmpty() && base.startsWith("https://") && url.startsWith(base + "/")) return url;
        return null;
    }

    private void deliver(String deviceId,String token, Long notificationId, String category, String language, String[] preview) {
        deliver(deviceId, token, notificationId, category, language, preview, null);
    }

    private void deliver(String deviceId,String token, Long notificationId, String category, String language, String[] preview, String image) {
        deliver(deviceId, token, notificationId, category, language, preview, image, null);
    }

    private void deliver(String deviceId,String token, Long notificationId, String category, String language, String[] preview, String image, String conv) {
        deliver(deviceId, token, notificationId, category, language, preview, image, conv, "jynlo-messages");
    }

    /** One Android channel per kind, so people choose sound and pop-ups per kind in the phone settings. */
    static String channelFor(String category) {
        if (category == null) return "jynlo-other";
        if (category.startsWith("CALL_")) return "jynlo-calls";
        if (category.startsWith("CHAT_") || "ADMIN_MESSAGE".equals(category)) return "jynlo-messages";
        if (category.startsWith("PAYMENT")) return "jynlo-payments";
        if (category.startsWith("SOCIAL_") || "LIVE_STARTED".equals(category)) return "jynlo-social";
        if (category.startsWith("COMMUNITY_JOIN") || category.startsWith("TOURNAMENT_") || category.startsWith("TEAM_")
                || "COMMUNITY_INVITE".equals(category)) return "jynlo-community";
        if (category.startsWith("SESSION_") || category.startsWith("WAITLIST") || category.startsWith("AVAILABILITY")
                || category.startsWith("ATTENDANCE") || "NEARBY_SESSION".equals(category)
                || "COMMUNITY_SESSION_CREATED".equals(category)) return "jynlo-games";
        return "jynlo-other";
    }

    private void deliver(String deviceId,String token, Long notificationId, String category, String language, String[] preview, String image, String conv, String channelId) {
        String[] text = preview != null ? preview : text(category, language);
        // Which conversation this alert belongs to, so reading it elsewhere can clear it from the phone (like WhatsApp).
        var data = new java.util.LinkedHashMap<String, Object>(Map.of("kind", "notification", "id", notificationId));
        if (conv != null) data.put("conv", conv);
        try {
            var payload = new java.util.LinkedHashMap<String, Object>(Map.of(
                    "to", token,
                    "title", text[0],
                    "body", text[1],
                    "sound", "default",
                    "channelId", channelId == null ? "jynlo-messages" : channelId,
                    "data", data
            ));
            if ("CALL_INCOMING".equals(category)) {
                // A ring is only useful while it rings: deliver now or not at all.
                payload.put("priority", "high");
                payload.put("ttl", 60);
            } else if ("CHAT_MESSAGE".equals(category) || "CALL_MISSED".equals(category)) {
                payload.put("priority", "high");
            }
            if (image != null && "CHAT_MESSAGE".equals(category)) {
                // Android shows it as the large icon; iOS needs the app's notification extension (mutable content).
                payload.put("richContent", Map.of("image", image));
                data.put("senderAvatar", image);
                payload.put("data", data);
                payload.put("mutableContent", true);
            }
            byte[] body = json.writeValueAsBytes(payload);
            HttpRequest request = HttpRequest.newBuilder(EXPO_SEND)
                    .timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + accessToken)
                    .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build();
            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                log.warn("JYNLO_PUSH_SEND_HTTP status={}", response.statusCode());
                return;
            }
            JsonNode tickets = json.readTree(response.body()).path("data");
            JsonNode ticket = tickets.isArray() && !tickets.isEmpty() ? tickets.get(0) : tickets;
            if ("ok".equals(ticket.path("status").asText())) {
                log.info("JYNLO_PUSH_SENT category={}", safeCode(category == null ? "" : category.replace("_", "")));
                String ticketId=ticket.path("id").asText("");
                if(ticketId.matches("[A-Za-z0-9_-]{8,80}")) {
                    var pending=new com.example.desporto24.model.MobilePushReceipt();
                    pending.setTicketId(ticketId);
                    pending.setDeviceId(deviceId);
                    pending.setTokenHash(com.example.desporto24.service.MobilePushReceiptPoller.fingerprint(token));
                    pending.setCreatedAt(java.time.Instant.now());
                    pending.setNextCheckAt(pending.getCreatedAt().plus(java.time.Duration.ofMinutes(15)));
                    pending.setAttempts(0);
                    receipts.save(pending);
                }
            }
            if ("error".equals(ticket.path("status").asText())) {
                log.warn("JYNLO_PUSH_TICKET_ERROR code={}", safeCode(ticket.path("details").path("error").asText("")));
            }
            if ("error".equals(ticket.path("status").asText())
                    && "DeviceNotRegistered".equals(ticket.path("details").path("error").asText())) {
                devices.findByPushToken(token).ifPresent(devices::delete);
            }
            // Expo receipt collection and permanent-error handling are a separate
            // required step before treating push delivery as production-ready.
        } catch (Exception e) {
            log.warn("JYNLO_PUSH_SEND_FAILED type={}", e.getClass().getSimpleName());
            // Push delivery must never make a successful notification transaction fail.
            // Do not log tokens, external errors or private message metadata.
        }
    }

    /** Expo error codes are short words; anything else is not logged. */
    static String safeCode(String code) {
        return code != null && code.matches("[A-Za-z]{1,40}") ? code : "unknown";
    }

    /** One line at start-up so a missing setting is visible in the logs (never the token itself). */
    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    public void logConfiguration() {
        long registered = -1;
        try { registered = devices.count(); } catch (Exception ignored) { /* the line still says if push is on */ }
        log.info("JYNLO_PUSH_CONFIG enabled={} accessTokenSet={} registeredDevices={}",
                enabled, accessToken != null && !accessToken.isBlank(), registered);
    }

    /**
     * Lock-screen text per notification type. Deliberately generic: never names,
     * message bodies, places or times, which stay behind the authenticated inbox.
     */
    static String[] text(String category, String language) {
        if ("en".equals(language)) return textEn(category);
        return "es".equals(language) ? textEs(category) : text(category);
    }

    /** Spanish (Spain) lock-screen text, same privacy rules as the Portuguese one. */
    static String[] textEs(String category) {
        if (category == null) return new String[]{"Jynlo", "Tienes una nueva notificación."};
        return switch (category) {
            case "PAYMENT_REMINDER" -> new String[]{"Pago pendiente", "El organizador te recuerda que tienes un partido sin pagar."};
            case "PAYMENTS_COMPLETE" -> new String[]{"Todos han pagado 🎉", "Ya está todo pagado. Abre Jynlo para ver los detalles."};
            case "TOURNAMENT_RESULT" -> new String[]{"Resultado del torneo", "Se ha registrado el resultado de uno de tus partidos."};
            case "TOURNAMENT_LEADER" -> new String[]{"Cambio en la clasificación", "Hay un nuevo líder en un torneo en el que juegas."};
            case "SESSION_TEAMS_READY" -> new String[]{"Equipos hechos ⚽", "Los equipos de tu partido están listos. Abre Jynlo para ver el tuyo."};
            case "SESSION_SPOT_OPEN" -> new String[]{"Falta uno", "Hay una plaza libre en un partido. El primero en entrar se la queda."};
            case "CHAT_MENTION" -> new String[]{"Te han mencionado", "Alguien te ha mencionado en un chat. Abre Jynlo para verlo."};
            case "AVAILABILITY_REQUEST" -> new String[]{"¿Quién puede?", "Alguien quiere organizar un partido. Abre Jynlo y di cuándo puedes."};
            case "AVAILABILITY_REMINDER" -> new String[]{"Todavía no has respondido", "Están esperando tu disponibilidad para un partido."};
            case "COMMUNITY_SESSION_CREATED" -> new String[]{"Nuevo partido en la comunidad", "Hay un nuevo partido en una de tus comunidades. Abre Jynlo para inscribirte."};
            case "NEARBY_SESSION" -> new String[]{"Nuevo partido cerca de ti", "Hay un nuevo partido cerca de ti. Abre Jynlo para ver si te interesa."};
            case "SESSION_REMINDER" -> new String[]{"Recordatorio de partido", "Tienes un partido pronto. Abre Jynlo para ver los detalles."};
            case "SESSION_CANCELLED" -> new String[]{"Partido cancelado", "Un partido en el que estabas inscrito ya no se va a jugar. Abre Jynlo para saber por qué."};
            case "SESSION_REMOVED" -> new String[]{"Partido", "Ya no estás inscrito en un partido."};
            case "WAITLIST_PROMOTED" -> new String[]{"¡Tienes plaza!", "Has salido de la lista de espera: ya estás inscrito en el partido."};
            case "SESSION_MEETING_POINT_UPDATED" -> new String[]{"Punto de encuentro cambiado", "Ha cambiado el punto de encuentro de uno de tus partidos."};
            case "SESSION_PLAYER_LEFT" -> new String[]{"Alguien ha salido del partido", "Hay una plaza libre en un partido de tu comunidad."};
            case "SESSION_DETAILS_UPDATED" -> new String[]{"Partido actualizado", "Han cambiado los detalles de uno de tus partidos."};
            case "SESSION_POST_GAME_REVIEW" -> new String[]{"¿Qué tal el partido?", "Confirma la asistencia de tu último partido."};
            case "SESSION_INVITE" -> new String[]{"Invitación para jugar", "Te han invitado a un partido."};
            case "ATTENDANCE_DISPUTE_ACCEPTED", "ATTENDANCE_DISPUTE_REJECTED" -> new String[]{"Asistencia", "Hay una decisión sobre tu impugnación de asistencia."};
            case "COMMUNITY_INVITE" -> new String[]{"Invitación a una comunidad", "Te han invitado a una comunidad."};
            case "COMMUNITY_JOIN_REQUEST" -> new String[]{"Solicitud para unirse", "Alguien quiere unirse a una de tus comunidades."};
            case "COMMUNITY_JOIN_ACCEPTED" -> new String[]{"¡Bienvenido!", "Se ha aceptado tu solicitud para unirte a la comunidad."};
            case "COMMUNITY_JOIN_REJECTED" -> new String[]{"Comunidad", "Hay una respuesta a tu solicitud para unirte."};
            case "CHAT_MESSAGE" -> new String[]{"Nuevo mensaje", "Tienes un nuevo mensaje en Jynlo."};
            case "CALL_INCOMING" -> new String[]{"Llamada entrante", "Alguien te está llamando en Jynlo. Abre la app para contestar."};
            case "CALL_MISSED" -> new String[]{"Llamada perdida", "Has perdido una llamada en Jynlo."};
            case "VENUE_BOOKING" -> new String[]{"Reserva de pista", "Hay novedades sobre una reserva de pista. Abre Jynlo para verlas."};
            case "SOCIAL_NEW_FOLLOWER" -> new String[]{"Nuevo seguidor", "Alguien ha empezado a seguirte."};
            case "SOCIAL_FRIEND_ACCEPTED" -> new String[]{"Nuevo contacto", "Ahora os seguís mutuamente."};
            case "SOCIAL_MESSAGE_REQUEST_ACCEPTED" -> new String[]{"Solicitud de mensaje aceptada", "Ya podéis hablar. Abre Jynlo para responder."};
            case "SOCIAL_FOLLOW_REQUEST_ACCEPTED" -> new String[]{"Solicitud aceptada", "Ya sigues un perfil privado."};
            case "SOCIAL_FOLLOW_REQUEST" -> new String[]{"Nueva solicitud para seguirte", "Alguien ha pedido seguirte. Abre Jynlo para aceptar o rechazar."};
            case "SOCIAL_POST_LIKED", "SOCIAL_STORY_LIKED" -> new String[]{"Les ha gustado tu contenido", "A alguien le ha gustado una de tus publicaciones."};
            case "SOCIAL_POST_COMMENTED" -> new String[]{"Nuevo comentario", "Han comentado una de tus publicaciones."};
            case "SOCIAL_STORY_REPLIED" -> new String[]{"Nueva respuesta", "Han respondido a una de tus stories."};
            case "TEAM_MEMBER_INVITE" -> new String[]{"Invitación a un equipo", "Te han invitado a un equipo."};
            case "TEAM_ADMIN_TRANSFER", "TEAM_ADMIN_ASSIGNED" -> new String[]{"Equipo", "Ha cambiado tu rol en un equipo."};
            default -> new String[]{"Jynlo", "Tienes una nueva notificación."};
        };
    }

    /** English lock-screen text, same privacy rules as the Portuguese one. */
    static String[] textEn(String category) {
        if (category == null) return new String[]{"Jynlo", "You have a new notification."};
        return switch (category) {
            case "PAYMENT_REMINDER" -> new String[]{"Payment due", "The organiser reminds you that a game is still unpaid."};
            case "PAYMENTS_COMPLETE" -> new String[]{"Everyone has paid 🎉", "Every player has paid. Open Jynlo to see the details."};
            case "TOURNAMENT_RESULT" -> new String[]{"Tournament result", "A result was recorded for one of your games."};
            case "TOURNAMENT_LEADER" -> new String[]{"Standings changed", "There is a new leader in a tournament you play in."};
            case "SESSION_TEAMS_READY" -> new String[]{"Teams are set ⚽", "The teams for your game are ready. Open Jynlo to see yours."};
            case "SESSION_SPOT_OPEN" -> new String[]{"One player short", "A spot opened in a game. The first to join gets it."};
            case "CHAT_MENTION" -> new String[]{"You were mentioned", "Someone mentioned you in a chat. Open Jynlo to see it."};
            case "AVAILABILITY_REQUEST" -> new String[]{"Who can play?", "Someone wants to set up a game. Open Jynlo and say when you can."};
            case "AVAILABILITY_REMINDER" -> new String[]{"You haven't answered yet", "They are waiting for your availability for a game."};
            case "COMMUNITY_SESSION_CREATED" -> new String[]{"New community game", "There is a new game in one of your communities. Open Jynlo to sign up."};
            case "NEARBY_SESSION" -> new String[]{"New game near you", "There is a new game near you. Open Jynlo to see if it suits you."};
            case "SESSION_REMINDER" -> new String[]{"Game reminder", "You have a game soon. Open Jynlo to see the details."};
            case "SESSION_CANCELLED" -> new String[]{"Game cancelled", "A game you joined will no longer take place. Open Jynlo to see why."};
            case "SESSION_REMOVED" -> new String[]{"Game", "You are no longer signed up for a game."};
            case "WAITLIST_PROMOTED" -> new String[]{"You're in!", "You left the waiting list: you are now signed up for the game."};
            case "SESSION_MEETING_POINT_UPDATED" -> new String[]{"Meeting point changed", "The meeting point of one of your games changed."};
            case "SESSION_PLAYER_LEFT" -> new String[]{"Someone left the game", "A spot opened up in one of your community games."};
            case "SESSION_DETAILS_UPDATED" -> new String[]{"Game updated", "The details of one of your games changed."};
            case "SESSION_POST_GAME_REVIEW" -> new String[]{"How did the game go?", "Confirm attendance for your last game."};
            case "SESSION_INVITE" -> new String[]{"Invitation to play", "You were invited to a game."};
            case "ATTENDANCE_DISPUTE_ACCEPTED", "ATTENDANCE_DISPUTE_REJECTED" -> new String[]{"Attendance", "There is a decision on your attendance dispute."};
            case "COMMUNITY_INVITE" -> new String[]{"Community invitation", "You were invited to a community."};
            case "COMMUNITY_JOIN_REQUEST" -> new String[]{"Join request", "Someone wants to join one of your communities."};
            case "COMMUNITY_JOIN_ACCEPTED" -> new String[]{"Welcome!", "Your request to join the community was accepted."};
            case "COMMUNITY_JOIN_REJECTED" -> new String[]{"Community", "There is an answer to your join request."};
            case "CHAT_MESSAGE" -> new String[]{"New message", "You have a new message on Jynlo."};
            case "CALL_INCOMING" -> new String[]{"Incoming call", "Someone is calling you on Jynlo. Open the app to answer."};
            case "CALL_MISSED" -> new String[]{"Missed call", "You missed a call on Jynlo."};
            case "VENUE_BOOKING" -> new String[]{"Court booking", "There is news about a court booking. Open Jynlo to see it."};
            case "SOCIAL_NEW_FOLLOWER" -> new String[]{"New follower", "Someone started following you."};
            case "SOCIAL_FRIEND_ACCEPTED" -> new String[]{"New contact", "You now follow each other."};
            case "SOCIAL_MESSAGE_REQUEST_ACCEPTED" -> new String[]{"Message request accepted", "You can now chat. Open Jynlo to reply."};
            case "SOCIAL_FOLLOW_REQUEST_ACCEPTED" -> new String[]{"Follow request accepted", "You now follow a private profile."};
            case "SOCIAL_FOLLOW_REQUEST" -> new String[]{"New follow request", "Someone asked to follow you. Open Jynlo to accept or decline."};
            case "SOCIAL_POST_LIKED", "SOCIAL_STORY_LIKED" -> new String[]{"Someone liked your content", "Someone liked one of your posts."};
            case "SOCIAL_POST_COMMENTED" -> new String[]{"New comment", "Someone commented on one of your posts."};
            case "SOCIAL_STORY_REPLIED" -> new String[]{"New reply", "Someone replied to one of your stories."};
            case "TEAM_MEMBER_INVITE" -> new String[]{"Team invitation", "You were invited to a team."};
            case "TEAM_ADMIN_TRANSFER", "TEAM_ADMIN_ASSIGNED" -> new String[]{"Team", "Your role in a team changed."};
            default -> new String[]{"Jynlo", "You have a new notification."};
        };
    }

    static String[] text(String category) {
        if (category == null) return new String[]{"Jynlo", "Tens uma nova notificação."};
        return switch (category) {
            case "PAYMENT_REMINDER" -> new String[]{"Pagamento em falta", "O organizador lembra que falta pagares um jogo."};
            case "PAYMENTS_COMPLETE" -> new String[]{"Todos pagaram 🎉", "Já está tudo pago. Abre a Jynlo para ver os detalhes."};
            case "TOURNAMENT_RESULT" -> new String[]{"Resultado do torneio", "Foi registado um resultado de um jogo teu."};
            case "TOURNAMENT_LEADER" -> new String[]{"Mudança na classificação", "Há um novo líder num torneio em que jogas."};
            case "SESSION_TEAMS_READY" -> new String[]{"As equipas estão feitas ⚽", "As equipas do teu jogo já estão prontas. Abre a Jynlo para ver a tua."};
            case "SESSION_SPOT_OPEN" -> new String[]{"Falta um", "Abriu um lugar num jogo. O primeiro a entrar fica com ele."};
            case "CHAT_MENTION" -> new String[]{"Mencionaram-te", "Alguém te mencionou num chat. Abre a Jynlo para veres."};
            case "AVAILABILITY_REQUEST" -> new String[]{"Quem pode?", "Alguém quer marcar um jogo. Abre a Jynlo e diz quando podes."};
            case "AVAILABILITY_REMINDER" -> new String[]{"Ainda não respondeste", "Estão à espera da tua disponibilidade para um jogo."};
            case "COMMUNITY_SESSION_CREATED" -> new String[]{"Novo jogo na comunidade", "Há um novo jogo numa comunidade tua. Abre a Jynlo para te inscreveres."};
            case "NEARBY_SESSION" -> new String[]{"Novo jogo perto de ti", "Há um novo jogo perto de ti. Abre a Jynlo para veres se te interessa."};
            case "SESSION_REMINDER" -> new String[]{"Lembrete de jogo", "Tens um jogo em breve. Abre a Jynlo para veres os detalhes."};
            case "SESSION_CANCELLED" -> new String[]{"Sessão cancelada", "Uma sessão em que estavas inscrito já não se vai realizar. Abre a Jynlo para saberes porquê."};
            case "SESSION_REMOVED" -> new String[]{"Sessão", "Deixaste de estar inscrito numa sessão."};
            case "WAITLIST_PROMOTED" -> new String[]{"Tens lugar!", "Saíste da lista de espera: já estás inscrito na sessão."};
            case "SESSION_MEETING_POINT_UPDATED" -> new String[]{"Ponto de encontro alterado", "O ponto de encontro de uma sessão tua mudou."};
            case "SESSION_PLAYER_LEFT" -> new String[]{"Alguém saiu do jogo", "Abriu uma vaga num jogo da tua comunidade."};
            case "SESSION_DETAILS_UPDATED" -> new String[]{"Sessão atualizada", "Os detalhes de uma sessão tua mudaram."};
            case "SESSION_POST_GAME_REVIEW" -> new String[]{"Como correu o jogo?", "Confirma as presenças da última sessão."};
            case "SESSION_INVITE" -> new String[]{"Convite para jogar", "Convidaram-te para uma sessão."};
            case "ATTENDANCE_DISPUTE_ACCEPTED", "ATTENDANCE_DISPUTE_REJECTED" -> new String[]{"Presenças", "Há uma decisão sobre a tua contestação de presença."};
            case "COMMUNITY_INVITE" -> new String[]{"Convite para comunidade", "Convidaram-te para uma comunidade."};
            case "COMMUNITY_JOIN_REQUEST" -> new String[]{"Pedido de entrada", "Alguém quer entrar numa comunidade tua."};
            case "COMMUNITY_JOIN_ACCEPTED" -> new String[]{"Bem-vindo!", "O teu pedido de entrada na comunidade foi aceite."};
            case "COMMUNITY_JOIN_REJECTED" -> new String[]{"Comunidade", "Há uma resposta ao teu pedido de entrada."};
            case "CHAT_MESSAGE" -> new String[]{"Nova mensagem", "Tens uma nova mensagem na Jynlo."};
            case "CALL_INCOMING" -> new String[]{"Chamada a entrar", "Alguém está a ligar-te na Jynlo. Abre a app para atender."};
            case "CALL_MISSED" -> new String[]{"Chamada perdida", "Perdeste uma chamada na Jynlo."};
            case "VENUE_BOOKING" -> new String[]{"Reserva de campo", "Há novidades sobre uma reserva de campo. Abre a Jynlo para veres."};
            case "SOCIAL_NEW_FOLLOWER" -> new String[]{"Novo seguidor", "Alguém começou a seguir-te."};
            case "SOCIAL_FRIEND_ACCEPTED" -> new String[]{"Novo contacto", "Agora seguem-se um ao outro."};
            case "SOCIAL_MESSAGE_REQUEST_ACCEPTED" -> new String[]{"Pedido de mensagem aceite", "Já podem conversar. Abre a Jynlo para responder."};
            case "SOCIAL_FOLLOW_REQUEST_ACCEPTED" -> new String[]{"Pedido aceite", "Já segues um perfil privado."};
            case "SOCIAL_FOLLOW_REQUEST" -> new String[]{"Novo pedido para seguir", "Alguém pediu para te seguir. Abre a Jynlo para aceitar ou recusar."};
            case "SOCIAL_POST_LIKED", "SOCIAL_STORY_LIKED" -> new String[]{"Gostaram do teu conteúdo", "Alguém gostou de uma publicação tua."};
            case "SOCIAL_POST_COMMENTED" -> new String[]{"Novo comentário", "Comentaram uma publicação tua."};
            case "SOCIAL_STORY_REPLIED" -> new String[]{"Nova resposta", "Responderam a uma story tua."};
            case "TEAM_MEMBER_INVITE" -> new String[]{"Convite para equipa", "Convidaram-te para uma equipa."};
            case "TEAM_ADMIN_TRANSFER", "TEAM_ADMIN_ASSIGNED" -> new String[]{"Equipa", "O teu papel numa equipa mudou."};
            default -> new String[]{"Jynlo", "Tens uma nova notificação."};
        };
    }
}
