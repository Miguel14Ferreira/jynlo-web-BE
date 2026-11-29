package com.example.desporto24.service.ai;

import com.example.desporto24.enumeration.CommunityRole;
import com.example.desporto24.model.Profile;
import com.example.desporto24.repository.ProfileRepository;
import com.example.desporto24.repository.community.CommunityMemberRepository;
import com.example.desporto24.security.SensitiveActionRateLimiter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.time.Duration;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Reads a ranking table from a screenshot, photo or PDF with Claude (vision) and returns
 * it as plain rows. Nothing is saved: the organiser checks the rows and then imports them
 * through the normal spreadsheet path. Dormant until ANTHROPIC_API_KEY is set.
 */
@Slf4j
@Service
public class RankingImageReader {

    public record ExtractedTable(List<String> columns, List<List<String>> rows,
                                 List<List<Integer>> uncertain, String note) {}

    static final long MAX_BYTES = 8L * 1024 * 1024;
    static final int MAX_PER_COMMUNITY_PER_DAY = 30;
    static final int MAX_ROWS = 300;
    static final int MAX_COLUMNS = 15;

    static final String PROMPT = """
            The image is a sports ranking/standings table (players or teams) from an amateur group in Portugal.
            Copy the table exactly as it appears. Do not invent, compute or reorder anything.
            Answer with ONLY a JSON object, no other text:
            {"columns": ["header 1", ...], "rows": [["cell", ...], ...], "uncertain": [[rowIndex, columnIndex], ...], "note": "short note in European Portuguese or empty"}
            Rules:
            - Keep the original column headers (e.g. "Nome", "J", "V", "E", "D", "Golos", "Pontos"). If there are no headers, use short Portuguese names that describe the column.
            - One row per player/team, cells as text exactly as written (numbers without units).
            - Leave a cell empty ("") when it is unreadable, and list it in "uncertain"; also list cells you are not sure about.
            - rowIndex and columnIndex are 0-based positions in "rows" and "columns".
            - If there is no table, return {"columns": [], "rows": [], "uncertain": [], "note": "Não encontrei uma tabela de classificação nesta imagem."}
            """;

    private final ProfileRepository profiles;
    private final CommunityMemberRepository members;
    private final ObjectMapper json = new ObjectMapper();
    private final Map<String, Integer> dailyUse = new ConcurrentHashMap<>();
    private final RestClient http;

    @Value("${desporto.ai.anthropic-api-key:}")
    String apiKey;
    @Value("${desporto.ai.vision-model:claude-sonnet-5-5}")
    String model;

    @Autowired(required = false)
    private SensitiveActionRateLimiter rateLimiter;

    public RankingImageReader(ProfileRepository profiles, CommunityMemberRepository members) {
        this.profiles = profiles;
        this.members = members;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout((int) Duration.ofSeconds(10).toMillis());
        factory.setReadTimeout((int) Duration.ofSeconds(90).toMillis());
        this.http = RestClient.builder().requestFactory(factory).baseUrl("https://api.anthropic.com").build();
    }

    public boolean available() {
        return apiKey != null && !apiKey.isBlank();
    }

    public ExtractedTable extract(Long communityId, String username, MultipartFile file) {
        requireManager(communityId, username);
        if (!available()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "A leitura de imagens ainda não está ativa");
        }
        byte[] bytes = read(file);
        String mediaType = sniff(bytes);
        if (mediaType == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Envia uma imagem (PNG, JPG, WEBP) ou um PDF");
        }
        if (rateLimiter != null) {
            rateLimiter.requireCooldown("ranking-image", username, Duration.ofSeconds(20));
        }
        String dayKey = communityId + ":" + LocalDate.now();
        int used = dailyUse.merge(dayKey, 1, Integer::sum);
        if (used > MAX_PER_COMMUNITY_PER_DAY) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "Chegaste ao limite de imagens por hoje nesta comunidade. Tenta amanhã.");
        }
        if (dailyUse.size() > 5000) dailyUse.keySet().removeIf(key -> !key.endsWith(LocalDate.now().toString()));
        return parse(call(bytes, mediaType));
    }

    private String call(byte[] bytes, String mediaType) {
        Map<String, Object> source = Map.of("type", "base64", "media_type", mediaType,
                "data", Base64.getEncoder().encodeToString(bytes));
        Map<String, Object> media = Map.of("type", "application/pdf".equals(mediaType) ? "document" : "image",
                "source", source);
        Map<String, Object> body = Map.of(
                "model", model,
                "max_tokens", 8000,
                "messages", List.of(Map.of("role", "user", "content",
                        List.of(media, Map.of("type", "text", "text", PROMPT)))));
        try {
            String raw = http.post().uri("/v1/messages")
                    .header("x-api-key", apiKey)
                    .header("anthropic-version", "2023-06-01")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(json.writeValueAsString(body))
                    .retrieve()
                    .body(String.class);
            JsonNode response = raw == null ? null : json.readTree(raw);
            StringBuilder text = new StringBuilder();
            if (response != null) {
                for (JsonNode block : response.path("content")) {
                    if ("text".equals(block.path("type").asText())) text.append(block.path("text").asText());
                }
            }
            return text.toString();
        } catch (RestClientException | IOException exception) {
            // Never log the image or the key.
            log.warn("Ranking image reading failed: {}", exception.getClass().getSimpleName());
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "Não foi possível ler a imagem agora. Tenta outra vez daqui a pouco.");
        }
    }

    ExtractedTable parse(String text) {
        int start = text == null ? -1 : text.indexOf('{');
        int end = text == null ? -1 : text.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "Não consegui ler uma tabela nesta imagem. Experimenta uma imagem mais nítida.");
        }
        try {
            JsonNode root = json.readTree(text.substring(start, end + 1));
            List<String> columns = new ArrayList<>();
            for (JsonNode c : root.path("columns")) {
                if (columns.size() >= MAX_COLUMNS) break;
                columns.add(clean(c.asText("")));
            }
            List<List<String>> rows = new ArrayList<>();
            for (JsonNode r : root.path("rows")) {
                if (rows.size() >= MAX_ROWS) break;
                List<String> row = new ArrayList<>();
                for (int i = 0; i < columns.size(); i++) row.add(clean(r.path(i).asText("")));
                if (row.stream().anyMatch(cell -> !cell.isBlank())) rows.add(row);
            }
            List<List<Integer>> uncertain = new ArrayList<>();
            for (JsonNode u : root.path("uncertain")) {
                int row = u.path(0).asInt(-1), column = u.path(1).asInt(-1);
                if (row >= 0 && row < rows.size() && column >= 0 && column < columns.size()) {
                    uncertain.add(List.of(row, column));
                }
            }
            for (int r = 0; r < rows.size(); r++) {
                for (int c = 0; c < columns.size(); c++) {
                    if (rows.get(r).get(c).isBlank() && !uncertain.contains(List.of(r, c))) uncertain.add(List.of(r, c));
                }
            }
            String note = clean(root.path("note").asText(""));
            return new ExtractedTable(columns, rows, uncertain, note.length() > 300 ? note.substring(0, 300) : note);
        } catch (IOException exception) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "Não consegui ler uma tabela nesta imagem. Experimenta uma imagem mais nítida.");
        }
    }

    private static String clean(String value) {
        if (value == null) return "";
        String stripped = value.replaceAll("[\\p{Cntrl}]", " ").strip();
        // A cell starting with = + - @ could become a formula in a spreadsheet; keep numbers like -3.
        if (!stripped.isEmpty() && "=+@".indexOf(stripped.charAt(0)) >= 0) stripped = "'" + stripped;
        return stripped.length() > 80 ? stripped.substring(0, 80) : stripped;
    }

    private static byte[] read(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Escolhe uma imagem");
        }
        if (file.getSize() > MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "A imagem tem de ter no máximo 8 MB");
        }
        try {
            return file.getBytes();
        } catch (IOException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Não foi possível ler o ficheiro");
        }
    }

    /** Trust the file's bytes, not its name or declared type. */
    static String sniff(byte[] b) {
        if (b == null || b.length < 12) return null;
        if ((b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') return "image/png";
        if ((b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) return "image/jpeg";
        if (b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F' && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') return "image/webp";
        if (b[0] == '%' && b[1] == 'P' && b[2] == 'D' && b[3] == 'F') return "application/pdf";
        return null;
    }

    private void requireManager(Long communityId, String username) {
        Profile actor = profiles.findUserByUsernameIgnoreCase(username == null ? "" : username)
                .orElseThrow(() -> new AccessDeniedException("Utilizador não encontrado"));
        CommunityRole role = members.findByCommunityIdAndProfileId(communityId, actor.getId())
                .orElseThrow(() -> new AccessDeniedException("Não pertences a esta comunidade"))
                .getRole();
        if (role != CommunityRole.OWNER && role != CommunityRole.ADMIN) {
            throw new AccessDeniedException("Apenas gestores podem importar classificações");
        }
    }
}
