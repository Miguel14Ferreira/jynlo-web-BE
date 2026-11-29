package com.example.desporto24.service;

import com.example.desporto24.enumeration.NotificationType;
import com.example.desporto24.model.Profile;
import com.example.desporto24.register.Notifications.Notifications;
import com.example.desporto24.repository.NotificationsRepository;
import com.example.desporto24.repository.social.ProfileFollowRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/** "@ana está em direto": tells the host's followers (respecting their notification settings and blocks). */
@Service
@RequiredArgsConstructor
public class PersonalLiveNotifier {
    static final int MAX_RECIPIENTS = 500;

    private final ProfileFollowRepository follows;
    private final NotificationsRepository notifications;
    private final UserBlockService blocks;
    @Autowired(required = false)
    private NotificationPreferencesService preferences;
    @Autowired(required = false)
    private ApplicationEventPublisher pushEvents;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void liveStarted(Profile host, String title) {
        if (host == null || host.getId() == null) return;
        int sent = 0;
        for (var follow : follows.findByFollowingIdOrderByCreatedAtDesc(host.getId())) {
            Profile follower = follow.getFollower();
            if (follower == null || follower.getUsername() == null || follower.getId().equals(host.getId())) continue;
            if (blocks.isBlockedBetween(follower, host)) continue;
            Notifications n = new Notifications();
            n.setUsername(follower.getUsername());
            n.setSubject("@" + host.getUsername() + " está em direto");
            n.setMessage(title == null || title.isBlank() ? "Entra para ver o direto." : title.strip());
            n.setGreeting("");
            n.setSignature("");
            n.setCreatedAt(Instant.now().toString());
            n.setFriendRequest(false);
            n.setUpdateProfile(false);
            n.setSessionInvite(false);
            n.setNormalMessage(false);
            n.setToken(null);
            n.setType(NotificationType.LIVE_STARTED);
            n.setRead(false);
            if (preferences != null && !preferences.allowsInApp(follower.getUsername(), n)) continue;
            var saved = notifications.save(n);
            if (pushEvents != null && saved != null && saved.getId() != null) {
                pushEvents.publishEvent(new MobilePushDeliveryService.StoredNotification(
                        saved.getUsername(), saved.getId(), NotificationPreferencesService.category(saved),
                        null, null, null, true));
            }
            if (++sent >= MAX_RECIPIENTS) break;
        }
    }
}
