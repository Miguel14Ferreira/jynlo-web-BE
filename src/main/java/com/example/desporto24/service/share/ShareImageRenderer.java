package com.example.desporto24.service.share;

import com.example.desporto24.enumeration.SessionStatus;
import com.example.desporto24.model.dto.session.SessionPublicPreviewResponse;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Draws the 1200x630 link-preview picture WhatsApp, Facebook and others show for a shared game:
 * sport, day and time, city and how many spots are left, in Jynlo's colours.
 *
 * It only draws what {@link SessionPublicPreviewResponse} already exposes to people without an account
 * (no names, no venue, no address). Fonts (Inter, SIL Open Font License) ship in the jar so the picture
 * looks the same on any server, with or without system fonts.
 */
public final class ShareImageRenderer {

    public static final int WIDTH = 1200;
    public static final int HEIGHT = 630;

    private static final ZoneId LISBON = ZoneId.of("Europe/Lisbon");
    private static final DateTimeFormatter WHEN =
            DateTimeFormatter.ofPattern("EEEE, d 'de' MMMM · HH:mm", Locale.forLanguageTag("pt-PT"));

    private static final Color BACKGROUND = new Color(0x08, 0x11, 0x1F);
    private static final Color PANEL = new Color(0x0F, 0x3A, 0x44);
    private static final Color PANEL_LINE = new Color(0x5B, 0x7C, 0x86);
    private static final Color TEAL = new Color(0x2E, 0xE6, 0xC5);
    private static final Color WHITE = new Color(0xF8, 0xFA, 0xFC);
    private static final Color MUTED = new Color(0xA8, 0xB6, 0xC8);
    private static final Color TAKEN = new Color(0x1E, 0x3A, 0x5F);
    private static final Color GREY_PILL = new Color(0x33, 0x41, 0x55);
    private static final Color RED_PILL = new Color(0x7F, 0x1D, 0x1D);

    private static final int MAX_DOTS = 12;
    private static final int TEXT_RIGHT_EDGE = 700;

    private static volatile byte[] generic;

    private ShareImageRenderer() {
    }

    /** The picture for a shared game. */
    public static byte[] session(SessionPublicPreviewResponse preview) {
        BufferedImage image = canvas();
        Graphics2D g = graphics(image);
        try {
            drawWordmark(g);

            String sport = clean(preview.sport());
            Font headline = fit(g, Fonts.display(112f), sport == null ? "Jogo" : sport, TEXT_RIGHT_EDGE - 64);
            g.setFont(headline);
            g.setColor(WHITE);
            g.drawString(sport == null ? "Jogo" : sport, 64, 280);

            int y = 350;
            if (preview.gameDate() != null) {
                String when = capitalize(WHEN.format(preview.gameDate().atZone(LISBON)));
                g.setFont(fit(g, Fonts.semiBold(40f), when, TEXT_RIGHT_EDGE - 64));
                g.setColor(WHITE);
                g.drawString(when, 64, y);
                y += 56;
            }
            String city = clean(preview.city());
            if (city != null) {
                g.setFont(fit(g, Fonts.regular(36f), city, TEXT_RIGHT_EDGE - 64));
                g.setColor(MUTED);
                g.drawString(city, 64, y);
            }

            drawPill(g, pillText(preview), pillColour(preview), 64, 470);

            g.setFont(Fonts.regular(28f));
            g.setColor(MUTED);
            g.drawString("jynlosports.com", 64, 574);

            drawSpots(g, preview);
        } finally {
            g.dispose();
        }
        return png(image);
    }

    /**
     * A profile's preview: photo (or initials), name, @username, up to two sports and, for public
     * profiles only, games played and the best public league position. Built from {@link ProfileCard},
     * which already left out everything a private profile hides.
     */
    public record ProfileCard(String name, String username, BufferedImage photo, java.util.List<String> sports,
                              Long games, Integer position, Integer total, String league, Long mvps) {}

    public static byte[] profile(ProfileCard card) {
        BufferedImage image = canvas();
        Graphics2D g = graphics(image);
        try {
            g.setColor(new Color(0x12, 0x32, 0x3F));
            g.setStroke(new java.awt.BasicStroke(2f));
            g.draw(new Ellipse2D.Double(WIDTH - 360, -160, 520, 520));
            drawWordmark(g);

            boolean stats = card.games() != null && card.games() > 0 || card.position() != null;
            int textRight = stats ? 740 : WIDTH - 64;

            // Photo or initials, with the teal ring.
            int cx = 64, cy = 238, size = 150;
            g.setColor(TEAL);
            g.fill(new Ellipse2D.Double(cx - 5, cy - 5, size + 10, size + 10));
            java.awt.Shape circle = new Ellipse2D.Double(cx, cy, size, size);
            if (card.photo() != null) {
                java.awt.Shape old = g.getClip();
                g.setClip(circle);
                BufferedImage p = card.photo();
                double scale = Math.max(size / (double) p.getWidth(), size / (double) p.getHeight());
                int w = (int) Math.ceil(p.getWidth() * scale), h = (int) Math.ceil(p.getHeight() * scale);
                g.drawImage(p, cx + (size - w) / 2, cy + (size - h) / 2, w, h, null);
                g.setClip(old);
            } else {
                g.setPaint(new java.awt.GradientPaint(cx, cy, new Color(0x1C, 0x6B, 0x73), cx + size, cy + size, PANEL));
                g.fill(circle);
                String initials = initials(card.name());
                g.setFont(Fonts.display(64f));
                g.setColor(WHITE);
                java.awt.FontMetrics fm = g.getFontMetrics();
                g.drawString(initials, cx + (size - fm.stringWidth(initials)) / 2, cy + size / 2 + fm.getAscent() / 2 - 8);
            }

            int tx = cx + size + 36;
            String name = clean(card.name()) == null ? "@" + card.username() : clean(card.name());
            g.setFont(fit(g, Fonts.display(60f), name, textRight - tx));
            g.setColor(WHITE);
            g.drawString(name, tx, 300);
            String handle = "@" + card.username();
            g.setFont(fit(g, Fonts.regular(30f), handle, textRight - tx));
            g.setColor(MUTED);
            g.drawString(handle, tx, 346);
            int px = tx;
            if (card.sports() != null) {
                g.setFont(Fonts.semiBold(24f));
                for (String sport : card.sports()) {
                    String label = clean(sport);
                    if (label == null) continue;
                    int w = g.getFontMetrics().stringWidth(label) + 36;
                    if (px + w > textRight) break;
                    g.setColor(PANEL);
                    g.fill(new java.awt.geom.RoundRectangle2D.Double(px, 372, w, 44, 44, 44));
                    g.setColor(MUTED);
                    g.drawString(label, px + 18, 402);
                    px += w + 12;
                }
            }

            g.setFont(Fonts.semiBold(32f));
            g.setColor(new Color(0x8D, 0xF4, 0xDF));
            g.drawString("Combina um jogo comigo na Jynlo \u2192", 64, 560);

            if (stats) {
                int bx = 798, bw = 338, by = 172;
                if (card.games() != null && card.games() > 0) {
                    statBox(g, bx, by, bw, String.valueOf(card.games()), null,
                            card.games() == 1 ? "jogo na Jynlo" : "jogos na Jynlo", null);
                    by += 152;
                }
                if (card.position() != null) {
                    String mvps = card.mvps() != null && card.mvps() > 0 ? card.mvps() + "\u00d7 MVP" : null;
                    statBox(g, bx, by, bw, card.position() + ".\u00ba",
                            card.total() == null ? null : "/" + card.total(), clean(card.league()), mvps);
                }
            }
        } finally {
            g.dispose();
        }
        return png(image);
    }

    private static void statBox(Graphics2D g, int x, int y, int w, String big, String small, String label, String accent) {
        g.setColor(PANEL);
        g.fill(new java.awt.geom.RoundRectangle2D.Double(x, y, w, 132, 26, 26));
        g.setFont(Fonts.display(56f));
        g.setColor(WHITE);
        g.drawString(big, x + 28, y + 70);
        if (small != null) {
            int bw = g.getFontMetrics().stringWidth(big);
            g.setFont(Fonts.semiBold(28f));
            g.setColor(MUTED);
            g.drawString(small, x + 28 + bw + 12, y + 70);
        }
        String text = label == null ? "" : label;
        g.setFont(Fonts.regular(22f));
        int max = w - 56 - (accent == null ? 0 : g.getFontMetrics().stringWidth(" \u00b7 " + accent));
        while (!text.isEmpty() && g.getFontMetrics().stringWidth(text) > max) text = text.substring(0, text.length() - 1);
        if (label != null && !text.equals(label)) text = text.trim() + "\u2026";
        g.setColor(MUTED);
        g.drawString(text, x + 28, y + 108);
        if (accent != null) {
            int lw = g.getFontMetrics().stringWidth(text.isEmpty() ? "" : text + " \u00b7 ");
            if (!text.isEmpty()) g.drawString(text + " \u00b7 ", x + 28, y + 108);
            g.setColor(new Color(0xF5, 0xA5, 0x24));
            g.drawString(accent, x + 28 + lw, y + 108);
        }
    }

    static String initials(String name) {
        String n = clean(name);
        if (n == null) return "?";
        String[] parts = n.split(" ");
        String first = parts[0].substring(0, 1);
        String last = parts.length > 1 ? parts[parts.length - 1].substring(0, 1) : "";
        return (first + last).toUpperCase(Locale.ROOT);
    }

    /** The picture for anything that cannot be previewed, and the site's default card. */
    public static byte[] generic() {
        byte[] cached = generic;
        if (cached != null) return cached;
        BufferedImage image = canvas();
        Graphics2D g = graphics(image);
        try {
            drawWordmark(g);
            g.setFont(Fonts.display(120f));
            g.setColor(WHITE);
            g.drawString("Join", 64, 300);
            g.drawString("the game", 64, 420);
            FontMetrics metrics = g.getFontMetrics();
            g.setColor(TEAL);
            int dotX = 64 + metrics.stringWidth("the game") + 8;
            g.fill(new Ellipse2D.Double(dotX, 400, 20, 20));

            String tagline = "Encontra onde, quando e com quem jogar.";
            g.setFont(fit(g, Fonts.regular(34f), tagline, TEXT_RIGHT_EDGE - 64));
            g.setColor(MUTED);
            g.drawString(tagline, 64, 492);
            g.setFont(Fonts.regular(28f));
            g.drawString("jynlosports.com", 64, 574);

            panel(g);
            court(g);
            int cy = 500;
            dot(g, 880, cy, true);
            dot(g, 960, cy, true);
            freeDot(g, 1040, cy);
        } finally {
            g.dispose();
        }
        cached = png(image);
        generic = cached;
        return cached;
    }

    static String pillText(SessionPublicPreviewResponse preview) {
        SessionStatus status = preview.status();
        if (status == SessionStatus.CANCELLED) return "Jogo cancelado";
        if (status == SessionStatus.COMPLETED) return "Jogo terminado";
        Integer max = preview.maxParticipants();
        Integer taken = preview.participantCount();
        if (status == SessionStatus.FULL || (max != null && taken != null && taken >= max)) return "Jogo completo";
        if (max != null && taken != null) {
            int free = max - taken;
            return free == 1 ? "Falta 1 jogador" : "Faltam " + free + " jogadores";
        }
        return "Junta-te ao jogo";
    }

    private static Color pillColour(SessionPublicPreviewResponse preview) {
        SessionStatus status = preview.status();
        if (status == SessionStatus.CANCELLED) return RED_PILL;
        String text = pillText(preview);
        return text.startsWith("Falta") || text.startsWith("Junta") ? TEAL : GREY_PILL;
    }

    private static void drawSpots(Graphics2D g, SessionPublicPreviewResponse preview) {
        panel(g);
        Integer max = preview.maxParticipants();
        int taken = Math.max(0, preview.participantCount() == null ? 0 : preview.participantCount());

        g.setFont(Fonts.semiBold(30f));
        g.setColor(MUTED);
        g.drawString("Jogadores", 800, 130);

        String count = max == null ? String.valueOf(taken) : taken + "/" + max;
        g.setFont(Fonts.display(96f));
        g.setColor(WHITE);
        g.drawString(count, 800, 236);

        if (max != null && max > 0) progress(g, Math.min(taken, max), max);
        if (max == null || max < 1 || max > MAX_DOTS) return;
        int perRow = 4;
        int startX = 830;
        int startY = 306;
        for (int i = 0; i < max; i++) {
            int cx = startX + (i % perRow) * 84;
            int cy = startY + (i / perRow) * 76;
            if (i < taken) dot(g, cx, cy, false);
            else freeDot(g, cx, cy);
        }
    }

    private static void panel(Graphics2D g) {
        g.setColor(PANEL);
        g.fill(new RoundRectangle2D.Double(756, 48, 396, 534, 40, 40));
    }

    /** A bar along the bottom of the panel, filled as the game fills up. */
    private static void progress(Graphics2D g, int taken, int max) {
        int x = 800, y = 530, width = 308, height = 14;
        g.setColor(TAKEN);
        g.fill(new RoundRectangle2D.Double(x, y, width, height, height, height));
        if (taken > 0) {
            g.setColor(TEAL);
            g.fill(new RoundRectangle2D.Double(x, y, Math.max(height, width * taken / (double) max), height, height, height));
        }
    }

    /** The outline of a court, as on the site's default card. */
    private static void court(Graphics2D g) {
        g.setColor(PANEL_LINE);
        g.setStroke(new BasicStroke(2f));
        g.draw(new RoundRectangle2D.Double(792, 84, 324, 462, 12, 12));
        g.drawLine(792, 180, 1116, 180);
        g.drawLine(792, 315, 1116, 315);
        g.drawLine(792, 450, 1116, 450);
        g.drawLine(954, 180, 954, 450);
    }

    private static void dot(Graphics2D g, int cx, int cy, boolean outline) {
        g.setColor(TAKEN);
        g.fill(new Ellipse2D.Double(cx - 32, cy - 32, 64, 64));
        if (outline) {
            g.setColor(PANEL_LINE);
            g.setStroke(new BasicStroke(2f));
            g.draw(new Ellipse2D.Double(cx - 32, cy - 32, 64, 64));
        }
        // A simple person: head and shoulders.
        g.setColor(WHITE);
        g.fill(new Ellipse2D.Double(cx - 9, cy - 18, 18, 18));
        g.fill(new RoundRectangle2D.Double(cx - 16, cy + 4, 32, 16, 16, 16));
    }

    private static void freeDot(Graphics2D g, int cx, int cy) {
        g.setColor(TEAL);
        g.setStroke(new BasicStroke(3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 10f, new float[]{7f, 7f}, 0f));
        g.draw(new Ellipse2D.Double(cx - 30, cy - 30, 60, 60));
        g.setStroke(new BasicStroke(4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.drawLine(cx - 10, cy, cx + 10, cy);
        g.drawLine(cx, cy - 10, cx, cy + 10);
    }

    private static void drawPill(Graphics2D g, String text, Color colour, int x, int y) {
        g.setFont(Fonts.semiBold(34f));
        FontMetrics metrics = g.getFontMetrics();
        int width = metrics.stringWidth(text) + 56;
        int height = 64;
        g.setColor(colour);
        g.fill(new RoundRectangle2D.Double(x, y - height / 2.0 - 12, width, height, height, height));
        g.setColor(colour == TEAL ? BACKGROUND : WHITE);
        g.drawString(text, x + 28, y + metrics.getAscent() / 2 - 16);
    }

    private static void drawWordmark(Graphics2D g) {
        g.setFont(Fonts.display(48f));
        g.setColor(WHITE);
        g.drawString("Jynlo", 64, 110);
        int width = g.getFontMetrics().stringWidth("Jynlo");
        g.setColor(TEAL);
        g.fill(new Ellipse2D.Double(64 + width + 4, 100, 10, 10));
    }

    /** Shrinks the font until the text fits the width, never below 60% of its size. */
    private static Font fit(Graphics2D g, Font font, String text, int maxWidth) {
        Font current = font;
        float floor = font.getSize2D() * 0.6f;
        while (g.getFontMetrics(current).stringWidth(text) > maxWidth && current.getSize2D() > floor) {
            current = current.deriveFont(current.getSize2D() - 2f);
        }
        return current;
    }

    private static BufferedImage canvas() {
        BufferedImage image = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(BACKGROUND);
        g.fillRect(0, 0, WIDTH, HEIGHT);
        g.dispose();
        return image;
    }

    private static Graphics2D graphics(BufferedImage image) {
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        return g;
    }

    private static byte[] png(BufferedImage image) {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream(64 * 1024)) {
            ImageIO.write(image, "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String capitalize(String value) {
        return value.isEmpty() ? value : Character.toUpperCase(value.charAt(0)) + value.substring(1);
    }

    private static String clean(String value) {
        if (value == null) return null;
        String trimmed = value.trim().replaceAll("\\s+", " ");
        return trimmed.isEmpty() ? null : trimmed;
    }

    /** Fonts are loaded once; a missing file falls back to the JVM's sans-serif so a picture is still drawn. */
    private static final class Fonts {
        private static final Font DISPLAY = load("InterDisplay-Bold.ttf", Font.BOLD);
        private static final Font SEMI_BOLD = load("Inter-SemiBold.ttf", Font.BOLD);
        private static final Font REGULAR = load("Inter-Regular.ttf", Font.PLAIN);

        static Font display(float size) { return DISPLAY.deriveFont(size); }
        static Font semiBold(float size) { return SEMI_BOLD.deriveFont(size); }
        static Font regular(float size) { return REGULAR.deriveFont(size); }

        private static Font load(String file, int fallbackStyle) {
            try (InputStream in = ShareImageRenderer.class.getResourceAsStream("/share-fonts/" + file)) {
                if (in != null) return Font.createFont(Font.TRUETYPE_FONT, in);
            } catch (Exception ignored) {
                // Fall through to the JVM font.
            }
            return new Font(Font.SANS_SERIF, fallbackStyle, 12);
        }
    }
}
