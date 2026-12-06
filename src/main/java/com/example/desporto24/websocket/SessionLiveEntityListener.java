package com.example.desporto24.websocket;

import com.example.desporto24.model.session.SessionGuestRequest;
import com.example.desporto24.model.session.SessionParticipant;
import jakarta.persistence.PostPersist;
import jakarta.persistence.PostRemove;
import jakarta.persistence.PostUpdate;

/** Any change to a game's players or guests (join, leave, approval, team) is signalled live. */
public class SessionLiveEntityListener {
    @PostPersist @PostUpdate @PostRemove
    public void changed(Object entity) {
        try {
            if (entity instanceof SessionParticipant participant && participant.getSession() != null) {
                SessionLiveGateway.changed(participant.getSession().getId());
            } else if (entity instanceof SessionGuestRequest guest && guest.getSession() != null) {
                SessionLiveGateway.changed(guest.getSession().getId());
            }
        } catch (RuntimeException ignored) {
            // A live hint must never break saving a player.
        }
    }
}
