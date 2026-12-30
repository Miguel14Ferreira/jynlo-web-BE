package com.example.desporto24.service;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigInteger;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPrivateKeySpec;
import java.security.spec.ECPublicKeySpec;
import java.util.Arrays;
import java.util.Base64;

/**
 * Browser notifications (Web Push) with only the JDK: the message is encrypted for the browser
 * (RFC 8291, aes128gcm) and the request is signed with the site's VAPID key (RFC 8292).
 * The push service (Google, Mozilla, Apple, Microsoft) only ever sees ciphertext.
 */
public final class WebPushCrypto {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final ECParameterSpec P256;
    static {
        try {
            AlgorithmParameters params = AlgorithmParameters.getInstance("EC");
            params.init(new ECGenParameterSpec("secp256r1"));
            P256 = params.getParameterSpec(ECParameterSpec.class);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private WebPushCrypto() {}

    public static byte[] b64(String value) {
        String clean = value == null ? "" : value.trim().replace('+', '-').replace('/', '_').replace("=", "");
        return Base64.getUrlDecoder().decode(clean);
    }

    public static String b64(byte[] value) {
        return B64.encodeToString(value);
    }

    /** 65-byte uncompressed point (0x04 || X || Y), as browsers and web-push tools give it. */
    public static ECPublicKey publicKey(byte[] raw) throws GeneralSecurityException {
        if (raw == null || raw.length != 65 || raw[0] != 4) throw new GeneralSecurityException("bad P-256 public key");
        ECPoint point = new ECPoint(new BigInteger(1, Arrays.copyOfRange(raw, 1, 33)),
                new BigInteger(1, Arrays.copyOfRange(raw, 33, 65)));
        return (ECPublicKey) KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(point, P256));
    }

    /** 32-byte private scalar, as `web-push generate-vapid-keys` gives it. */
    public static ECPrivateKey privateKey(byte[] raw) throws GeneralSecurityException {
        if (raw == null || raw.length != 32) throw new GeneralSecurityException("bad P-256 private key");
        return (ECPrivateKey) KeyFactory.getInstance("EC")
                .generatePrivate(new ECPrivateKeySpec(new BigInteger(1, raw), P256));
    }

    public static byte[] raw(ECPublicKey key) {
        byte[] out = new byte[65];
        out[0] = 4;
        copy32(key.getW().getAffineX(), out, 1);
        copy32(key.getW().getAffineY(), out, 33);
        return out;
    }

    /** True when the private key really belongs to the public one (a pasted pair that got mixed up fails here). */
    public static boolean matches(ECPublicKey publicKey, ECPrivateKey privateKey) {
        try {
            byte[] probe = "jynlo".getBytes(StandardCharsets.UTF_8);
            Signature signer = Signature.getInstance("SHA256withECDSAinP1363Format");
            signer.initSign(privateKey);
            signer.update(probe);
            byte[] signature = signer.sign();
            Signature verifier = Signature.getInstance("SHA256withECDSAinP1363Format");
            verifier.initVerify(publicKey);
            verifier.update(probe);
            return verifier.verify(signature);
        } catch (GeneralSecurityException e) {
            return false;
        }
    }

    /** Encrypts one message for one browser subscription (single record, RFC 8188 aes128gcm). */
    public static byte[] encrypt(byte[] plaintext, byte[] browserKey, byte[] authSecret) throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(P256, RANDOM);
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        return encrypt(plaintext, browserKey, authSecret, generator.generateKeyPair(), salt);
    }

    static byte[] encrypt(byte[] plaintext, byte[] browserKey, byte[] authSecret, KeyPair server, byte[] salt)
            throws GeneralSecurityException {
        if (authSecret == null || authSecret.length != 16) throw new GeneralSecurityException("bad auth secret");
        if (plaintext.length > 3800) throw new GeneralSecurityException("message too long");
        ECPublicKey browser = publicKey(browserKey);
        byte[] serverPublic = raw((ECPublicKey) server.getPublic());

        KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
        agreement.init(server.getPrivate());
        agreement.doPhase(browser, true);
        byte[] ecdh = agreement.generateSecret();

        byte[] keyInfo = concat("WebPush: info".getBytes(StandardCharsets.US_ASCII), new byte[]{0}, browserKey, serverPublic);
        byte[] ikm = hkdf(authSecret, ecdh, keyInfo, 32);
        byte[] cek = hkdf(salt, ikm, concat("Content-Encoding: aes128gcm".getBytes(StandardCharsets.US_ASCII), new byte[]{0}), 16);
        byte[] nonce = hkdf(salt, ikm, concat("Content-Encoding: nonce".getBytes(StandardCharsets.US_ASCII), new byte[]{0}), 12);

        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(cek, "AES"), new GCMParameterSpec(128, nonce));
        byte[] ciphertext = cipher.doFinal(concat(plaintext, new byte[]{2})); // 0x02: last (and only) record

        ByteBuffer out = ByteBuffer.allocate(16 + 4 + 1 + serverPublic.length + ciphertext.length);
        out.put(salt).putInt(4096).put((byte) serverPublic.length).put(serverPublic).put(ciphertext);
        return out.array();
    }

    /** VAPID header value: `vapid t=<signed JWT>, k=<public key>`. */
    public static String vapidAuthorization(String endpoint, String subject, ECPublicKey publicKey, ECPrivateKey privateKey,
                                            long nowEpochSeconds) throws GeneralSecurityException {
        URI uri = URI.create(endpoint);
        String audience = uri.getScheme() + "://" + uri.getHost() + (uri.getPort() > 0 ? ":" + uri.getPort() : "");
        String header = b64("{\"typ\":\"JWT\",\"alg\":\"ES256\"}".getBytes(StandardCharsets.UTF_8));
        String claims = b64(("{\"aud\":\"" + audience + "\",\"exp\":" + (nowEpochSeconds + 12 * 3600)
                + ",\"sub\":\"" + subject.replace("\"", "") + "\"}").getBytes(StandardCharsets.UTF_8));
        Signature signer = Signature.getInstance("SHA256withECDSAinP1363Format");
        signer.initSign(privateKey);
        signer.update((header + "." + claims).getBytes(StandardCharsets.US_ASCII));
        String token = header + "." + claims + "." + b64(signer.sign());
        return "vapid t=" + token + ", k=" + b64(raw(publicKey));
    }

    /** HKDF-SHA256 with a single expand block (outputs up to 32 bytes). */
    static byte[] hkdf(byte[] salt, byte[] ikm, byte[] info, int length) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(salt, "HmacSHA256"));
        byte[] prk = mac.doFinal(ikm);
        mac.init(new SecretKeySpec(prk, "HmacSHA256"));
        mac.update(info);
        mac.update((byte) 1);
        return Arrays.copyOf(mac.doFinal(), length);
    }

    private static void copy32(BigInteger value, byte[] out, int offset) {
        byte[] bytes = value.toByteArray();
        int start = Math.max(0, bytes.length - 32);
        int len = bytes.length - start;
        System.arraycopy(bytes, start, out, offset + 32 - len, len);
    }

    private static byte[] concat(byte[]... parts) {
        int length = 0;
        for (byte[] part : parts) length += part.length;
        byte[] out = new byte[length];
        int at = 0;
        for (byte[] part : parts) { System.arraycopy(part, 0, out, at, part.length); at += part.length; }
        return out;
    }
}
