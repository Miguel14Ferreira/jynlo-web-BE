package com.example.desporto24.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReactionEmojiTest {
    @Test
    void acceptsAnySingleEmojiLikeWhatsapp() {
        for (String e : new String[]{"👍", "❤️", "😂", "🖕🏻", "🇵🇹", "👨‍👩‍👧", "🏳️‍🌈", "🙏🏽", "⚽", "1️⃣"}) {
            assertTrue(ReactionEmoji.isValid(e), e);
        }
    }

    @Test
    void rejectsTextSeveralEmojisAndEmpty() {
        for (String e : new String[]{null, "", "a", "ok", "1", "👍👍", "👍 ", " 👍", "<b>", "😂a"}) {
            assertFalse(ReactionEmoji.isValid(e), String.valueOf(e));
        }
    }
}
