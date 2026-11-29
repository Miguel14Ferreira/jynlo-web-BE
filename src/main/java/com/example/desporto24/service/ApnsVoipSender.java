package com.example.desporto24.service;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.KeyFactory;
import java.security.interfaces.ECPrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.Map;

/**
 * Rings an iPhone like a phone call: a VoIP push sent straight to Apple, which wakes the
 * app so it shows the native iOS call screen (CallKit). Needs an APNs auth key (.p8) set by
 * the owner in the server environment; without it nothing is sent and the normal call
 * notification is used instead.
 */
@Service
public class ApnsVoipSender {
    public enum Result { SENT, BAD_TOKEN, FAILED, DISABLED }

    @Value("${APNS_KEY_ID:}") private String keyId = "";
    @Value("${APNS_TEAM_ID:}") private String teamId = "";
    @Value("${APNS_AUTH_KEY:}") private String authKey = "";
    @Value("${APNS_BUNDLE_ID:com.jynlo.app}") private String bundleId = "com.jynlo.app";
    @Value("${APNS_SANDBOX:false}") private boolean sandbox;

    private final ObjectMapper json = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_2).connectTimeout(Duration.ofSeconds(4)).build();
    private volatile String cachedJwt;
    private volatile Instant jwtIssuedAt = Instant.EPOCH;

    public boolean configured() {
        return !keyId.isBlank() && !teamId.isBlank() && !authKey.isBlank();
    }

    static boolean validToken(String token) {
        return token != null && token.matches("[0-9a-fA-F]{64,200}");
    }

    public Result ring(String deviceToken, Map<String, Object> payload) {
        if (!configured()) return Result.DISABLED;
        if (!validToken(deviceToken)) return Result.BAD_TOKEN;
        try {
            String host = sandbox ? "https://api.sandbox.push.apple.com" : "https://api.push.apple.com";
            HttpRequest request = HttpRequest.newBuilder(URI.create(host + "/3/device/" + deviceToken))
                    .timeout(Duration.ofSeconds(6))
                    .header("authorization", "bearer " + jwt())
                    .header("apns-topic", bundleId + ".voip")
                    .header("apns-push-type", "voip")
                    .header("apns-priority", "10")
                    .header("apns-expiration", String.valueOf(Instant.now().plusSeconds(45).getEpochSecond()))
                    .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(payload)))
                    .build();
            int status = http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
            if (status == 200) return Result.SENT;
            return status == 400 || status == 410 ? Result.BAD_TOKEN : Result.FAILED;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Result.FAILED;
        } catch (Exception e) {
            return Result.FAILED;
        }
    }

    /** Apple accepts a provider token for up to an hour; refresh every 50 minutes. */
    private synchronized String jwt() throws Exception {
        Instant now = Instant.now();
        if (cachedJwt != null && now.isBefore(jwtIssuedAt.plusSeconds(50 * 60))) return cachedJwt;
        cachedJwt = JWT.create().withKeyId(keyId.trim()).withIssuer(teamId.trim()).withIssuedAt(Date.from(now))
                .sign(Algorithm.ECDSA256(null, privateKey(authKey)));
        jwtIssuedAt = now;
        return cachedJwt;
    }

    static ECPrivateKey privateKey(String pem) throws Exception {
        String base64 = pem.replace("\\n", "\n")
                .replaceAll("-----(BEGIN|END) PRIVATE KEY-----", "").replaceAll("\\s", "");
        byte[] der = Base64.getDecoder().decode(base64);
        return (ECPrivateKey) KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(der));
    }
}
