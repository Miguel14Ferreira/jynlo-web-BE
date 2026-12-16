package com.example.desporto24.service;

import com.example.desporto24.enumeration.NotificationType;
import com.example.desporto24.enumeration.ParticipantState;
import com.example.desporto24.model.Profile;
import com.example.desporto24.model.Session;
import com.example.desporto24.register.Notifications.Notifications;
import com.example.desporto24.repository.NotificationsRepository;
import com.example.desporto24.repository.session.SessionParticipantRepository;
import com.example.desporto24.repository.session.SessionWaitlistRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.LinkedHashMap;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class SessionNotificationService {

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.service.NotificationPreferencesService preferenceService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private org.springframework.context.ApplicationEventPublisher pushEvents;

    private final NotificationsRepository notificationsRepository;
    private final SessionParticipantRepository participantRepository;
    private final SessionWaitlistRepository waitlistRepository;

    @Transactional
    public void notifyWaitlistPromoted(Session session, Profile profile) {
        save(profile, session, NotificationType.WAITLIST_PROMOTED,
                "Vaga disponível",
                "Foste promovido da lista de espera para participante.");
    }

    @Transactional
    public void notifyParticipantRemoved(Session session, Profile profile) {
        save(profile, session, NotificationType.SESSION_REMOVED,
                "Removido da sessão",
                "O criador removeu-te desta sessão.");
    }

    @Transactional
    public void notifySessionCancelled(Session session) {
        Map<String, Profile> affected = new LinkedHashMap<>();

        participantRepository.findBySessionIdAndStateOrderByJoinedAtAsc(
                        session.getId(), ParticipantState.ACTIVE)
                .stream()
                .map(p -> p.getProfile())
                .filter(p -> p != null && p.getUsername() != null)
                .forEach(p -> affected.putIfAbsent(p.getUsername(), p));

        waitlistRepository.findBySessionIdOrderByPriorityTierAscCreatedAtAsc(session.getId())
                .stream()
                .map(w -> w.getProfile())
                .filter(p -> p != null && p.getUsername() != null)
                .forEach(p -> affected.putIfAbsent(p.getUsername(), p));

        if (session.getProfile() != null && session.getProfile().getUsername() != null) {
            affected.remove(session.getProfile().getUsername());
        }

        String sport = safePublicLabel(session.getSport(), "desporto");
        String city = safePublicLabel(session.getCity(), "");
        String when = session.getGameDate() == null ? "" : " de " +
                DateTimeFormatter.ofPattern("dd/MM/yyyy 'às' HH:mm", Locale.forLanguageTag("pt-PT"))
                        .withZone(ZoneId.of("Europe/Lisbon"))
                        .format(session.getGameDate().toInstant());
        String where = city.isBlank() ? "" : " em " + city;
        affected.values().forEach(profile -> save(
                profile,
                session,
                NotificationType.SESSION_CANCELLED,
                "Sessão de " + sport + " cancelada",
                "O organizador cancelou a sessão" + when + where + ". Esta sessão já não se vai realizar."
        ));
    }

    /** The Jynlo team withdrew the game (for example a test game): everyone in it, organiser included, is told why. */
    @Transactional
    public void notifyWithdrawnByAdmin(Session session, String reason) {
        Map<String, Profile> affected = new LinkedHashMap<>();
        participantRepository.findBySessionIdAndStateOrderByJoinedAtAsc(session.getId(), ParticipantState.ACTIVE)
                .stream().map(p -> p.getProfile())
                .filter(p -> p != null && p.getUsername() != null)
                .forEach(p -> affected.putIfAbsent(p.getUsername(), p));
        waitlistRepository.findBySessionIdOrderByPriorityTierAscCreatedAtAsc(session.getId())
                .stream().map(w -> w.getProfile())
                .filter(p -> p != null && p.getUsername() != null)
                .forEach(p -> affected.putIfAbsent(p.getUsername(), p));
        if (session.getProfile() != null && session.getProfile().getUsername() != null) {
            affected.putIfAbsent(session.getProfile().getUsername(), session.getProfile());
        }
        String sport = safePublicLabel(session.getSport(), "desporto");
        affected.values().forEach(profile -> save(profile, session, NotificationType.SESSION_CANCELLED,
                "Sessão de " + sport + " retirada",
                "A equipa Jynlo retirou esta sessão. Motivo: " + reason));
    }

    /** Distinguish automatic minimum enforcement from organiser cancellation. */
    @Transactional
    public void notifyInsufficientPlayers(Session session, int minimum) {
        Map<String, Profile> affected = new LinkedHashMap<>();
        participantRepository.findBySessionIdAndStateOrderByJoinedAtAsc(
                session.getId(), ParticipantState.ACTIVE)
                .stream().map(p -> p.getProfile())
                .filter(p -> p != null && p.getUsername() != null)
                .forEach(p -> affected.putIfAbsent(p.getUsername(), p));
        if (session.getProfile() != null && session.getProfile().getUsername() != null) {
            affected.putIfAbsent(session.getProfile().getUsername(), session.getProfile());
        }
        affected.values().forEach(profile -> save(
                profile, session, NotificationType.SESSION_CANCELLED,
                "Sessão não realizada",
                "O mínimo de " + minimum + " jogadores não foi atingido até ao início. "
                    + "A sessão não se realizou e não conta para a classificação."
        ));
    }

    /**
     * Notify active registered players when arrival instructions actually
     * change. Never include the private note or exact address in the alert:
     * permissions may change between delivery and opening the session.
     * The recipient must open the server-authorised detail view to read it.
     */
    @Transactional
    public void notifyMeetingPointUpdated(Session session) {
        Map<String, Profile> affected = new LinkedHashMap<>();
        participantRepository.findBySessionIdAndStateOrderByJoinedAtAsc(
                        session.getId(), ParticipantState.ACTIVE)
                .stream()
                .map(p -> p.getProfile())
                .filter(p -> p != null && p.getUsername() != null
                        && !p.getUsername().isBlank())
                .forEach(p -> affected.putIfAbsent(p.getUsername(), p));
        if (session.getProfile() != null && session.getProfile().getUsername() != null) {
            affected.remove(session.getProfile().getUsername());
        }
        affected.values().forEach(profile -> save(
                profile,
                session,
                NotificationType.SESSION_MEETING_POINT_UPDATED,
                "Ponto de encontro atualizado",
                "O organizador alterou as indicações de chegada. Abre a sessão para consultares a informação atual."
        ));
    }

    /** Alert participants and waitlisted users after the organiser changes core details.
     * Private arrival notes and the exact address are deliberately excluded.
     */
    @Transactional
    public void notifySessionDetailsUpdated(Session session) {
        Map<String, Profile> affected = new LinkedHashMap<>();
        participantRepository.findBySessionIdAndStateOrderByJoinedAtAsc(
                session.getId(), ParticipantState.ACTIVE).stream()
                .map(p -> p.getProfile())
                .filter(p -> p != null && p.getUsername() != null && !p.getUsername().isBlank())
                .forEach(p -> affected.putIfAbsent(p.getUsername(), p));
        waitlistRepository.findBySessionIdOrderByPriorityTierAscCreatedAtAsc(session.getId())
                .stream().map(w -> w.getProfile())
                .filter(p -> p != null && p.getUsername() != null && !p.getUsername().isBlank())
                .forEach(p -> affected.putIfAbsent(p.getUsername(), p));
        if (session.getProfile() != null) affected.remove(session.getProfile().getUsername());
        affected.values().forEach(p -> save(p, session, NotificationType.SESSION_DETAILS_UPDATED,
                "Sessão atualizada",
                "O organizador alterou os detalhes da sessão. Consulta a data, o local e as condições atuais."));
    }

    /**
     * Someone left a community game: the organiser and the players still in it are told,
     * with how many are left, so the group can find a replacement in time.
     */
    @Transactional
    public void notifyPlayerLeft(Session session, Profile leaver, int remaining, Integer maxParticipants) {
        if (session == null || leaver == null) return;
        Map<String, Profile> affected = new LinkedHashMap<>();
        if (session.getProfile() != null && session.getProfile().getUsername() != null) {
            affected.put(session.getProfile().getUsername(), session.getProfile());
        }
        participantRepository.findBySessionIdAndStateOrderByJoinedAtAsc(
                session.getId(), ParticipantState.ACTIVE).stream()
                .map(p -> p.getProfile())
                .filter(p -> p != null && p.getUsername() != null && !p.getUsername().isBlank())
                .forEach(p -> affected.putIfAbsent(p.getUsername(), p));
        affected.remove(leaver.getUsername());
        String sport = safePublicLabel(session.getSport(), "jogo");
        String count = maxParticipants == null || maxParticipants <= 0
                ? remaining + (remaining == 1 ? " jogador inscrito." : " jogadores inscritos.")
                : "Ficam " + remaining + " de " + maxParticipants + ".";
        affected.values().forEach(p -> save(p, session, NotificationType.SESSION_PLAYER_LEFT,
                "@" + leaver.getUsername() + " saiu do jogo",
                "@" + leaver.getUsername() + " saiu do jogo de " + sport + ". " + count));
    }

    /**
     * The organiser confirmed the teams: every player (not the organiser) is told which team they are in.
     * When teams are confirmed again, only players whose team changed are told, with "foram alteradas".
     */
    @Transactional
    public void notifyTeamsReady(Session session, java.util.Map<String, String> teamByUsername,
                                 java.util.Map<String, String> previousTeamByUsername) {
        if (session == null || teamByUsername == null || teamByUsername.isEmpty()) return;
        boolean changed = previousTeamByUsername != null
                && previousTeamByUsername.values().stream().anyMatch(code -> code != null && !code.isBlank());
        String organiser = session.getProfile() == null ? null : session.getProfile().getUsername();
        String sport = safePublicLabel(session.getSport(), "jogo");
        participantRepository.findBySessionIdAndStateOrderByJoinedAtAsc(session.getId(), ParticipantState.ACTIVE)
                .stream().map(p -> p.getProfile())
                .filter(p -> p != null && p.getUsername() != null && !p.getUsername().isBlank())
                .filter(p -> organiser == null || !organiser.equalsIgnoreCase(p.getUsername()))
                .forEach(p -> {
                    String team = teamByUsername.get(p.getUsername());
                    if (team == null || team.isBlank()) return;
                    String before = previousTeamByUsername == null ? null : previousTeamByUsername.get(p.getUsername());
                    if (changed && team.equals(before)) return;
                    save(p, session, NotificationType.SESSION_TEAMS_READY,
                            changed ? "As equipas foram alteradas" : "As equipas estão feitas ⚽",
                            "Jogo de " + sport + ": ficaste na Equipa " + team + ". Toca para veres as equipas.");
                });
    }

    /** Public labels only: never include the exact address, password, or meeting point. */
    /** In-app (and mobile push, when enabled) pre-game reminder for one recipient. */
    @Transactional
    public void notifySessionReminder(Session session, Profile profile, String subject, String message) {
        if (profile == null || profile.getUsername() == null || profile.getUsername().isBlank()) return;
        save(profile, session, NotificationType.SESSION_REMINDER, subject, message);
    }

    /** In-app (and mobile push, when enabled) "new game in your community" alert for one member. */
    @Transactional
    public void notifyCommunitySession(Session session, Profile profile, String subject, String message) {
        if (profile == null || profile.getUsername() == null || profile.getUsername().isBlank()) return;
        save(profile, session, NotificationType.COMMUNITY_SESSION_CREATED, subject, message);
    }

    /** In-app (and mobile push, when enabled) "new game near you" alert for one recipient. */
    @Transactional
    public void notifySpotOpen(Session session, Profile profile, String subject, String message) {
        if (profile == null || profile.getUsername() == null || profile.getUsername().isBlank()) return;
        save(profile, session, NotificationType.SESSION_SPOT_OPEN, subject, message);
    }

    /** The list changed after the teams were made, and Jynlo made them again: everyone going is told. */
    @Transactional
    public void notifyTeamsRebuilt(Session session) {
        if (session == null) return;
        String sport = safePublicLabel(session.getSport(), "jogo");
        participantRepository.findBySessionIdAndStateOrderByJoinedAtAsc(session.getId(), ParticipantState.ACTIVE).stream()
                .map(p -> p.getProfile())
                .filter(p -> p != null && p.getUsername() != null && !p.getUsername().isBlank())
                .forEach(p -> save(p, session, NotificationType.SESSION_DETAILS_UPDATED, "Equipas refeitas",
                        "A lista do jogo de " + sport + " mudou e as equipas foram refeitas automaticamente. Vê em que equipa estás."));
    }

    /** Organiser of a game that is not a community game: someone left and Jynlo is looking for a replacement. */
    @Transactional
    public void notifyOrganiserSearching(Session session, Profile leaver) {
        Profile organiser = session == null ? null : session.getProfile();
        if (organiser == null || organiser.getUsername() == null || leaver == null
                || organiser.getUsername().equalsIgnoreCase(leaver.getUsername())) return;
        String sport = safePublicLabel(session.getSport(), "jogo");
        save(organiser, session, NotificationType.SESSION_PLAYER_LEFT, "@" + leaver.getUsername() + " saiu do jogo",
                "@" + leaver.getUsername() + " saiu do jogo de " + sport + ". A Jynlo já está à procura de substituto.");
    }

    @Transactional
    public void notifyNearbySession(Session session, Profile profile, String subject, String message) {
        if (profile == null || profile.getUsername() == null || profile.getUsername().isBlank()) return;
        save(profile, session, NotificationType.NEARBY_SESSION, subject, message);
    }

    private static String safePublicLabel(String value, String fallback) {
        if (value == null || value.isBlank()) return fallback;
        String cleaned = value.strip().replaceAll("[\\p{Cntrl}]+", " ");
        return cleaned.length() > 70 ? cleaned.substring(0, 70).strip() : cleaned;
    }

    private void save(
            Profile profile,
            Session session,
            NotificationType type,
            String subject,
            String message) {

        Notifications notification = new Notifications();
        notification.setSubject(subject);
        notification.setMessage(message);
        notification.setGreeting("");
        notification.setSignature("");
        notification.setCreatedAt(Instant.now().toString());
        notification.setFriendRequest(false);
        notification.setUpdateProfile(false);
        notification.setSessionInvite(false);
        notification.setNormalMessage(false);
        notification.setToken(null);
        notification.setUsername(profile.getUsername());
        notification.setType(type);
        notification.setSessionId(session.getId());
        notification.setRead(false);

        if (preferenceService == null ||
                preferenceService.allowsInApp(notification.getUsername(), notification)) {
            Notifications saved = notificationsRepository.save(notification);
            // The shared mobile push transport runs AFTER_COMMIT and independently
            // rechecks device permissions. No push is emitted for suppressed alerts.
            if (pushEvents != null && saved != null && saved.getId() != null) {
                pushEvents.publishEvent(new MobilePushDeliveryService.StoredNotification(
                        saved.getUsername(), saved.getId(),
                        NotificationPreferencesService.category(saved),
                        saved.getSessionId(), saved.getCommunityId(), saved.getRelatedUsername(), true));
            }
        }
    }
}
