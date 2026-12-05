package com.example.desporto24.service;

import com.example.desporto24.model.Chat;
import java.util.Locale;

/**
 * Only produces human-readable, non-sensitive previews. Never changes the
 * stored chat text, attachment metadata or the authorization of a download.
 */
public final class ChatMessagePreview {
    private ChatMessagePreview() {}

    public static String forText(String text) {
        if (text != null && text.startsWith("[JYNLO:GIPHY:1]")) return "🎞️ GIF";
        if (isSticker(text)) return "🏷️ Sticker";
        if (SessionCallUp.isCallUp(text)) return "📣 Convocatória";
        if (ChatPoll.isPoll(text)) return ChatPoll.preview(text);
        return text;
    }

    /** Chat stickers are sent as "[JYNLO:STICKER:1]" followed by a short id from the built-in pack. */
    public static final String STICKER_MARKER = "[JYNLO:STICKER:1]";
    public static boolean isSticker(String text) {
        return text != null && text.startsWith(STICKER_MARKER)
                && text.substring(STICKER_MARKER.length()).matches("[a-z0-9-]{1,32}");
    }

    public static String forMessage(Chat message) {
        if (message == null) return null;
        String mime = message.getAttachmentMimeType();
        // Use server-validated MIME, not the user-supplied attachment name.
        if (message.getAttachmentKey() != null && mime != null) {
            String normalized = mime.toLowerCase(Locale.ROOT);
            if ("image/gif".equals(normalized)) return "🎞️ GIF";
            if (normalized.startsWith("image/")) return "🖼️ Fotografia";
            // App voice notes are AAC in MPEG-4 (audio/mp4); the website records WebM/Ogg Opus.
            if ("audio/webm".equals(normalized) || "audio/ogg".equals(normalized) || "audio/mp4".equals(normalized)) {
                return "🎤 Mensagem de voz";
            }
            if ("application/pdf".equals(normalized) || normalized.startsWith("application/vnd.openxmlformats-officedocument.")
                    || "text/plain".equals(normalized) || "text/csv".equals(normalized)) return "📄 Documento";
            return "📎 Anexo";
        }
        return forText(message.getText());
    }
}
