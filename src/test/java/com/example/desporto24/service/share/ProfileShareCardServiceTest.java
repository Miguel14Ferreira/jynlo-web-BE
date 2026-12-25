package com.example.desporto24.service.share;

import com.example.desporto24.enumeration.CommunityVisibility;
import com.example.desporto24.model.Profile;
import com.example.desporto24.model.community.Community;
import com.example.desporto24.model.dto.community.MyLeagueResponse;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.community.CommunityRepository;
import com.example.desporto24.service.MyLeagueService;
import com.example.desporto24.service.PlayerHighlightsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ProfileShareCardServiceTest {

    private final ProfileRepository profiles = mock(ProfileRepository.class);
    private final PlayerHighlightsService highlights = mock(PlayerHighlightsService.class);
    private final MyLeagueService leagues = mock(MyLeagueService.class);
    private final CommunityRepository communities = mock(CommunityRepository.class);
    private final ProfileShareCardService service = new ProfileShareCardService(profiles);
    private Profile rui;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "highlights", highlights);
        ReflectionTestUtils.setField(service, "leagues", leagues);
        ReflectionTestUtils.setField(service, "communities", communities);
        rui = new Profile();
        rui.setId(5L);
        rui.setUsername("ruicosta");
        rui.setFullName("Rui Costa");
        rui.setFavoriteSports("futsal, padel, tenis");
        rui.setEnabled(true);
        rui.setNotLocked(true);
        when(profiles.findUserByUsernameIgnoreCase("ruicosta")).thenReturn(Optional.of(rui));
        when(highlights.profileStats("ruicosta", null)).thenReturn(new PlayerHighlightsService.ProfileStats(32, 20, 10, 4, 3));
        when(leagues.myLeague("ruicosta")).thenReturn(Optional.of(new MyLeagueResponse(9L, "Liga das Quintas", 5, 24, 30, 12, 8, null, null)));
        Community league = new Community();
        league.setId(9L);
        league.setVisibility(CommunityVisibility.PUBLIC);
        when(communities.findById(9L)).thenReturn(Optional.of(league));
    }

    @Test
    void publicProfileShowsSportsGamesAndPublicLeague() {
        var card = service.card("ruicosta").orElseThrow();
        assertEquals("Rui Costa", card.name());
        assertEquals(List.of("Futsal", "Padel"), card.sports());
        assertEquals(32L, card.games());
        assertEquals(5, card.position());
        assertEquals(24, card.total());
        assertEquals("Liga das Quintas", card.league());
        assertEquals(3L, card.mvps());
    }

    @Test
    void privateProfileShowsOnlyNameAndUsername() {
        rui.setPrivateProfile(true);
        var card = service.card("ruicosta").orElseThrow();
        assertTrue(card.sports().isEmpty());
        assertNull(card.games());
        assertNull(card.position());
        assertNull(card.league());
        verifyNoInteractions(highlights, leagues);
    }

    @Test
    void hiddenGamesAreNotShown() {
        rui.setShowGamesOnProfile(false);
        var card = service.card("ruicosta").orElseThrow();
        assertNull(card.games());
        assertNull(card.position());
    }

    @Test
    void privateCommunityPositionIsNeverShown() {
        Community secret = new Community();
        secret.setId(9L);
        secret.setVisibility(CommunityVisibility.PRIVATE);
        when(communities.findById(9L)).thenReturn(Optional.of(secret));
        var card = service.card("ruicosta").orElseThrow();
        assertNull(card.position());
        assertNull(card.league());
        assertNull(card.mvps(), "MVPs only go with the league line");
        assertEquals(32L, card.games());
    }

    @Test
    void blockedAccountsGetNoCard() {
        rui.setModerationSuspendedAt(Instant.now());
        assertTrue(service.card("ruicosta").isEmpty());
        rui.setModerationSuspendedAt(null);
        rui.setEnabled(false);
        assertTrue(service.card("ruicosta").isEmpty());
        assertTrue(service.card("ninguem").isEmpty());
    }

    @Test
    void onlyOwnProfilePhotosAreRead() {
        assertEquals("profiles/5/abc.jpg", ProfileShareCardService.storageKey("https://media.jynlo/profiles/5/abc.jpg", "https://media.jynlo/"));
        assertEquals("profiles/5/abc.jpg", ProfileShareCardService.storageKey("/media/profiles/5/abc.jpg", null));
        assertNull(ProfileShareCardService.storageKey("https://lh3.googleusercontent.com/a/x", "https://media.jynlo"));
        assertNull(ProfileShareCardService.storageKey("https://media.jynlo/chat/5/x.jpg", "https://media.jynlo"));
        assertNull(ProfileShareCardService.storageKey("/media/profiles/../secret", null));
    }

    @Test
    void rendersAShareSizedPicture() throws Exception {
        byte[] full = ShareImageRenderer.profile(service.card("ruicosta").orElseThrow());
        var image = ImageIO.read(new ByteArrayInputStream(full));
        assertEquals(1200, image.getWidth());
        assertEquals(630, image.getHeight());
        rui.setPrivateProfile(true);
        assertNotNull(ImageIO.read(new ByteArrayInputStream(ShareImageRenderer.profile(service.card("ruicosta").orElseThrow()))));
        assertEquals("AF", ShareImageRenderer.initials("Ana Margarida Sousa Ferreira"));
        assertEquals("?", ShareImageRenderer.initials("  "));
    }
}
