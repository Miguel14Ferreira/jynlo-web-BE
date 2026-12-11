package com.example.desporto24.websocket;

import com.example.desporto24.model.session.SessionGuestRequest;
import com.example.desporto24.model.session.SessionParticipant;
import jakarta.persistence.PostPersist;
import jakarta.persistence.PostRemove;
import jakarta.persistence.PostUpdate;

/** Any change to a game, its players or guests (join, leave, approval, team, cancel, edit) is signalled live. */
public class SessionLiveEntityListener {
    @PostPersist @PostUpdate @PostRemove
    public void changed(Object entity) {
        try {
            if (entity instanceof SessionParticipant participant && participant.getSession() != null) {
                SessionLiveGateway.changed(participant.getSession().getId());
            } else if (entity instanceof SessionGuestRequest guest && guest.getSession() != null) {
                SessionLiveGateway.changed(guest.getSession().getId());
            } else if (entity instanceof com.example.desporto24.model.session.SessionWaitlist wait && wait.getSession() != null) {
                SessionLiveGateway.changed(wait.getSession().getId());
            } else if (entity instanceof com.example.desporto24.model.Session session && session.getId() != null) {
                // Cancelled, edited, teams or minimum reached: the open game pages refresh by themselves.
                SessionLiveGateway.changed(session.getId());
            }
        } catch (RuntimeException ignored) {
            // A live hint must never break saving a player.
        }
    }
}
