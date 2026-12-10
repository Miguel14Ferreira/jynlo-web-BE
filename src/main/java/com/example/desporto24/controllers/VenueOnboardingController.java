package com.example.desporto24.controllers;

import com.example.desporto24.email.EmailSender;
import com.example.desporto24.security.SensitiveActionRateLimiter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.HtmlUtils;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * «Queremos começar» on the For venues page: a venue sends what we need to create it.
 * Public (venues may not have an account yet), rate limited, delivered to the team by email.
 */
@RestController
@RequestMapping("/api/public/venue-onboarding")
@RequiredArgsConstructor
public class VenueOnboardingController {
    static final String TEAM_INBOX = "geral@jynlosports.com";
    private static final Pattern EMAIL = Pattern.compile("^[^\\s@]{1,64}@[^\\s@]{1,190}\\.[^\\s@]{2,24}$");
    private static final Pattern PHONE = Pattern.compile("^[+0-9 ()-]{9,20}$");

    private final EmailSender emails;
    private final SensitiveActionRateLimiter limiter;

    public record OnboardingRequest(String venueName, String address, String courts, String price, String hours,
                                    String contactName, String phone, String email, String payment, String notes,
                                    /** Hidden field: people never fill it, bots usually do. */ String website) {}

    @PostMapping
    public Map<String, Object> submit(@RequestBody OnboardingRequest r) {
        if (r == null) throw bad("Pedido inválido.");
        if (r.website() != null && !r.website().isBlank()) return Map.of("ok", true); // silently drop bots
        String name = required(r.venueName(), 120, "Indica o nome do recinto.");
        String address = required(r.address(), 300, "Indica a morada ou o link do Google Maps.");
        String contact = required(r.contactName(), 120, "Indica o nome do responsável.");
        String phone = required(r.phone(), 20, "Indica um telemóvel.");
        String email = required(r.email(), 254, "Indica um email.");
        if (!PHONE.matcher(phone).matches()) throw bad("Telemóvel inválido.");
        if (!EMAIL.matcher(email).matches()) throw bad("Email inválido.");
        limiter.requireCooldown("venue-onboarding", email, Duration.ofMinutes(10));
        limiter.requireCooldown("venue-onboarding-all", "all", Duration.ofSeconds(20));

        Map<String, String> rows = new LinkedHashMap<>();
        rows.put("Recinto", name);
        rows.put("Morada ou Google Maps", address);
        rows.put("Campos (modalidades e quantos)", optional(r.courts(), 500));
        rows.put("Preço e duração", optional(r.price(), 300));
        rows.put("Horário", optional(r.hours(), 500));
        rows.put("Responsável", contact);
        rows.put("Telemóvel", phone);
        rows.put("Email", email);
        rows.put("Como querem receber", optional(r.payment(), 100));
        rows.put("Notas", optional(r.notes(), 1000));
        StringBuilder html = new StringBuilder("<h2>Novo pedido para criar um recinto na Jynlo</h2><table cellpadding=\"6\">");
        rows.forEach((k, v) -> html.append("<tr><td><strong>").append(HtmlUtils.htmlEscape(k))
                .append("</strong></td><td>").append(HtmlUtils.htmlEscape(v.isEmpty() ? "—" : v).replace("\n", "<br>"))
                .append("</td></tr>"));
        html.append("</table><p>Enviado pelo formulário «Queremos começar» de jynlosports.com/for-venues.</p>");
        emails.send(TEAM_INBOX, "Pedido de recinto: " + name.replaceAll("[\\r\\n]+", " "), html.toString());
        return Map.of("ok", true);
    }

    private static String required(String value, int max, String message) {
        String v = optional(value, max);
        if (v.isEmpty()) throw bad(message);
        return v;
    }

    private static String optional(String value, int max) {
        if (value == null) return "";
        String v = value.strip().replaceAll("[\\p{Cntrl}&&[^\\n]]", " ");
        return v.length() > max ? v.substring(0, max) : v;
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
