package com.example.desporto24.util;

import java.util.regex.Pattern;

/**
 * A chat reaction is exactly one emoji, like WhatsApp: any emoji (with skin tone,
 * flags or ZWJ sequences), but never text, digits or several emojis.
 */
public final class ReactionEmoji {
    /** Matches the reaction column (varchar 16). */
    public static final int MAX_CHARS = 16;
    private static final Pattern ONE_GRAPHEME = Pattern.compile("\\X");

    private ReactionEmoji() {}

    public static boolean isValid(String value) {
        if (value == null || value.isEmpty() || value.length() > MAX_CHARS) return false;
        if (!ONE_GRAPHEME.matcher(value).matches()) return false;
        int first = value.codePointAt(0);
        boolean flag = first >= 0x1F1E6 && first <= 0x1F1FF;
        boolean keycap = (first >= '0' && first <= '9' || first == '#' || first == '*')
                && value.endsWith("\u20E3") && value.length() <= 3;
        if (keycap) return true;
        if (!flag && !Character.isExtendedPictographic(first)) return false;
        return value.codePoints().allMatch(ReactionEmoji::allowedPart);
    }

    private static boolean allowedPart(int cp) {
        return Character.isExtendedPictographic(cp)
                || Character.isEmojiModifier(cp)
                || (cp >= 0x1F1E6 && cp <= 0x1F1FF) // regional indicators (flags)
                || cp == 0x200D || cp == 0xFE0F || cp == 0x20E3
                || (cp >= 0xE0020 && cp <= 0xE007F); // tag sequences (sub-region flags)
    }
}
