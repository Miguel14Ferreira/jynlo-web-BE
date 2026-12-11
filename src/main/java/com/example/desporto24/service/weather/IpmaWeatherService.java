package com.example.desporto24.service.weather;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Daily forecast from IPMA open data (Portugal only, up to 5 days, per district
 * capital/island). Only the game's coarse place leaves the server: the request
 * names an IPMA location id, never account data or a device location.
 * Source must always be credited («Fonte: IPMA»).
 */
@Service
public class IpmaWeatherService {
    private static final Logger log = LoggerFactory.getLogger(IpmaWeatherService.class);
    static final String BASE = "https://api.ipma.pt/open-data/";
    private static final long DAY_MS = 24 * 3_600_000L, FORECAST_MS = 60 * 60_000L;
    /** Farther than this from every IPMA location (e.g. abroad) → no forecast. */
    static final double MAX_KM = 80;

    public record Place(long id, String name, double latitude, double longitude) {}
    public record Forecast(LocalDate date, Integer minC, Integer maxC, Integer rainChance,
                           int weatherType, String descriptionPt, String descriptionEn, String place, String source) {}
    private record Cached<T>(T value, long expiresAt) {}

    private final HttpClient client;
    private final ObjectMapper mapper = new ObjectMapper();
    private volatile Cached<List<Place>> places;
    private volatile Cached<Map<Integer, String[]>> types;
    private final ConcurrentHashMap<Long, Cached<JsonNode>> forecasts = new ConcurrentHashMap<>();

    public IpmaWeatherService() { this(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(6)).build()); }
    IpmaWeatherService(HttpClient client) { this.client = client; }

    /** Forecast for that day near those coordinates, or empty (abroad, too far ahead, IPMA unavailable). */
    public Optional<Forecast> forecast(double latitude, double longitude, LocalDate day) {
        try {
            List<Place> list = places();
            Place near = nearest(list, latitude, longitude);
            if (near == null) return Optional.empty();
            JsonNode daily = daily(near.id());
            return pick(daily, day, near, typeNames());
        } catch (Exception e) {
            log.debug("IPMA forecast unavailable: {}", e.toString());
            return Optional.empty();
        }
    }

    static Place nearest(List<Place> list, double lat, double lon) {
        Place best = null; double bestKm = Double.MAX_VALUE;
        for (Place p : list) {
            double km = km(lat, lon, p.latitude(), p.longitude());
            if (km < bestKm) { bestKm = km; best = p; }
        }
        return bestKm <= MAX_KM ? best : null;
    }

    static double km(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1), dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2) + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 6371 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    static List<Place> parsePlaces(JsonNode root) {
        List<Place> out = new ArrayList<>();
        for (JsonNode n : root.path("data")) {
            Double lat = number(n.get("latitude")), lon = number(n.get("longitude"));
            long id = n.path("globalIdLocal").asLong(0);
            if (lat != null && lon != null && id > 0) out.add(new Place(id, n.path("local").asText(""), lat, lon));
        }
        return out;
    }

    static Map<Integer, String[]> parseTypes(JsonNode root) {
        Map<Integer, String[]> out = new HashMap<>();
        for (JsonNode n : root.path("data"))
            out.put(n.path("idWeatherType").asInt(-99),
                    new String[]{n.path("descWeatherTypePT").asText(""), n.path("descWeatherTypeEN").asText("")});
        return out;
    }

    static Optional<Forecast> pick(JsonNode daily, LocalDate day, Place place, Map<Integer, String[]> names) {
        for (JsonNode n : daily.path("data")) {
            if (!day.toString().equals(n.path("forecastDate").asText())) continue;
            int type = n.path("idWeatherType").asInt(0);
            if (type <= 0) return Optional.empty();
            String[] d = names.getOrDefault(type, new String[]{"", ""});
            Double min = number(n.get("tMin")), max = number(n.get("tMax"));
            Double rain = number(n.has("precipitaProb") ? n.get("precipitaProb") : n.get("probPrecipita"));
            return Optional.of(new Forecast(day, round(min), round(max),
                    rain == null || rain < 0 ? null : (int) Math.round(rain),
                    type, d[0], d[1], place.name(), "IPMA"));
        }
        return Optional.empty();
    }

    private static Integer round(Double v) { return v == null || v < -60 || v > 60 ? null : (int) Math.round(v); }

    static Double number(JsonNode n) {
        if (n == null || n.isNull()) return null;
        if (n.isNumber()) return n.asDouble();
        try { double v = Double.parseDouble(n.asText().trim()); return Double.isFinite(v) ? v : null; }
        catch (NumberFormatException e) { return null; }
    }

    private List<Place> places() throws Exception {
        Cached<List<Place>> c = places;
        if (c != null && c.expiresAt() > System.currentTimeMillis()) return c.value();
        List<Place> list = parsePlaces(get("distrits-islands.json"));
        if (!list.isEmpty()) places = new Cached<>(list, System.currentTimeMillis() + DAY_MS);
        return list;
    }

    private Map<Integer, String[]> typeNames() {
        Cached<Map<Integer, String[]>> c = types;
        if (c != null && c.expiresAt() > System.currentTimeMillis()) return c.value();
        try {
            Map<Integer, String[]> m = parseTypes(get("weather-type-classe.json"));
            types = new Cached<>(m, System.currentTimeMillis() + DAY_MS);
            return m;
        } catch (Exception e) { return Map.of(); }
    }

    private JsonNode daily(long id) throws Exception {
        Cached<JsonNode> c = forecasts.get(id);
        if (c != null && c.expiresAt() > System.currentTimeMillis()) return c.value();
        JsonNode n = get("forecast/meteorology/cities/daily/" + id + ".json");
        forecasts.put(id, new Cached<>(n, System.currentTimeMillis() + FORECAST_MS));
        return n;
    }

    private JsonNode get(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(BASE + path))
                .timeout(Duration.ofSeconds(8)).header("Accept", "application/json")
                .header("User-Agent", "Jynlo/1.0 (https://jynlosports.com)").GET().build();
        HttpResponse<String> r = client.send(request, HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() != 200) throw new IllegalStateException("IPMA HTTP " + r.statusCode());
        return mapper.readTree(r.body());
    }
}
