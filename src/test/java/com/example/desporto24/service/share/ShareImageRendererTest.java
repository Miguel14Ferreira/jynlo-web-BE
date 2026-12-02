package com.example.desporto24.service.share;

import com.example.desporto24.enumeration.SessionStatus;
import com.example.desporto24.model.dto.session.SessionPublicPreviewResponse;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class ShareImageRendererTest {

    private static SessionPublicPreviewResponse game(String sport, Integer max, Integer taken, SessionStatus status) {
        return new SessionPublicPreviewResponse(7L, sport, "Porto", Instant.parse("2026-12-04T21:00:00Z"),
                max, taken, BigDecimal.TEN, status, null);
    }

    private static void assertCard(byte[] png, String name) throws Exception {
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(png));
        assertNotNull(image);
        assertEquals(ShareImageRenderer.WIDTH, image.getWidth());
        assertEquals(ShareImageRenderer.HEIGHT, image.getHeight());
        String dir = System.getProperty("share.image.dir");
        if (dir != null) Files.write(Path.of(dir, name + ".png"), png);
    }

    @Test
    void drawsGamesInEveryState() throws Exception {
        assertCard(ShareImageRenderer.session(game("Padel", 4, 2, SessionStatus.OPEN)), "padel-open");
        assertCard(ShareImageRenderer.session(game("Futebol", 10, 9, SessionStatus.OPEN)), "futebol-one-left");
        assertCard(ShareImageRenderer.session(game("Ténis de praia", 2, 2, SessionStatus.FULL)), "full");
        assertCard(ShareImageRenderer.session(game("Basquetebol", 30, 3, SessionStatus.OPEN)), "many");
        assertCard(ShareImageRenderer.session(game(null, null, null, SessionStatus.CANCELLED)), "cancelled");
        assertCard(ShareImageRenderer.generic(), "generic");
    }

    @Test
    void spotsTextMatchesTheCard() {
        assertEquals("Faltam 2 jogadores", ShareImageRenderer.pillText(game("Padel", 4, 2, SessionStatus.OPEN)));
        assertEquals("Falta 1 jogador", ShareImageRenderer.pillText(game("Padel", 4, 3, SessionStatus.OPEN)));
        assertEquals("Jogo completo", ShareImageRenderer.pillText(game("Padel", 4, 4, SessionStatus.OPEN)));
        assertEquals("Jogo cancelado", ShareImageRenderer.pillText(game("Padel", 4, 1, SessionStatus.CANCELLED)));
        assertEquals("Jogo terminado", ShareImageRenderer.pillText(game("Padel", 4, 4, SessionStatus.COMPLETED)));
    }
}
