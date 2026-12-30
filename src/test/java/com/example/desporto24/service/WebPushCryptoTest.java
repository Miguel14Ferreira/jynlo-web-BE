package com.example.desporto24.service;

import org.junit.jupiter.api.Test;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class WebPushCryptoTest {
    private static KeyPair pair() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        return g.generateKeyPair();
    }

    /** Decrypts like a browser does (RFC 8291), so the message really reaches the person. */
    @Test
    void browserCanDecryptTheMessage() throws Exception {
        KeyPair browser = pair();
        byte[] browserPublic = WebPushCrypto.raw((ECPublicKey) browser.getPublic());
        byte[] auth = new byte[16];
        Arrays.fill(auth, (byte) 7);
        byte[] message = "{\"title\":\"Nova mensagem 📞\"}".getBytes(StandardCharsets.UTF_8);

        byte[] wire = WebPushCrypto.encrypt(message, browserPublic, auth);

        byte[] salt = Arrays.copyOfRange(wire, 0, 16);
        assertEquals(4096, ((wire[16] & 0xff) << 24) | ((wire[17] & 0xff) << 16) | ((wire[18] & 0xff) << 8) | (wire[19] & 0xff));
        assertEquals(65, wire[20]);
        byte[] serverPublic = Arrays.copyOfRange(wire, 21, 86);
        KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
        agreement.init(browser.getPrivate());
        agreement.doPhase(WebPushCrypto.publicKey(serverPublic), true);
        byte[] info = new byte[14 + 65 + 65];
        System.arraycopy("WebPush: info\0".getBytes(StandardCharsets.US_ASCII), 0, info, 0, 14);
        System.arraycopy(browserPublic, 0, info, 14, 65);
        System.arraycopy(serverPublic, 0, info, 79, 65);
        byte[] ikm = WebPushCrypto.hkdf(auth, agreement.generateSecret(), info, 32);
        byte[] cek = WebPushCrypto.hkdf(salt, ikm, "Content-Encoding: aes128gcm\0".getBytes(StandardCharsets.US_ASCII), 16);
        byte[] nonce = WebPushCrypto.hkdf(salt, ikm, "Content-Encoding: nonce\0".getBytes(StandardCharsets.US_ASCII), 12);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(cek, "AES"), new GCMParameterSpec(128, nonce));
        byte[] plain = cipher.doFinal(Arrays.copyOfRange(wire, 86, wire.length));

        assertEquals(2, plain[plain.length - 1], "last-record delimiter");
        assertArrayEquals(message, Arrays.copyOf(plain, plain.length - 1));
    }

    @Test
    void vapidTokenIsSignedForThePushServiceOrigin() throws Exception {
        KeyPair vapid = pair();
        String header = WebPushCrypto.vapidAuthorization("https://fcm.googleapis.com/fcm/send/abc", "mailto:suporte@jynlosports.com",
                (ECPublicKey) vapid.getPublic(), (ECPrivateKey) vapid.getPrivate(), 1_000);
        assertTrue(header.startsWith("vapid t="));
        String token = header.substring(8, header.indexOf(", k="));
        String[] parts = token.split("\\.");
        String claims = new String(WebPushCrypto.b64(parts[1]), StandardCharsets.UTF_8);
        assertTrue(claims.contains("\"aud\":\"https://fcm.googleapis.com\""));
        assertTrue(claims.contains("\"exp\":" + (1_000 + 12 * 3600)));
        Signature verifier = Signature.getInstance("SHA256withECDSAinP1363Format");
        verifier.initVerify(vapid.getPublic());
        verifier.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
        assertTrue(verifier.verify(WebPushCrypto.b64(parts[2])));
        assertEquals(WebPushCrypto.b64(WebPushCrypto.raw((ECPublicKey) vapid.getPublic())), header.substring(header.indexOf(", k=") + 4));
    }

    @Test
    void mixedUpKeysAreDetected() throws Exception {
        KeyPair a = pair(), b = pair();
        assertTrue(WebPushCrypto.matches((ECPublicKey) a.getPublic(), (ECPrivateKey) a.getPrivate()));
        assertFalse(WebPushCrypto.matches((ECPublicKey) a.getPublic(), (ECPrivateKey) b.getPrivate()));
    }
}
