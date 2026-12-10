package com.example.desporto24.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Centre of a city written as text, for games that only have a city (no address, map point or venue).
 * Used only to place such games on the discovery map, which already shows approximate zones.
 * Common Portuguese cities are built in; any other city is looked up once on Photon (OpenStreetMap),
 * in the background, so a discovery request never waits for the lookup.
 */
@Service
public class CityCentreService {
    private static final Logger log = LoggerFactory.getLogger(CityCentreService.class);
    private static final String ENDPOINT = "https://photon.komoot.io/api/";
    private static final long MISS_RETRY_MS = 6 * 60 * 60_000L;

    public record Centre(double latitude, double longitude) {}

    private static final Map<String, Centre> KNOWN = Map.ofEntries(
            Map.entry("lisboa", new Centre(38.7223, -9.1393)),
            Map.entry("lisbon", new Centre(38.7223, -9.1393)),
            Map.entry("lisbonne", new Centre(38.7223, -9.1393)),
            Map.entry("porto", new Centre(41.1579, -8.6291)),
            Map.entry("oporto", new Centre(41.1579, -8.6291)),
            Map.entry("braga", new Centre(41.5454, -8.4265)),
            Map.entry("coimbra", new Centre(40.2033, -8.4103)),
            Map.entry("faro", new Centre(37.0194, -7.9322)),
            Map.entry("aveiro", new Centre(40.6405, -8.6538)),
            Map.entry("setubal", new Centre(38.5244, -8.8882)),
            Map.entry("evora", new Centre(38.5714, -7.9135)),
            Map.entry("leiria", new Centre(39.7436, -8.8071)),
            Map.entry("viseu", new Centre(40.6566, -7.9125)),
            Map.entry("guimaraes", new Centre(41.4425, -8.2918)),
            Map.entry("funchal", new Centre(32.6669, -16.9241)),
            Map.entry("ponta delgada", new Centre(37.7412, -25.6756)),
            Map.entry("sintra", new Centre(38.8029, -9.3817)),
            Map.entry("cascais", new Centre(38.6979, -9.4215)),
            Map.entry("oeiras", new Centre(38.6970, -9.3017)),
            Map.entry("almada", new Centre(38.6790, -9.1569)),
            Map.entry("amadora", new Centre(38.7538, -9.2308)),
            Map.entry("loures", new Centre(38.8309, -9.1685)),
            Map.entry("odivelas", new Centre(38.7927, -9.1838)),
            Map.entry("seixal", new Centre(38.6401, -9.1015)),
            Map.entry("barreiro", new Centre(38.6631, -9.0724)),
            Map.entry("matosinhos", new Centre(41.1844, -8.6963)),
            Map.entry("vila nova de gaia", new Centre(41.1239, -8.6118)),
            Map.entry("gaia", new Centre(41.1239, -8.6118)),
            Map.entry("maia", new Centre(41.2357, -8.6199)),
            Map.entry("gondomar", new Centre(41.1442, -8.5323)),
            Map.entry("madrid", new Centre(40.4168, -3.7038)),
            Map.entry("barcelona", new Centre(41.3874, 2.1686)),
            Map.entry("sevilla", new Centre(37.3891, -5.9845)),
            Map.entry("valencia", new Centre(39.4699, -0.3763)),
            Map.entry("london", new Centre(51.5072, -0.1276)),
            Map.entry("londres", new Centre(51.5072, -0.1276)),
            Map.entry("paris", new Centre(48.8566, 2.3522))
    );

    private final HttpClient client;
    private final ObjectMapper mapper = new ObjectMapper();
    private final ConcurrentHashMap<String, Centre> found = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> missedAt = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Boolean> inFlight = new ConcurrentHashMap<>();
    private final AtomicLong nextAllowedMs = new AtomicLong(0);
    private final boolean lookupEnabled;

    public CityCentreService() {
        this(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build(), true);
    }

    CityCentreService(HttpClient client, boolean lookupEnabled) {
        this.client = client;
        this.lookupEnabled = lookupEnabled;
    }

    private static final Map<String, String> ENGLISH_TO_PORTUGUESE = Map.of(
            "lisbon", "Lisboa", "oporto", "Porto", "azores", "Açores", "lisbonne", "Lisboa");

    /** "Lisbon" → "Lisboa", "Oporto" → "Porto": games keep the Portuguese name; anything else is kept as written. */
    public static String portugueseName(String city) {
        if (city == null) return null;
        String trimmed = city.trim();
        String portuguese = ENGLISH_TO_PORTUGUESE.get(key(trimmed));
        return portuguese == null || trimmed.contains(",") ? trimmed : portuguese;
    }

    /** "Lisboa", " LISBOA ", "Lisbon, Portugal" → "lisboa" / "lisbon"; accents removed. */
    static String key(String city) {
        if (city == null) return "";
        String first = city.split(",")[0];
        String plain = Normalizer.normalize(first, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return plain.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    /** The centre if known now; otherwise starts a background lookup and returns empty this time. */
    public Optional<Centre> centreOf(String city) {
        String key = key(city);
        if (key.length() < 2 || key.length() > 80) return Optional.empty();
        Centre known = KNOWN.get(key);
        if (known != null) return Optional.of(known);
        Centre cached = found.get(key);
        if (cached != null) return Optional.of(cached);
        if (!lookupEnabled) return Optional.empty();
        Long missed = missedAt.get(key);
        if (missed != null && System.currentTimeMillis() - missed < MISS_RETRY_MS) return Optional.empty();
        if (inFlight.putIfAbsent(key, Boolean.TRUE) == null) {
            Thread.ofVirtual().name("city-centre-" + key).start(() -> {
                try { lookup(key, city.split(",")[0].trim()); } finally { inFlight.remove(key); }
            });
        }
        return Optional.empty();
    }

    private void lookup(String key, String city) {
        // Public Photon is for modest use: at most one lookup per second from this process.
        long now = System.currentTimeMillis();
        long wait = nextAllowedMs.getAndUpdate(previous -> Math.max(previous, now) + 1000) - now;
        try {
            if (wait > 0) Thread.sleep(Math.min(wait, 10_000));
            String url = ENDPOINT + "?q=" + URLEncoder.encode(city, StandardCharsets.UTF_8)
                    + "&limit=1&layer=city&layer=locality&layer=district";
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(8))
                    .header("Accept", "application/json")
                    .header("User-Agent", "Jynlo/1.0 (https://jynlosports.com)")
                    .GET().build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            Centre centre = response.statusCode() == 200 ? parse(response.body()) : null;
            if (centre == null) missedAt.put(key, System.currentTimeMillis());
            else { found.put(key, centre); missedAt.remove(key); }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (Exception failed) {
            missedAt.put(key, System.currentTimeMillis());
            log.info("City centre lookup failed for '{}': {}", key, failed.getClass().getSimpleName());
        }
    }

    Centre parse(String body) throws java.io.IOException {
        JsonNode coordinates = mapper.readTree(body).path("features").path(0).path("geometry").path("coordinates");
        if (!coordinates.isArray() || coordinates.size() < 2) return null;
        double longitude = coordinates.get(0).asDouble(Double.NaN);
        double latitude = coordinates.get(1).asDouble(Double.NaN);
        if (!Double.isFinite(latitude) || !Double.isFinite(longitude)
                || Math.abs(latitude) > 90 || Math.abs(longitude) > 180) return null;
        return new Centre(latitude, longitude);
    }
}
