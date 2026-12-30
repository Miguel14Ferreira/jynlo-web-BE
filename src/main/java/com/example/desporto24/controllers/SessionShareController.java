package com.example.desporto24.controllers;

import com.example.desporto24.enumeration.SessionStatus;
import com.example.desporto24.exception.SessionNotFound;
import com.example.desporto24.model.community.Community;
import com.example.desporto24.model.dto.session.SessionPublicPreviewResponse;
import com.example.desporto24.repository.community.CommunityRepository;
import com.example.desporto24.service.interfaces.SessionService;
import com.example.desporto24.service.share.ShareImageRenderer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.HtmlUtils;

import java.time.Duration;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Link-preview pages for sessions, communities and profiles.
 *
 * WhatsApp, Instagram, Facebook and similar crawlers do not run JavaScript, so
 * they cannot read the Open Graph tags that the single-page app sets after it
 * loads. The frontend's nginx sends only those crawlers here; people always get
 * the normal app.
 *
 * It exposes nothing new: the data comes from {@link SessionService#publicPreview},
 * which already refuses private, community-only and disabled sessions. A session
 * that cannot be previewed gets the generic Jynlo card, so the response never
 * reveals whether a private session exists.
 */
@RestController
@RequestMapping("/api/share")
public class SessionShareController {

    /** Test hook: the repository is optional so older constructor-based tests keep working. */
    void setCommunities(CommunityRepository communities) {
        this.communities = communities;
    }

    private static final ZoneId LISBON = ZoneId.of("Europe/Lisbon");
    private static final DateTimeFormatter WHEN =
            DateTimeFormatter.ofPattern("EEE, d 'de' MMM 'às' HH:mm", Locale.forLanguageTag("pt-PT"));
    private static final String GENERIC_TITLE = "Jynlo — Join the game.";
    private static final String GENERIC_DESCRIPTION = "Jynlo — encontra onde, quando e com quem jogar.";

    /** Older accounts may have a space inside the username (e.g. "Blas Manuel"). */
    private static final Pattern USERNAME = Pattern.compile("[\\p{L}0-9._-](?:[\\p{L}0-9._ -]{0,38}[\\p{L}0-9._-])?");
    private static final int DESCRIPTION_LIMIT = 180;

    private final SessionService sessionService;
    private final String siteUrl;
    private final String apiUrl;
    @Autowired(required = false)
    private CommunityRepository communities;
    @Autowired(required = false)
    private com.example.desporto24.service.share.ProfileShareCardService profileCards;

    /** Test hook, like setCommunities. */
    void setProfileCards(com.example.desporto24.service.share.ProfileShareCardService profileCards) {
        this.profileCards = profileCards;
    }
    @Autowired(required = false)
    private com.example.desporto24.repository.social.SocialPostRepository posts;
    /** One link for everyone: with the organiser's guest token, people without an account can confirm too. */
    @Autowired(required = false)
    private com.example.desporto24.service.SessionGuestRequestService guests;
    private static final Pattern GUEST_TOKEN = Pattern.compile("[A-Za-z0-9_-]{20,64}");

    /** Test hook, like setCommunities. */
    void setGuests(com.example.desporto24.service.SessionGuestRequestService guests) {
        this.guests = guests;
    }

    /** The guest page's preview, or null when the token is missing, malformed or no longer valid. */
    private SessionPublicPreviewResponse guestPreview(Long id, String guest) {
        if (guests == null || guest == null || !GUEST_TOKEN.matcher(guest).matches()) return null;
        try {
            return guests.preview(id, guest);
        } catch (RuntimeException invalid) {
            return null;
        }
    }

    /** Test hook, like setCommunities. */
    void setPosts(com.example.desporto24.repository.social.SocialPostRepository posts) {
        this.posts = posts;
    }

    public SessionShareController(
            SessionService sessionService,
            @Value("${desporto.public-site-url:https://jynlosports.com}") String siteUrl,
            @Value("${desporto.public-api-url:https://api.jynlosports.com}") String apiUrl) {
        this.sessionService = sessionService;
        this.siteUrl = siteUrl.replaceAll("/+$", "");
        this.apiUrl = apiUrl.replaceAll("/+$", "");
    }

    @GetMapping(value = "/sessions/{id}", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> session(@PathVariable Long id,
            @org.springframework.web.bind.annotation.RequestParam(name = "guest", required = false) String guest) {
        SessionPublicPreviewResponse invited = guestPreview(id, guest);
        if (invited != null) {
            // Same card as a public game, and the person lands on the page where they can confirm without an account.
            String q = "?guest=" + guest;
            String image = apiUrl + "/api/share/sessions/" + id + "/image.png" + q + "&v=" + imageVersion(invited);
            return html(siteUrl + "/sessions/" + id + q, siteUrl + "/s/sessions/" + id + q, cardFor(invited), image, true);
        }
        Card card;
        String image = null;
        try {
            SessionPublicPreviewResponse preview = sessionService.publicPreview(id);
            card = cardFor(preview);
            // The version changes when spots fill up or the game ends, so apps that cache pictures
            // by address fetch the new one.
            image = apiUrl + "/api/share/sessions/" + id + "/image.png?v=" + imageVersion(preview);
        } catch (SessionNotFound notPreviewable) {
            card = new Card(GENERIC_TITLE, GENERIC_DESCRIPTION);
        }
        return html(siteUrl + "/sessions/" + id, siteUrl + "/s/sessions/" + id, card, image, image != null);
    }

    /**
     * The game's preview picture: sport, day and time, city and free spots. Anything that cannot be
     * previewed (private, members-only, missing) gets the same generic picture, so the answer never
     * reveals whether such a game exists.
     */
    @GetMapping(value = "/sessions/{id}/image.png", produces = MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<byte[]> sessionImage(@PathVariable Long id,
            @org.springframework.web.bind.annotation.RequestParam(name = "guest", required = false) String guest) {
        byte[] png;
        SessionPublicPreviewResponse invited = guestPreview(id, guest);
        try {
            png = ShareImageRenderer.session(invited != null ? invited : sessionService.publicPreview(id));
        } catch (SessionNotFound notPreviewable) {
            png = ShareImageRenderer.generic();
        }
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(Duration.ofMinutes(10)).cachePublic())
                .header("X-Robots-Tag", "noindex")
                .contentType(MediaType.IMAGE_PNG)
                .body(png);
    }

    static String imageVersion(SessionPublicPreviewResponse preview) {
        return (preview.participantCount() == null ? "x" : preview.participantCount().toString())
                + "-" + (preview.maxParticipants() == null ? "x" : preview.maxParticipants().toString())
                + "-" + (preview.status() == null ? "x" : preview.status().name().toLowerCase(Locale.ROOT))
                + "-" + (preview.gameDate() == null ? "x" : Long.toString(preview.gameDate().getEpochSecond(), 36));
    }

    /**
     * Communities are discoverable by anyone (public and private alike), so the
     * card only uses the same safe presentation: name, sport, description, photo.
     * Never members, chats or games.
     */
    @GetMapping(value = "/communities/{id}", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> community(@PathVariable Long id) {
        Community community = communities == null ? null : communities.findWithSportsById(id).orElse(null);
        Card card = community == null ? new Card(GENERIC_TITLE, GENERIC_DESCRIPTION) : cardFor(community);
        String image = community == null ? null : mediaUrl(community.getPhotoUrl());
        return html(siteUrl + "/menu/communities/" + id, siteUrl + "/s/communities/" + id, card, image, false);
    }

    /**
     * A post shared on WhatsApp shows its own picture and text, but only when the author's
     * profile is public (a private profile's posts are for approved followers: generic card).
     */
    @GetMapping(value = "/posts/{id}", produces = MediaType.TEXT_HTML_VALUE)
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public ResponseEntity<String> post(@PathVariable Long id) {
        var post = posts == null || id == null ? null : posts.findById(id).orElse(null);
        var author = post == null ? null : post.getAuthor();
        if (post == null || author == null || author.isPrivateProfile()
                || author.getModerationSuspendedAt() != null || !Boolean.TRUE.equals(author.getEnabled())) {
            return html(siteUrl + "/posts/" + id, siteUrl + "/s/posts/" + id,
                    new Card(GENERIC_TITLE, GENERIC_DESCRIPTION), null, false);
        }
        String name = clean(author.getFullName());
        String who = name != null ? name : "@" + author.getUsername();
        String text = clean(post.getContent());
        if (text != null) {
            text = text.replaceAll("\\s+", " ");
            if (text.length() > DESCRIPTION_LIMIT) text = text.substring(0, DESCRIPTION_LIMIT - 1).trim() + "…";
        }
        Card card = new Card(who + " na Jynlo", text != null ? text : "Vê a publicação de " + who + " na Jynlo.");
        String image = mediaUrl(post.getImageUrl());
        if (image == null && post.getExtraMedia() != null) {
            image = post.getExtraMedia().stream()
                    .filter(m -> m.getMimeType() != null && m.getMimeType().startsWith("image/"))
                    .map(m -> mediaUrl(m.getUrl())).filter(java.util.Objects::nonNull).findFirst().orElse(null);
        }
        if (image == null) image = mediaUrl(author.getProfilePicUrl());
        return html(siteUrl + "/posts/" + id, siteUrl + "/s/posts/" + id, card, image, false);
    }

    /**
     * A profile card shows only the username, which is already in the link.
     * It never says whether the account exists, and never shows the name,
     * photo or city: those stay behind sign-in and the profile's privacy.
     */
    @GetMapping(value = "/profiles/{username}", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> profile(@PathVariable String username) {
        String handle = username == null ? "" : username.trim();
        if (!USERNAME.matcher(handle).matches()) {
            return html(siteUrl + "/", null, new Card(GENERIC_TITLE, GENERIC_DESCRIPTION), null, false);
        }
        Card card = new Card("@" + handle + " na Jynlo",
                "Vê o perfil de @" + handle + " e combina um jogo na Jynlo.");
        String path = org.springframework.web.util.UriUtils.encodePathSegment(handle, java.nio.charset.StandardCharsets.UTF_8);
        String image = profileCards == null ? null
                : apiUrl + "/api/share/profiles/" + path + "/image.png?v=" + java.time.LocalDate.now(LISBON).toEpochDay();
        return html(siteUrl + "/menu/profiles/" + path, siteUrl + "/s/profiles/" + path, card, image, image != null);
    }

    /** The profile's preview picture; unknown, blocked or invalid profiles get the generic picture. */
    @GetMapping(value = "/profiles/{username}/image.png", produces = MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<byte[]> profileImage(@PathVariable String username) {
        String handle = username == null ? "" : username.trim();
        byte[] png = null;
        if (profileCards != null && USERNAME.matcher(handle).matches()) {
            png = profileCards.card(handle).map(ShareImageRenderer::profile).orElse(null);
        }
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(Duration.ofMinutes(30)).cachePublic())
                .header("X-Robots-Tag", "noindex")
                .contentType(MediaType.IMAGE_PNG)
                .body(png == null ? ShareImageRenderer.generic() : png);
    }

    private ResponseEntity<String> html(String url, String shareUrl, Card card, String image, boolean knownSize) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(Duration.ofMinutes(5)).cachePublic())
                .header("X-Robots-Tag", "noindex")
                .body(page(url, shareUrl, card, image, knownSize));
    }

    private static Card cardFor(Community community) {
        String name = clean(community.getName());
        String sport = clean(community.getSport());
        String title = (name == null ? "Comunidade" : name) + " · comunidade na Jynlo";
        String description = clean(community.getDescription());
        if (description == null) {
            description = (sport == null ? "Uma comunidade" : "Comunidade de " + sport)
                    + " na Jynlo. Junta-te e combina jogos.";
        } else {
            description = description.replaceAll("\\s+", " ");
            if (description.length() > DESCRIPTION_LIMIT) {
                description = description.substring(0, DESCRIPTION_LIMIT - 1).trim() + "…";
            }
        }
        return new Card(title, description);
    }

    /** Only our own media or an https address; anything else falls back to the default image. */
    private String mediaUrl(String photoUrl) {
        String url = clean(photoUrl);
        if (url == null) return null;
        if (url.startsWith("/media/")) return siteUrl + url;
        if (url.startsWith("https://")) return url;
        return null;
    }

    private static Card cardFor(SessionPublicPreviewResponse preview) {
        String sport = clean(preview.sport());
        String city = clean(preview.city());
        StringBuilder title = new StringBuilder(sport == null ? "Jogo" : sport);
        if (city != null) title.append(" em ").append(city);
        if (preview.gameDate() != null) {
            title.append(" · ").append(WHEN.format(preview.gameDate().atZone(LISBON)));
        }
        return new Card(title.toString(), descriptionFor(preview));
    }

    /**
     * Reads like the IN/OUT polls people use in WhatsApp groups: who is in, what is left, the price,
     * and one tap to join. Kept short so WhatsApp shows it whole.
     */
    static String descriptionFor(SessionPublicPreviewResponse preview) {
        SessionStatus status = preview.status();
        if (status == SessionStatus.CANCELLED) return "Este jogo foi cancelado.";
        if (status == SessionStatus.COMPLETED) return "Este jogo já terminou.";
        Integer max = preview.maxParticipants();
        Integer taken = preview.participantCount();
        String price = priceText(preview.priceAmount());
        String in = taken == null || taken <= 0 ? null : "✅ " + taken + (taken == 1 ? " inscrito" : " inscritos");
        if (status == SessionStatus.FULL || (max != null && taken != null && taken >= max)) {
            return (in == null ? "" : in + " · ") + "Jogo completo. Vê outros jogos perto de ti na Jynlo.";
        }
        StringBuilder text = new StringBuilder();
        if (max != null && taken != null) {
            int free = Math.max(0, max - taken);
            text.append(in == null ? "Sê o primeiro a entrar" : in).append(" · ")
                .append(free == 1 ? "1 vaga livre" : free + " vagas livres");
        }
        if (price != null) text.append(text.isEmpty() ? "" : " · ").append(price);
        return text.isEmpty() ? "Junta-te a este jogo na Jynlo." : text + ". Toca para entrar no jogo.";
    }

    /** "5 € por pessoa", "5,50 € por pessoa"; free or unknown games say nothing about money. */
    static String priceText(java.math.BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) return null;
        java.math.BigDecimal value = amount.setScale(2, java.math.RoundingMode.HALF_UP);
        String number = value.stripTrailingZeros().scale() <= 0
                ? value.setScale(0, java.math.RoundingMode.UNNECESSARY).toPlainString()
                : value.toPlainString().replace('.', ',');
        return number + " € por pessoa";
    }

    /**
     * The card is read by WhatsApp, Facebook and others from this page, so og:url points back to it through the
     * site's /s/… address (Render rewrites /s/* to /api/share/*); Facebook would otherwise re-read the site's
     * generic page. People are sent straight on to the site, where the
     * app takes over through its universal/app links when it is installed.
     */
    private String page(String url, String shareUrl, Card card, String customImage, boolean knownSize) {
        String title = escape(card.title());
        String description = escape(card.description());
        String canonical = escape(url);
        String ogUrl = escape(shareUrl == null ? url : shareUrl);
        String image = escape(customImage == null ? siteUrl + "/assets/og-default.png" : customImage);
        // The default and game pictures are 1200x630; a community photo's size is not known, so it is not declared.
        String imageMeta = customImage == null || knownSize
                ? "<meta property=\"og:image:type\" content=\"image/png\">\n<meta property=\"og:image:width\" content=\"1200\">\n<meta property=\"og:image:height\" content=\"630\">"
                : "";
        return """
                <!doctype html>
                <html lang="pt-PT">
                <head>
                <meta charset="utf-8">
                <title>%1$s</title>
                <meta name="robots" content="noindex">
                <meta name="description" content="%2$s">
                <link rel="canonical" href="%3$s">
                <meta property="og:site_name" content="Jynlo">
                <meta property="og:locale" content="pt_PT">
                <meta property="og:type" content="website">
                <meta property="og:title" content="%1$s">
                <meta property="og:description" content="%2$s">
                <meta property="og:url" content="%6$s">
                <meta http-equiv="refresh" content="0; url=%3$s">
                <meta property="og:image" content="%4$s">
                %5$s
                <meta name="twitter:card" content="summary_large_image">
                <meta name="twitter:title" content="%1$s">
                <meta name="twitter:description" content="%2$s">
                <meta name="twitter:image" content="%4$s">
                </head>
                <body>
                <p><a href="%3$s">Abrir na Jynlo</a></p>
                <script>location.replace(document.querySelector('link[rel=canonical]').href);</script>
                </body>
                </html>
                """.formatted(title, description, canonical, image, imageMeta, ogUrl);
    }

    /**
     * Escapes only the characters that can break out of HTML text or attributes.
     * The one-argument HtmlUtils.htmlEscape defaults to ISO-8859-1 and would also
     * turn accented letters and dashes into named entities.
     */
    private static String escape(String value) {
        return HtmlUtils.htmlEscape(value, "UTF-8");
    }

    private static String clean(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private record Card(String title, String description) {
    }
}
