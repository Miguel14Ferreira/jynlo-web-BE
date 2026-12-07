package com.example.desporto24.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;

/**
 * Personal payment link of a guest (no account): "{guestId}.{signature}". The organiser sends it to the guest,
 * who can then see how to pay and pay on any phone. It proves only "this is guest N of game S" and gives no other
 * access. Signed with the server key, so nothing is stored and it cannot be guessed or moved to another game.
 */
@Component
public class GuestPayTokens {
    private final byte[] key;

    public GuestPayTokens(@Value("${desporto.app.jwtSecret}") String secret) {
        this.key = ("guest-pay|" + secret).getBytes(StandardCharsets.UTF_8);
    }

    public String issue(long sessionId, long guestId) {
        return guestId + "." + sign(sessionId, guestId);
    }

    /** The guest id when the token is valid for this game, otherwise null. */
    public Long verify(long sessionId, String token) {
        if (token == null || !token.matches("[1-9][0-9]{0,18}\\.[A-Za-z0-9_-]{43}")) return null;
        int dot = token.indexOf('.');
        long guestId;
        try { guestId = Long.parseLong(token.substring(0, dot)); } catch (NumberFormatException e) { return null; }
        byte[] expected = sign(sessionId, guestId).getBytes(StandardCharsets.US_ASCII);
        byte[] given = token.substring(dot + 1).getBytes(StandardCharsets.US_ASCII);
        return MessageDigest.isEqual(expected, given) ? guestId : null;
    }

    private String sign(long sessionId, long guestId) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            byte[] out = mac.doFinal(("guest-pay:" + sessionId + ":" + guestId).getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(out);
        } catch (Exception e) {
            throw new IllegalStateException("Guest payment link unavailable", e);
        }
    }
}
