package com.example.desporto24.service;

import com.example.desporto24.email.EmailSender;
import com.example.desporto24.enumeration.CommunityRole;
import com.example.desporto24.enumeration.CommunityVisibility;
import com.example.desporto24.model.Profile;
import com.example.desporto24.model.ProfilePrincipal;
import com.example.desporto24.model.community.Community;
import com.example.desporto24.model.community.CommunityMember;
import com.example.desporto24.repository.community.CommunityMemberRepository;
import com.example.desporto24.repository.community.CommunityRepository;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.SessionRepository;
import com.example.desporto24.utility.JWTokenProvider;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * The Colégio Pio game day, end to end over real HTTP + signed JWT + PostgreSQL 16:
 * create a community game → players join → the extra ones wait → teams → the game is
 * played → one player missed it → official result → only those who played pay.
 * Fictional users and a disposable database only: never production, never Resend.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.liquibase.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.open-in-view=true",
        "spring.datasource.hikari.schema=desporto24",
        "spring.jpa.properties.hibernate.default_schema=desporto24",
        "springdoc.api-docs.enabled=false",
        "desporto.app.jwtSecret=isolated_jynlo_game_day_jwt_contract_key_2026",
        "desporto.cors.allowed-origins=http://127.0.0.1:4200",
        "UI_APP_URL=http://127.0.0.1:4200",
        "VERIFY_EMAIL_HOST=http://127.0.0.1:8080",
        "AES_ENCRYPTION_KEY=ciKey1",
        "desporto.media.provider=local",
        "POSTGRES_SCHEMA=desporto24"
})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class GameDayFullFlowAuthenticatedPgIT {
    @TestConfiguration
    static class Isolated {
        @Bean(name = "fixtureOptionalEmailSender") @Primary
        EmailSender fixtureOptionalEmailSender() { return mock(EmailSender.class); }
    }

    @DynamicPropertySource
    static void localOnlyDatabase(DynamicPropertyRegistry registry) {
        String url = System.getenv("JYNLO_TEST_PG_JDBC_URL");
        if (!"jdbc:postgresql://127.0.0.1:5432/game_day_qa".equals(url)) {
            throw new IllegalStateException("Only local disposable game_day_qa is allowed");
        }
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> System.getenv("JYNLO_TEST_PG_USERNAME"));
        registry.add("spring.datasource.password", () -> System.getenv("JYNLO_TEST_PG_PASSWORD"));
    }

    @Value("${local.server.port}") int port;
    @Autowired ProfileRepository profiles;
    @Autowired CommunityRepository communities;
    @Autowired CommunityMemberRepository members;
    @Autowired SessionRepository sessions;
    @Autowired JWTokenProvider jwt;

    final ObjectMapper mapper = new ObjectMapper();
    final HttpClient client = HttpClient.newHttpClient();
    final Map<String, String> token = new LinkedHashMap<>();
    Long community;

    @BeforeAll
    void fixture() {
        Profile owner = profile("pio_org");
        Community c = communities.saveAndFlush(Community.builder().name("Colégio Pio QA")
                .sport("Futebol").visibility(CommunityVisibility.PRIVATE).owner(owner)
                .rankingsEnabled(true).createdAt(Instant.now()).build());
        community = c.getId();
        add(c, owner, CommunityRole.OWNER);
        for (String u : List.of("pio_a", "pio_b", "pio_c", "pio_d", "pio_e")) add(c, profile(u), CommunityRole.MEMBER);
    }

    Profile profile(String username) {
        Profile p = new Profile();
        p.setUsername(username); p.setFullName("Fictional " + username);
        p.setEmail(username + "@example.invalid"); p.setEnabled(true); p.setNotLocked(true);
        p.setMFA(false); p.setRole("ROLE_USER"); p.setAuthorities(new String[]{"ROLE_USER"});
        Profile saved = profiles.saveAndFlush(p);
        token.put(username, jwt.generateJwtToken(new ProfilePrincipal(saved)));
        return saved;
    }

    void add(Community c, Profile p, CommunityRole role) {
        members.saveAndFlush(CommunityMember.builder().community(c).profile(p).role(role).joinedAt(Instant.now()).build());
    }

    JsonNode api(String method, String path, String user, Object body, int expected) throws Exception {
        var req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(25)).header("Accept", "application/json");
        if (user != null) req.header("Authorization", "Bearer " + token.get(user));
        if (body != null) {
            req.header("Content-Type", "application/json");
            req.method(method, HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)));
        } else req.method(method, HttpRequest.BodyPublishers.noBody());
        HttpResponse<String> r = client.send(req.build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(expected, r.statusCode(), method + " " + path + " as " + user + " -> " + r.statusCode() + " " + r.body());
        return r.body().isBlank() ? mapper.createObjectNode() : mapper.readTree(r.body());
    }

    @Test
    void gameDayFromCreationToPayingOnlyThoseWhoPlayed() throws Exception {
        // 1. The organiser creates a 4-player community game, 20 € each, and plays in it.
        Map<String, Object> create = new HashMap<>();
        create.put("sport", "Futebol");
        create.put("gameDate", Instant.now().plus(Duration.ofDays(2)).toString());
        create.put("city", "Lisboa");
        create.put("address", "Rua Fictícia 1");
        create.put("maxParticipants", 4);
        create.put("minParticipants", 4);
        create.put("priceAmount", 20);
        create.put("communityId", community);
        create.put("organiserPlays", true);
        create.put("privateGame", false);
        create.put("confirmActivateRankings", false);
        // A request missing required fields is the caller's mistake: 400 with a reason, never a 500.
        Map<String, Object> incomplete = new HashMap<>(create);
        incomplete.remove("privateGame");
        assertEquals("Faltam dados ou há dados inválidos no pedido.",
                api("POST", "/api/sessions", "pio_org", incomplete, 400).path("message").asText());
        Map<String, Object> tooSmall = new HashMap<>(create);
        tooSmall.put("maxParticipants", 1);
        api("POST", "/api/sessions", "pio_org", tooSmall, 400);
        JsonNode game = api("POST", "/api/sessions", "pio_org", create, 201);
        long id = game.path("id").asLong();
        assertTrue(id > 0);
        String base = "/api/sessions/" + id;

        // 2. Three join and fill it; the next two go to the waiting list, in order.
        for (String u : List.of("pio_a", "pio_b", "pio_c"))
            assertEquals("PARTICIPANT", api("POST", base + "/join", u, null, 200).path("state").asText(), u);
        JsonNode d = api("POST", base + "/join", "pio_d", null, 200);
        assertEquals("WAITLISTED", d.path("state").asText());
        assertEquals(1, d.path("waitlistPosition").asInt());
        assertEquals(2, api("POST", base + "/join", "pio_e", null, 200).path("waitlistPosition").asInt());

        Map<String, Long> participantId = new HashMap<>();
        for (JsonNode p : api("GET", base + "/participants", "pio_org", null, 200))
            participantId.put(p.path("username").asText(), p.path("id").asLong());
        assertEquals(Set.of("pio_org", "pio_a", "pio_b", "pio_c"), participantId.keySet(),
                "only the four who fit are playing; the waiting list is not in the team");

        // 3. Teams, chosen by the organiser (2 vs 2).
        JsonNode teams = api("POST", base + "/teams/confirm?source=MANUAL", "pio_org",
                Map.of("teamA", List.of("pio_org", "pio_a"), "teamB", List.of("pio_b", "pio_c")), 200);
        assertEquals(2, teams.path("teamA").size());
        assertEquals(2, teams.path("teamB").size());

        // 4. Paying before the game is refused; the method is "on the day".
        api("PUT", base + "/payments/method", "pio_org", Map.of("method", "IN_PERSON"), 200);
        api("PUT", base + "/payments/me", "pio_a", Map.of("paid", true), 409);

        // 5. The game is played (kick-off moves to 2 hours ago); pio_c did not show up.
        var s = sessions.findById(id).orElseThrow();
        s.setGameDate(Date.from(Instant.now().minus(Duration.ofHours(2))));
        sessions.saveAndFlush(s);
        api("PUT", base + "/participants/" + participantId.get("pio_c") + "/attendance", "pio_org",
                Map.of("status", "NO_SHOW"), 204);

        // 6. Official result: Team A 3 – 1 Team B.
        Map<String, Object> result = new HashMap<>();
        result.put("outcome", "A");
        result.put("scoreA", 3);
        result.put("scoreB", 1);
        result.put("players", List.of(
                Map.of("username", "pio_org", "team", "A", "goals", 2),
                Map.of("username", "pio_a", "team", "A", "goals", 1),
                Map.of("username", "pio_b", "team", "B", "goals", 1)));
        api("POST", "/api/communities/" + community + "/sessions/" + id + "/competition-result", "pio_org", result, 200);
        JsonNode official = api("GET", base + "/official-result", "pio_a", null, 200);
        assertEquals(3, official.path("scoreA").asInt(), official.toString());
        assertEquals(1, official.path("scoreB").asInt(), official.toString());

        // 7. Who pays: those who played. Not the no-show, not the waiting list.
        JsonNode pay = api("GET", base + "/payments", "pio_org", null, 200);
        Set<String> due = new HashSet<>();
        pay.path("players").forEach(p -> due.add(p.path("username").asText()));
        assertFalse(due.contains("pio_c"), "the player who did not show up does not pay: " + pay);
        assertFalse(due.contains("pio_d") || due.contains("pio_e"), "the waiting list does not pay: " + pay);
        assertTrue(due.containsAll(Set.of("pio_a", "pio_b")), "those who played pay: " + pay);

        api("PUT", base + "/payments/me", "pio_d", Map.of("paid", true), 403);
        api("PUT", base + "/payments/me", "pio_a", Map.of("paid", true), 200);
        JsonNode confirmed = api("PUT", base + "/payments/players/pio_a", "pio_org", Map.of("paid", true), 200);
        boolean aConfirmed = false;
        for (JsonNode p : confirmed.path("players"))
            if ("pio_a".equals(p.path("username").asText())) aConfirmed = !p.path("confirmedAt").isNull() && !p.path("confirmedAt").isMissingNode();
        assertTrue(aConfirmed, "the organiser confirmed pio_a's payment: " + confirmed);
    }
}
