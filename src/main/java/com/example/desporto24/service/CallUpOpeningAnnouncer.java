package com.example.desporto24.service;

import com.example.desporto24.model.Session;
import com.example.desporto24.model.community.Community;
import com.example.desporto24.repository.SessionRepository;
import com.example.desporto24.repository.session.SessionCommunityShareRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manual and scheduled call-ups: when sign-ups actually open, the community members
 * are told (once per game). Invite-only games are never announced.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CallUpOpeningAnnouncer {

    private final SessionRepository sessions;
    private final SessionCommunityShareRepository shares;
    private final CommunitySessionAnnouncementService announcements;

    @Transactional
    public int announce(Long sessionId, Instant now) {
        Session session = sessions.findByIdForUpdate(sessionId).orElse(null);
        if (session == null || session.getRegistrationOpenAnnouncedAt() != null) return 0;
        session.setRegistrationOpenAnnouncedAt(now);
        sessions.save(session);
        if (Boolean.TRUE.equals(session.getPrivateGame()) || Boolean.FALSE.equals(session.getEnabled())) return 0;
        List<Community> audience = new ArrayList<>();
        if (session.getCommunity() != null) audience.add(session.getCommunity());
        shares.findBySession_IdOrderByIdAsc(sessionId).forEach(share -> {
            Community community = share.getCommunity();
            if (community != null && audience.stream().noneMatch(c -> c.getId().equals(community.getId()))) {
                audience.add(community);
            }
        });
        if (audience.isEmpty()) return 0;
        return announcements.announceOpening(session, session.getProfile(), audience, now);
    }
}
