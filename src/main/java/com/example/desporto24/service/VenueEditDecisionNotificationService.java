package com.example.desporto24.service;

import com.example.desporto24.enumeration.NotificationType;
import com.example.desporto24.register.Notifications.Notifications;
import com.example.desporto24.repository.NotificationsRepository;
import com.example.desporto24.repository.ProfileRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Instant;

/**
 * The in-app alert shares the moderation transaction; optional email is only
 * delivered AFTER_COMMIT, so an approval rollback never sends a false decision.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class VenueEditDecisionNotificationService {
    private final NotificationsRepository notifications;
    private final NotificationPreferencesService preferences;
    private final ProfileRepository profiles;
    private final EmailService emailService;
    private final ApplicationEventPublisher events;

    @Value("${ui.app.url:https://jynlosports.com}")
    private String appUrl;

    public void decision(long suggestionId, long venueId, String venueName,
                         String submitter, boolean approved, String decisionNote) {
        if (submitter == null || submitter.isBlank()) return;
        if (preferences.allowsInApp(submitter, NotificationType.VENUE_EDIT_DECISION)) {
            var item = new Notifications();
            item.setUsername(submitter);
            item.setSubject(approved ? "Sugestão de recinto aprovada" : "Sugestão de recinto rejeitada");
            item.setMessage("A tua proposta para \"" + venueName + "\" foi "
                    + (approved ? "aprovada." : "rejeitada.")
                    + (decisionNote == null || decisionNote.isBlank() ? ""
                        : " Justificação: " + decisionNote));
            item.setGreeting("");
            item.setSignature("");
            item.setCreatedAt(Instant.now().toString());
            item.setType(NotificationType.VENUE_EDIT_DECISION);
            item.setVenueId(venueId);
            item.setVenueEditSuggestionId(suggestionId);
            item.setRead(false);
            notifications.save(item);
        }
        // Email is optional and separate from the in-app toggle.
        if (preferences.allowsOptionalEmail(submitter, NotificationType.VENUE_EDIT_DECISION)) {
            events.publishEvent(new DecisionEmail(submitter, venueId, venueName, approved, decisionNote));
        }
    }

    public record DecisionEmail(String username, long venueId, String venueName,
                                boolean approved, String note) {}

    /** Off the request thread: a slow email provider must not make the admin's approval look like it failed. */
    @org.springframework.scheduling.annotation.Async("applicationTaskExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void sendOptionalEmail(DecisionEmail decision) {
        try {
            if (!preferences.allowsOptionalEmail(decision.username(), NotificationType.VENUE_EDIT_DECISION)) return;
            var profile = profiles.findUserByUsernameIgnoreCase(decision.username()).orElse(null);
            if (profile == null || !Boolean.TRUE.equals(profile.getEnabled())
                    || profile.getEmail() == null || profile.getEmail().isBlank()) return;
            String language = profile.getAppLanguage();
            String destination = appUrl.replaceAll("/+$", "") + "/menu/venues/" + decision.venueId();
            String venue = decision.venueName() == null ? "" : decision.venueName();
            boolean ok = decision.approved();
            var title = ok
                    ? new com.example.desporto24.email.TransactionalEmailTemplate.Text("A tua sugestão foi aprovada", "Your suggestion was approved", "Tu sugerencia se ha aprobado")
                    : new com.example.desporto24.email.TransactionalEmailTemplate.Text("A tua sugestão foi rejeitada", "Your suggestion was rejected", "Tu sugerencia se ha rechazado");
            String note = decision.note() == null || decision.note().isBlank() ? "" : decision.note().trim();
            var message = new com.example.desporto24.email.TransactionalEmailTemplate.Text(
                    "A tua proposta de alteração para o recinto " + venue + " foi " + (ok ? "aprovada." : "rejeitada.")
                            + (note.isEmpty() ? "" : " Resposta da administração: " + note),
                    "Your proposed change to " + venue + " was " + (ok ? "approved." : "rejected.")
                            + (note.isEmpty() ? "" : " Reply from the team: " + note),
                    "Tu propuesta de cambio para la instalación " + venue + " se ha " + (ok ? "aprobado." : "rechazado.")
                            + (note.isEmpty() ? "" : " Respuesta del equipo: " + note));
            String html = com.example.desporto24.email.TransactionalEmailTemplate.render(language, title, message,
                    new com.example.desporto24.email.TransactionalEmailTemplate.Text("Consultar recinto na Jynlo", "View venue on Jynlo", "Ver instalación en Jynlo"),
                    destination,
                    new com.example.desporto24.email.TransactionalEmailTemplate.Text(
                            "Estas notificações opcionais podem ser desativadas nas tuas preferências da Jynlo.",
                            "You can turn these optional notifications off in your Jynlo preferences.",
                            "Puedes desactivar estas notificaciones opcionales en tus preferencias de Jynlo."));
            emailService.send(profile.getEmail(), com.example.desporto24.email.TransactionalEmailTemplate.subject(language, title), html);
        } catch (RuntimeException ex) {
            // The approved/rejected decision must never be undone by an email outage.
            log.warn("Optional venue decision email could not be delivered; suggestion decision remains final", ex);
        }
    }

}
