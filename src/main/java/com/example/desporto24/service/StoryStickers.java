package com.example.desporto24.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Instagram-style Story stickers, sent by the clients as JSON and stored as a cleaned copy.
 * Only known types and fields survive; positions are percentages of the Story frame.
 * TEXT: extra text, COUNTDOWN: title + time, GAME: a Jynlo game (viewers open it, access is checked there),
 * MENTION: @username. POLL: question + 2 options (viewers vote). QUESTION: prompt (viewers answer privately).
 */
public final class StoryStickers {
    public static final int MAX = 8;
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> TYPES = Set.of("TEXT", "COUNTDOWN", "GAME", "MENTION", "POLL", "QUESTION");
    private static final Set<String> COLORS = Set.of("white", "black", "mint", "yellow", "red", "blue");
    private static final Set<String> STYLES = Set.of("plain", "pill", "outline");
    private static final Pattern USERNAME = Pattern.compile("^[A-Za-z0-9_.-]{1,40}$");

    private StoryStickers() {}

    /** The cleaned sticker at index, or null. Used to check votes and answers against what was published. */
    public static JsonNode at(String clean, int index) {
        if (clean == null || index < 0) return null;
        try {
            JsonNode root = JSON.readTree(clean);
            return root.isArray() && index < root.size() ? root.get(index) : null;
        } catch (Exception e) { return null; }
    }

    /** Returns the cleaned JSON, or null when there are no stickers. Throws IllegalArgumentException (400). */
    public static String sanitize(String raw) {
        if (raw == null || raw.isBlank()) return null;
        if (raw.length() > 8000) throw new IllegalArgumentException("Autocolantes demasiado grandes");
        JsonNode root;
        try { root = JSON.readTree(raw); }
        catch (Exception e) { throw new IllegalArgumentException("Autocolantes inválidos"); }
        if (!root.isArray()) throw new IllegalArgumentException("Autocolantes inválidos");
        if (root.size() > MAX) throw new IllegalArgumentException("No máximo " + MAX + " autocolantes por Story");
        ArrayNode out = JSON.createArrayNode();
        Instant now = Instant.now();
        for (JsonNode item : root) {
            if (!item.isObject()) throw new IllegalArgumentException("Autocolante inválido");
            String type = item.path("type").asText("");
            if (!TYPES.contains(type)) throw new IllegalArgumentException("Tipo de autocolante desconhecido");
            ObjectNode clean = JSON.createObjectNode();
            clean.put("type", type);
            clean.put("x", bounded(item, "x", 0, 100, 50));
            clean.put("y", bounded(item, "y", 0, 100, 50));
            clean.put("rotation", bounded(item, "rotation", -180, 180, 0));
            clean.put("scale", bounded(item, "scale", 0.5, 3, 1));
            String color = item.path("color").asText("white");
            clean.put("color", COLORS.contains(color) ? color : "white");
            String style = item.path("style").asText("pill");
            clean.put("style", STYLES.contains(style) ? style : "pill");
            switch (type) {
                case "TEXT" -> clean.put("text", text(item, 80, true));
                case "COUNTDOWN" -> {
                    clean.put("text", text(item, 40, true));
                    Instant ends;
                    try { ends = Instant.parse(item.path("endsAt").asText("")); }
                    catch (Exception e) { throw new IllegalArgumentException("Data da contagem inválida"); }
                    if (ends.isBefore(now) || ends.isAfter(now.plus(366, ChronoUnit.DAYS)))
                        throw new IllegalArgumentException("A contagem tem de terminar no futuro");
                    clean.put("endsAt", ends.toString());
                }
                case "GAME" -> {
                    long id = item.path("sessionId").asLong(0);
                    if (id <= 0) throw new IllegalArgumentException("Jogo inválido");
                    clean.put("sessionId", id);
                    String label = text(item, 60, false);
                    if (label != null) clean.put("text", label);
                }
                case "MENTION" -> {
                    String username = item.path("username").asText("").replaceFirst("^@", "");
                    if (!USERNAME.matcher(username).matches()) throw new IllegalArgumentException("Utilizador inválido");
                    clean.put("username", username);
                }
                case "POLL" -> {
                    clean.put("text", text(item, 60, true));
                    JsonNode options = item.path("options");
                    if (!options.isArray() || options.size() != 2)
                        throw new IllegalArgumentException("A sondagem precisa de 2 opções");
                    ArrayNode cleanOptions = clean.putArray("options");
                    for (JsonNode option : options) {
                        String value = option.asText("").strip().replaceAll("\\s+", " ");
                        if (value.isEmpty() || value.length() > 25 || value.codePoints().anyMatch(Character::isISOControl))
                            throw new IllegalArgumentException("Cada opção pode ter até 25 caracteres");
                        cleanOptions.add(value);
                    }
                }
                case "QUESTION" -> clean.put("text", text(item, 60, true));
                default -> throw new IllegalArgumentException("Tipo de autocolante desconhecido");
            }
            out.add(clean);
        }
        return out.isEmpty() ? null : out.toString();
    }

    private static double bounded(JsonNode item, String field, double min, double max, double fallback) {
        JsonNode node = item.get(field);
        if (node == null || node.isNull()) return fallback;
        if (!node.isNumber() || !Double.isFinite(node.asDouble()))
            throw new IllegalArgumentException("Posição do autocolante inválida");
        return Math.max(min, Math.min(max, node.asDouble()));
    }

    private static String text(JsonNode item, int max, boolean required) {
        String value = item.path("text").asText("").strip().replaceAll("\\s+", " ");
        if (value.codePoints().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Texto do autocolante inválido");
        if (value.isEmpty()) {
            if (required) throw new IllegalArgumentException("Escreve o texto do autocolante");
            return null;
        }
        if (value.length() > max) throw new IllegalArgumentException("Texto do autocolante demasiado longo");
        return value;
    }
}
