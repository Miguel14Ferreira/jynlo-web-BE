package com.example.desporto24.controllers;

import com.example.desporto24.enumeration.SessionStatus;
import com.example.desporto24.exception.SessionNotFound;
import com.example.desporto24.model.community.Community;
import com.example.desporto24.model.dto.session.SessionPublicPreviewResponse;
import com.example.desporto24.repository.community.CommunityRepository;
import com.example.desporto24.service.interfaces.SessionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SessionShareControllerTest {

    @Mock private SessionService sessionService;
    @Mock private CommunityRepository communityRepository;

    private SessionShareController controller;

    @BeforeEach
    void setUp() {
        controller = new SessionShareController(sessionService, "https://d24sports.com/", "https://api.d24sports.com/");
        controller.setCommunities(communityRepository);
    }

    private static Community community(String name, String sport, String description, String photo) {
        Community c = new Community();
        c.setName(name);
        c.setSport(sport);
        c.setDescription(description);
        c.setPhotoUrl(photo);
        return c;
    }

    @Test
    void communityCardUsesNameDescriptionAndOwnPhoto() {
        when(communityRepository.findWithSportsById(5L)).thenReturn(Optional.of(
                community("Padel <Porto>", "Padel", "Jogos   todas\nas semanas", "/media/communities/5.jpg")));

        String body = controller.community(5L).getBody();

        assertTrue(body.contains("og:title\" content=\"Padel &lt;Porto&gt; · comunidade na Jynlo\""));
        assertTrue(body.contains("og:description\" content=\"Jogos todas as semanas\""));
        assertTrue(body.contains("og:url\" content=\"https://d24sports.com/s/communities/5\""));
        assertTrue(body.contains("og:image\" content=\"https://d24sports.com/media/communities/5.jpg\""));
        assertFalse(body.contains("og:image:width"));
    }

    @Test
    void communityWithoutDescriptionOrSafePhotoUsesDefaults() {
        when(communityRepository.findWithSportsById(6L)).thenReturn(Optional.of(
                community("Ténis Braga", "Ténis", " ", "http://evil.example/x.png")));

        String body = controller.community(6L).getBody();

        assertTrue(body.contains("Comunidade de Ténis na Jynlo. Junta-te e combina jogos."));
        assertTrue(body.contains("og:image\" content=\"https://d24sports.com/assets/og-default.png\""));
        assertFalse(body.contains("evil.example"));
    }

    @Test
    void longCommunityDescriptionIsShortened() {
        when(communityRepository.findWithSportsById(8L)).thenReturn(Optional.of(
                community("Liga", null, "x".repeat(400), null)));

        assertTrue(controller.community(8L).getBody().contains("x".repeat(179) + "…"));
    }

    @Test
    void unknownCommunityGetsGenericCard() {
        when(communityRepository.findWithSportsById(9L)).thenReturn(Optional.empty());

        String body = controller.community(9L).getBody();

        assertTrue(body.contains("<title>Jynlo — Join the game.</title>"));
    }

    @Test
    void publicPostSharesItsPictureAndTextButPrivateProfilesStayGeneric() {
        var posts = org.mockito.Mockito.mock(com.example.desporto24.repository.social.SocialPostRepository.class);
        controller.setPosts(posts);
        var author = new com.example.desporto24.model.Profile();
        author.setUsername("ana");
        author.setFullName("Ana Silva");
        author.setEnabled(true);
        var post = new com.example.desporto24.model.social.SocialPost();
        post.setAuthor(author);
        post.setContent("Futsal de sexta, 5-3!");
        post.setImageUrl("/media/feed/abc.jpg");
        when(posts.findById(14L)).thenReturn(Optional.of(post));

        String body = controller.post(14L).getBody();
        assertTrue(body.contains("Ana Silva na Jynlo"));
        assertTrue(body.contains("Futsal de sexta, 5-3!"));
        assertTrue(body.contains("https://d24sports.com/media/feed/abc.jpg"));

        author.setPrivateProfile(true);
        String hidden = controller.post(14L).getBody();
        assertTrue(hidden.contains("<title>Jynlo — Join the game.</title>"));
        assertFalse(hidden.contains("Futsal de sexta"));
    }

    @Test
    void profileCardShowsOnlyTheUsername() {
        String body = controller.profile("joao.silva").getBody();

        assertTrue(body.contains("og:title\" content=\"@joao.silva na Jynlo\""));
        assertTrue(body.contains("og:url\" content=\"https://d24sports.com/s/profiles/joao.silva\""));
    }

    @Test
    void invalidUsernameGetsGenericCard() {
        String body = controller.profile("<script>").getBody();

        assertTrue(body.contains("<title>Jynlo — Join the game.</title>"));
        assertFalse(body.contains("&lt;script"));
        // Only the page's own redirect script, never the username.
        assertEquals(1, body.split("<script>", -1).length - 1);
    }

    private static SessionPublicPreviewResponse preview(String sport, String city, int max, int taken,
                                                        SessionStatus status) {
        return new SessionPublicPreviewResponse(7L, sport, city, Instant.parse("2026-11-18T20:30:00Z"),
                max, taken, BigDecimal.ZERO, status, null);
    }

    @Test
    void openSessionShowsSportCityTimeAndFreeSpots() {
        when(sessionService.publicPreview(7L)).thenReturn(preview("Padel", "Lisboa", 4, 3, SessionStatus.OPEN));

        ResponseEntity<String> response = controller.session(7L, null);
        String body = response.getBody();

        assertEquals(200, response.getStatusCode().value());
        assertTrue(body.contains("og:title\" content=\"Padel em Lisboa · "));
        assertTrue(body.contains("20:30"));
        assertTrue(body.contains("✅ 3 inscritos · 1 vaga livre. Toca para entrar no jogo."));
        assertTrue(body.contains("og:url\" content=\"https://d24sports.com/s/sessions/7\""));
        assertTrue(body.contains("rel=\"canonical\" href=\"https://d24sports.com/sessions/7\""));
        // The game's own picture, versioned by spots and status so cached previews refresh.
        assertTrue(body.contains("og:image\" content=\"https://api.d24sports.com/api/share/sessions/7/image.png?v=3-4-open-"));
        assertTrue(body.contains("og:image:width\" content=\"1200\""));
        assertEquals("noindex", response.getHeaders().getFirst("X-Robots-Tag"));
    }

    @Test
    void guestLinkSharesTheRealCardAndLandsOnTheGuestPage() {
        var guests = org.mockito.Mockito.mock(com.example.desporto24.service.SessionGuestRequestService.class);
        controller.setGuests(guests);
        String token = "abcdefghijklmnopqrstuvwxyz0123456789ABCDEFG";
        when(guests.preview(8L, token)).thenReturn(preview("Futsal", "Lisboa", 10, 4, SessionStatus.OPEN));
        String body = controller.session(8L, token).getBody();
        assertTrue(body.contains("og:title\" content=\"Futsal em Lisboa · "));
        assertTrue(body.contains("rel=\"canonical\" href=\"https://d24sports.com/sessions/8?guest=" + token + "\""));
        // A wrong token falls back to the normal (here hidden) card.
        when(guests.preview(8L, "wrong-token-wrong-token-1")).thenThrow(new IllegalArgumentException("invalid"));
        when(sessionService.publicPreview(8L)).thenThrow(new SessionNotFound("Session not found"));
        String fallback = controller.session(8L, "wrong-token-wrong-token-1").getBody();
        assertTrue(fallback.contains("rel=\"canonical\" href=\"https://d24sports.com/sessions/8\""));
    }

    @Test
    void sessionImageIsAPngAndHiddenGamesGetTheGenericPicture() {
        when(sessionService.publicPreview(7L)).thenReturn(preview("Padel", "Lisboa", 4, 3, SessionStatus.OPEN));
        when(sessionService.publicPreview(99L)).thenThrow(new SessionNotFound("Session not found"));

        ResponseEntity<byte[]> game = controller.sessionImage(7L, null);
        ResponseEntity<byte[]> hidden = controller.sessionImage(99L, null);

        assertEquals(200, game.getStatusCode().value());
        assertEquals("image/png", game.getHeaders().getContentType().toString());
        assertEquals((byte) 0x89, game.getBody()[0]);
        assertEquals(200, hidden.getStatusCode().value());
        assertTrue(java.util.Arrays.equals(com.example.desporto24.service.share.ShareImageRenderer.generic(), hidden.getBody()));
    }

    @Test
    void severalFreeSpotsUsePlural() {
        when(sessionService.publicPreview(7L)).thenReturn(preview("Futebol 7", "Porto", 14, 10, SessionStatus.OPEN));

        assertTrue(controller.session(7L, null).getBody().contains("✅ 10 inscritos · 4 vagas livres."));
    }

    @Test
    void fullCancelledAndCompletedSessionsSayWhatHappened() {
        when(sessionService.publicPreview(1L)).thenReturn(preview("Padel", "Lisboa", 4, 4, SessionStatus.FULL));
        when(sessionService.publicPreview(2L)).thenReturn(preview("Padel", "Lisboa", 4, 2, SessionStatus.CANCELLED));
        when(sessionService.publicPreview(3L)).thenReturn(preview("Padel", "Lisboa", 4, 4, SessionStatus.COMPLETED));

        assertTrue(controller.session(1L, null).getBody().contains("✅ 4 inscritos · Jogo completo."));
        assertTrue(controller.session(2L, null).getBody().contains("Este jogo foi cancelado."));
        assertTrue(controller.session(3L, null).getBody().contains("Este jogo já terminou."));
    }

    @Test
    void organiserTextIsEscapedSoItCannotBreakOutOfTheTags() {
        when(sessionService.publicPreview(7L)).thenReturn(
                preview("\"><script>alert(1)</script>", "Braga & arredores", 4, 1, SessionStatus.OPEN));

        String body = controller.session(7L, null).getBody();

        assertFalse(body.contains("<script>alert"));
        assertTrue(body.contains("&lt;script&gt;"));
        assertTrue(body.contains("Braga &amp; arredores"));
    }

    @Test
    void sessionThatCannotBePreviewedGetsTheGenericCardWithoutRevealingAnything() {
        when(sessionService.publicPreview(99L)).thenThrow(new SessionNotFound("Session not found"));

        ResponseEntity<String> response = controller.session(99L, null);

        assertEquals(200, response.getStatusCode().value());
        assertTrue(response.getBody().contains("og:title\" content=\"Jynlo — Join the game.\""));
        assertFalse(response.getBody().contains("vaga"));
        assertFalse(response.getBody().contains("image.png"));
    }

    @Test
    void missingFieldsStillProduceAUsableCard() {
        when(sessionService.publicPreview(5L)).thenReturn(new SessionPublicPreviewResponse(
                5L, " ", null, null, null, null, null, SessionStatus.OPEN, null));

        String body = controller.session(5L, null).getBody();

        assertTrue(body.contains("og:title\" content=\"Jogo\""));
        assertTrue(body.contains("Junta-te a este jogo na Jynlo."));
    }

    @Test
    void peopleAreSentOnToTheSiteWhileCrawlersReadTheCard() {
        String body = controller.profile("joao.silva").getBody();
        assertTrue(body.contains("http-equiv=\"refresh\" content=\"0; url=https://d24sports.com/menu/profiles/joao.silva\""));
        assertTrue(body.contains("rel=\"canonical\" href=\"https://d24sports.com/menu/profiles/joao.silva\""));
        assertTrue(body.contains("location.replace("));
    }

    @Test
    void profileLinkWorksForOlderUsernamesWithASpace() {
        String body = controller.profile("Blas Manuel").getBody();
        assertTrue(body.contains("@Blas Manuel na Jynlo"));
        assertTrue(body.contains("url=https://d24sports.com/menu/profiles/Blas%20Manuel\""));
        String accented = controller.profile("Vasco Coração").getBody();
        assertTrue(accented.contains("/menu/profiles/Vasco%20Cora%C3%A7%C3%A3o"));
    }

    @Test
    void profileShareUsesItsOwnPicture() throws Exception {
        var cards = org.mockito.Mockito.mock(com.example.desporto24.service.share.ProfileShareCardService.class);
        when(cards.card("joao.silva")).thenReturn(Optional.of(new com.example.desporto24.service.share.ShareImageRenderer.ProfileCard(
                "João Silva", "joao.silva", null, java.util.List.of("Futsal"), 10L, null, null, null, null)));
        controller.setProfileCards(cards);

        String body = controller.profile("joao.silva").getBody();
        assertTrue(body.contains("og:image\" content=\"https://api.d24sports.com/api/share/profiles/joao.silva/image.png?v="));

        var image = controller.profileImage("joao.silva");
        assertEquals(org.springframework.http.MediaType.IMAGE_PNG, image.getHeaders().getContentType());
        var png = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(image.getBody()));
        assertEquals(1200, png.getWidth());
        // Unknown or invalid names still get a picture (the generic one), never an error.
        assertNotNull(controller.profileImage("<script>").getBody());
        assertNotNull(controller.profileImage("ninguem").getBody());
    }

    @Test
    void cardReadsLikeTheGroupPollWithPrice() {
        SessionPublicPreviewResponse paid = new SessionPublicPreviewResponse(8L, "Futebol", "Lisboa",
                Instant.parse("2027-01-04T21:00:00Z"), 10, 7, new BigDecimal("5.00"), SessionStatus.OPEN, null);
        assertEquals("✅ 7 inscritos · 3 vagas livres · 5 € por pessoa. Toca para entrar no jogo.",
                SessionShareController.descriptionFor(paid));
        SessionPublicPreviewResponse empty = new SessionPublicPreviewResponse(9L, "Padel", null,
                null, 4, 0, new BigDecimal("4.5"), SessionStatus.OPEN, null);
        assertEquals("Sê o primeiro a entrar · 4 vagas livres · 4,50 € por pessoa. Toca para entrar no jogo.",
                SessionShareController.descriptionFor(empty));
        assertEquals("✅ 1 inscrito · 1 vaga livre. Toca para entrar no jogo.", SessionShareController.descriptionFor(
                new SessionPublicPreviewResponse(10L, "Padel", null, null, 2, 1, null, SessionStatus.OPEN, null)));
        assertNull(SessionShareController.priceText(BigDecimal.ZERO));
        assertEquals("12 € por pessoa", SessionShareController.priceText(new BigDecimal("12")));
    }
}
