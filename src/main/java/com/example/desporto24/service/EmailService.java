package com.example.desporto24.service;

import com.example.desporto24.email.EmailSender;
import com.example.desporto24.security.RuntimeSecrets;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.Map;

@Service
@Slf4j
public class EmailService implements EmailSender {

    private static final String RESEND_EMAILS_URL = "https://api.resend.com/emails";
    private static final String DEFAULT_SUBJECT = "Jynlo";
    static final String REPLY_TO = "geral@jynlosports.com";

    /** Readable text version of an HTML email: paragraphs on their own lines and links written out. */
    static String plainText(String html) {
        if (html == null) return "";
        String s = html.replaceAll("(?is)<(head|style|script)[^>]*>.*?</\\1>", " ");
        s = s.replaceAll("(?is)<a\\s[^>]*href=\"([^\"]*)\"[^>]*>(.*?)</a>", "$2: $1");
        s = s.replaceAll("(?i)<br\\s*/?>", "\n");
        s = s.replaceAll("(?i)</(p|h1|h2|h3|li|tr|div|table)>", "\n\n");
        s = s.replaceAll("(?s)<[^>]+>", " ");
        s = s.replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
                .replace("&#39;", "'").replace("&#x27;", "'").replace("&amp;", "&");
        s = s.replaceAll("[ \\t\\x0B\\f\\r]+", " ").replaceAll(" *\n *", "\n").replaceAll("\n{3,}", "\n\n");
        return s.strip();
    }

    private final RestClient restClient = RestClient.create();

    @Override
    public void send(String to, String html) {
        send(to, DEFAULT_SUBJECT, html);
    }

    @Override
    public void send(String to, String subject, String html) {
        String apiKey = RuntimeSecrets.require("RESEND_API_KEY");
        String from = RuntimeSecrets.require("RESEND_FROM_EMAIL");

        String body = currentBrand(html);
        // A plain-text part and a reply address: strict filters (e.g. Sapo) send HTML-only mail without them to spam.
        Map<String, Object> payload = Map.of(
                "from", senderDisplayName(from),
                "to", new String[]{to},
                "reply_to", REPLY_TO,
                "subject", currentBrand(subject),
                "html", body,
                "text", plainText(body)
        );

        try {
            ResendSendResponse response = restClient.post()
                    .uri(RESEND_EMAILS_URL)
                    .header("Authorization", "Bearer " + apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .body(ResendSendResponse.class);

            if (response == null || response.id() == null || response.id().isBlank()) {
                throw new IllegalStateException("Resend did not return an email id");
            }

            log.info("Email accepted by Resend: id={} recipient={}", response.id(), to);
        } catch (RuntimeException exception) {
            log.error("Failed to send email through Resend to {}", to, exception);
            throw exception;
        }
    }

    /**
     * Personal outreach to venues, sent through Resend so the message is signed for jynlosports.com (DKIM)
     * and passes DMARC; replies go to the reply-to address. Optional inline image referenced as cid:jynlo-reservas.
     */
    public String sendOutreach(String fromName, String fromAddress, String replyTo, String to, String subject,
                               String html, String inlineImageBase64) {
        String apiKey = RuntimeSecrets.require("RESEND_API_KEY");
        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("from", fromName + " <" + fromAddress + ">");
        payload.put("to", new String[]{to});
        payload.put("reply_to", replyTo);
        payload.put("subject", subject);
        payload.put("html", html);
        payload.put("headers", Map.of("List-Unsubscribe", "<mailto:" + replyTo + "?subject=REMOVER>"));
        if (inlineImageBase64 != null && !inlineImageBase64.isBlank()) {
            payload.put("attachments", java.util.List.of(Map.of(
                    "filename", "jynlo-reservas.jpg", "content", inlineImageBase64, "content_id", "jynlo-reservas")));
        }
        ResendSendResponse response = restClient.post()
                .uri(RESEND_EMAILS_URL)
                .header("Authorization", "Bearer " + apiKey)
                .contentType(MediaType.APPLICATION_JSON)
                .body(payload)
                .retrieve()
                .body(ResendSendResponse.class);
        if (response == null || response.id() == null || response.id().isBlank()) {
            throw new IllegalStateException("Resend did not return an email id");
        }
        log.info("Outreach email accepted by Resend: id={}", response.id());
        return response.id();
    }

    /**
     * Last-mile safeguard for legacy transactional templates. Do not rewrite
     * links or identifiers such as d24sports.com; only the retired display
     * name is normalized when composing the outgoing email.
     */
    static String currentBrand(String value) {
        return value == null ? "" : value.replaceAll("(?i)desporto\\s*24", "Jynlo");
    }

    /** Keep the configured sender address intact, changing only the display label. */
    static String senderDisplayName(String configuredFrom) {
        int addressStart = configuredFrom.indexOf('<');
        if (addressStart < 0) return configuredFrom;
        return currentBrand(configuredFrom.substring(0, addressStart))
                + configuredFrom.substring(addressStart);
    }

    private record ResendSendResponse(String id) {
    }
}
