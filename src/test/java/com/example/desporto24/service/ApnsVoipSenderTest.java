package com.example.desporto24.service;

import org.junit.jupiter.api.Test;

import java.security.KeyPairGenerator;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ApnsVoipSenderTest {
    @Test
    void readsAnAppleP8KeyEvenWhenPastedOnOneLine() throws Exception {
        var generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        byte[] der = generator.generateKeyPair().getPrivate().getEncoded();
        String body = Base64.getEncoder().encodeToString(der);
        String pem = "-----BEGIN PRIVATE KEY-----\n" + body + "\n-----END PRIVATE KEY-----";
        assertNotNull(ApnsVoipSender.privateKey(pem));
        assertNotNull(ApnsVoipSender.privateKey(pem.replace("\n", "\\n")));
    }

    @Test
    void onlyRealLookingPushKitTokensAreUsed() {
        assertTrue(ApnsVoipSender.validToken("a".repeat(64)));
        assertFalse(ApnsVoipSender.validToken("ExponentPushToken[abc]"));
        assertFalse(ApnsVoipSender.validToken(null));
    }

    @Test
    void withoutAKeyNothingIsSent() {
        assertEquals(ApnsVoipSender.Result.DISABLED, new ApnsVoipSender().ring("a".repeat(64), Map.of()));
    }
}
