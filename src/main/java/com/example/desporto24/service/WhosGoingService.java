package com.example.desporto24.service;

import com.example.desporto24.enumeration.ParticipantState;
import com.example.desporto24.model.Profile;
import com.example.desporto24.model.Session;
import com.example.desporto24.model.session.SessionParticipant;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.SessionRepository;
import com.example.desporto24.repository.moderation.UserBlockRepository;
import com.example.desporto24.repository.session.SessionParticipantRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;

/**
 * «Quem vai jogar»: faces and first names of the players already in a game, so a signed-in person can see
 * who they would play with before joining. Private profiles and blocked people show as an anonymous player;
 * private games only show them to their own players and organiser.
 */
@Service
public class WhosGoingService {
    static final int MAX_FACES = 12;

    public record Person(String username, String firstName, String photoUrl) {}
    public record WhosGoing(int total, List<Person> people, int anonymous) {}

    private final SessionRepository sessions;
    private final SessionParticipantRepository participants;
    private final ProfileRepository profiles;
    private final UserBlockRepository blocks;

    public WhosGoingService(SessionRepository sessions, SessionParticipantRepository participants,
                            ProfileRepository profiles, UserBlockRepository blocks) {
        this.sessions = sessions;
        this.participants = participants;
        this.profiles = profiles;
        this.blocks = blocks;
    }

    /** Same access rules as opening the game (community-only, invitations, adults-only…). */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.desporto24.service.interfaces.SessionService sessionAccess;

    @Transactional(readOnly = true)
    public WhosGoing whosGoing(Long sessionId, String username) {
        if (sessionAccess != null) sessionAccess.getById(sessionId, username); // throws when this person may not see the game
        Session session = sessions.findById(sessionId).orElseThrow(() -> new IllegalArgumentException("Jogo não encontrado"));
        Profile viewer = profiles.findUserByUsername(username).orElseThrow(() -> new IllegalArgumentException("Conta não encontrada"));
        List<SessionParticipant> active = participants.findBySessionIdAndStateOrderByJoinedAtAsc(sessionId, ParticipantState.ACTIVE);
        boolean insider = (session.getProfile() != null && viewer.getId().equals(session.getProfile().getId()))
                || active.stream().anyMatch(p -> p.getProfile() != null && viewer.getId().equals(p.getProfile().getId()));
        if (Boolean.TRUE.equals(session.getPrivateGame()) && !insider) return new WhosGoing(active.size(), List.of(), active.size());
        Set<Long> blocked = blocks.findBlockedProfileIds(viewer.getId());
        List<Person> people = new java.util.ArrayList<>();
        int anonymous = 0;
        for (SessionParticipant p : active) {
            Profile who = p.getProfile();
            boolean hidden = who == null || (who.isPrivateProfile() && !insider) || blocked.contains(who.getId());
            if (hidden) { anonymous++; continue; }
            if (people.size() < MAX_FACES) people.add(new Person(who.getUsername(), firstName(who), who.getProfilePicUrl()));
        }
        return new WhosGoing(active.size(), people, anonymous);
    }

    static String firstName(Profile p) {
        for (String candidate : new String[]{p.getNickname(), p.getFullName()}) {
            if (candidate != null && !candidate.isBlank()) return candidate.strip().split("\\s+")[0];
        }
        return p.getUsername();
    }
}
