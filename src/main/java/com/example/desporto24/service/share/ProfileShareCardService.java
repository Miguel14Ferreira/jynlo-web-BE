package com.example.desporto24.service.share;

import com.example.desporto24.configuration.MediaStorageProperties;
import com.example.desporto24.enumeration.CommunityVisibility;
import com.example.desporto24.model.Profile;
import com.example.desporto24.model.community.Community;
import com.example.desporto24.model.dto.community.MyLeagueResponse;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.community.CommunityRepository;
import com.example.desporto24.service.MyLeagueService;
import com.example.desporto24.service.PlayerHighlightsService;
import com.example.desporto24.storage.MediaStorage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * What a shared profile link may show to anyone who sees it (WhatsApp, Instagram…).
 * <ul>
 *   <li>Every profile: name, @username and the photo, as the public profile already shows.</li>
 *   <li>Public profiles that show their games: up to two sports, games played and the best position
 *       in a <b>public</b> community's table (a private community would reveal membership).</li>
 *   <li>Never: city, address, age, contacts, private communities.</li>
 * </ul>
 * Locked, disabled, suspended or unknown accounts get no card (the generic picture).
 */
@Slf4j
@Service
public class ProfileShareCardService {

    private static final int MAX_PHOTO_BYTES = 6 * 1024 * 1024;

    private final ProfileRepository profiles;
    @Autowired(required = false) private PlayerHighlightsService highlights;
    @Autowired(required = false) private MyLeagueService leagues;
    @Autowired(required = false) private CommunityRepository communities;
    @Autowired(required = false) private MediaStorage mediaStorage;
    @Autowired(required = false) private MediaStorageProperties mediaProperties;

    public ProfileShareCardService(ProfileRepository profiles) {
        this.profiles = profiles;
    }

    public Optional<ShareImageRenderer.ProfileCard> card(String username) {
        Profile p = profiles.findUserByUsernameIgnoreCase(username).orElse(null);
        if (p == null || Boolean.FALSE.equals(p.getEnabled()) || Boolean.FALSE.equals(p.getNotLocked())
                || p.getModerationSuspendedAt() != null || p.isReviewAccount()) {
            return Optional.empty();
        }
        boolean open = !p.isPrivateProfile() && !Boolean.FALSE.equals(p.getShowGamesOnProfile());
        List<String> sports = open ? sports(p.getFavoriteSports()) : List.of();
        Long games = null, mvps = null;
        Integer position = null, total = null;
        String league = null;
        if (open) {
            try {
                if (highlights != null) {
                    var stats = highlights.profileStats(p.getUsername(), null);
                    games = stats.games();
                    mvps = stats.mvps();
                }
            } catch (RuntimeException e) {
                log.debug("share card stats unavailable for {}", p.getId(), e);
            }
            try {
                MyLeagueResponse best = leagues == null ? null : leagues.myLeague(p.getUsername()).orElse(null);
                if (best != null && isPublic(best.communityId())) {
                    position = best.position();
                    total = best.total();
                    league = best.communityName();
                }
            } catch (RuntimeException e) {
                log.debug("share card league unavailable for {}", p.getId(), e);
            }
        }
        return Optional.of(new ShareImageRenderer.ProfileCard(p.getFullName(), p.getUsername(), photo(p.getProfilePicUrl()),
                sports, games, position, total, league, position == null ? null : mvps));
    }

    private boolean isPublic(Long communityId) {
        if (communities == null || communityId == null) return false;
        Community c = communities.findById(communityId).orElse(null);
        return c != null && c.getVisibility() == CommunityVisibility.PUBLIC;
    }

    static List<String> sports(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        return Arrays.stream(raw.split(","))
                .map(String::trim).filter(s -> !s.isEmpty() && s.length() <= 24)
                .map(s -> s.substring(0, 1).toUpperCase(Locale.ROOT) + s.substring(1))
                .distinct().limit(2).toList();
    }

    /**
     * Only pictures from our own public media storage under profiles/… are read; anything else
     * (an external sign-in picture, another path) falls back to initials. No outside fetches.
     */
    BufferedImage photo(String url) {
        String key = storageKey(url, mediaProperties == null ? null : mediaProperties.getPublicBaseUrl());
        if (key == null || mediaStorage == null) return null;
        try (InputStream in = mediaStorage.open(key)) {
            byte[] bytes = in.readNBytes(MAX_PHOTO_BYTES + 1);
            if (bytes.length == 0 || bytes.length > MAX_PHOTO_BYTES) return null;
            return ImageIO.read(new java.io.ByteArrayInputStream(bytes));
        } catch (Exception e) {
            log.debug("share card photo unavailable", e);
            return null;
        }
    }

    static String storageKey(String url, String publicBaseUrl) {
        if (url == null || url.isBlank()) return null;
        String key = null;
        String base = publicBaseUrl == null ? "" : publicBaseUrl.replaceAll("/+$", "");
        if (!base.isEmpty() && url.startsWith(base + "/")) key = url.substring(base.length() + 1);
        else if (url.startsWith("/media/")) key = url.substring("/media/".length());
        if (key == null || !key.matches("profiles/[0-9]+/[A-Za-z0-9._-]+")) return null;
        return key;
    }
}
