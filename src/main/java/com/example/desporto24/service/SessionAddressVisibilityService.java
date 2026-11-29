package com.example.desporto24.service;

import com.example.desporto24.enumeration.SessionAudience;
import com.example.desporto24.model.Profile;
import com.example.desporto24.model.Session;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.SessionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;

/**
 * "Mostrar a morada a todos": for a public game away from a catalogue venue (a GPS point or an address typed by
 * hand), only the organiser decides whether people who have not joined yet see the exact address.
 * Catalogue venues are public places and are always shown; community and private games never are.
 */
@Service
@RequiredArgsConstructor
public class SessionAddressVisibilityService {

    public record Visibility(boolean eligible, boolean venue, boolean shownToEveryone) {}

    private final SessionRepository sessions;
    private final ProfileRepository profiles;

    static boolean publicGame(Session session) {
        boolean publicAudience = session.getAudience() == SessionAudience.PUBLIC
                || (session.getAudience() == null && session.getCommunity() == null);
        return publicAudience && !Boolean.TRUE.equals(session.getPrivateGame())
                && !Boolean.FALSE.equals(session.getEnabled());
    }

    @Transactional(readOnly = true)
    public Visibility get(Long sessionId, String username) {
        Session session = organiserSession(sessionId, username, false);
        return view(session);
    }

    @Transactional
    public Visibility set(Long sessionId, String username, boolean everyone) {
        Session session = organiserSession(sessionId, username, true);
        if (!publicGame(session) || session.getVenue() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Só jogos públicos fora de um recinto do catálogo podem mudar esta opção");
        }
        session.setShowAddressPublicly(everyone);
        session.setUpdatedAt(Instant.now());
        sessions.save(session);
        return view(session);
    }

    private Visibility view(Session session) {
        boolean venue = session.getVenue() != null;
        boolean eligible = publicGame(session) && !venue;
        return new Visibility(eligible, venue, publicGame(session) && (venue || Boolean.TRUE.equals(session.getShowAddressPublicly())));
    }

    private Session organiserSession(Long sessionId, String username, boolean lock) {
        Session session = (lock ? sessions.findByIdForUpdate(sessionId) : sessions.findById(sessionId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Jogo não encontrado"));
        Profile actor = profiles.findUserByUsernameIgnoreCase(username)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Sem acesso"));
        if (session.getProfile() == null || !actor.getId().equals(session.getProfile().getId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Só o organizador pode mudar esta opção");
        }
        return session;
    }
}
