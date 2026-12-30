package com.example.desporto24.service;

import com.example.desporto24.model.WebPushSubscription;
import com.example.desporto24.repository.WebPushSubscriptionRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class WebPushServiceTest {
    private final WebPushSubscriptionRepository repo = mock(WebPushSubscriptionRepository.class);

    private static KeyPair pair() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        return g.generateKeyPair();
    }
    private static String pub(KeyPair p) { return WebPushCrypto.b64(WebPushCrypto.raw((ECPublicKey) p.getPublic())); }
    private static String priv(KeyPair p) {
        byte[] s = ((ECPrivateKey) p.getPrivate()).getS().toByteArray();
        byte[] out = new byte[32];
        int start = Math.max(0, s.length - 32);
        System.arraycopy(s, start, out, 32 - (s.length - start), s.length - start);
        return WebPushCrypto.b64(out);
    }
    private WebPushService service() throws Exception {
        KeyPair vapid = pair();
        return new WebPushService(repo, new ObjectMapper(), pub(vapid), priv(vapid), "mailto:suporte@jynlosports.com");
    }

    @Test
    void offWithoutKeysOrWithMixedUpKeys() throws Exception {
        assertFalse(new WebPushService(repo, new ObjectMapper(), "", "", "mailto:a@b.pt").enabled());
        assertFalse(new WebPushService(repo, new ObjectMapper(), pub(pair()), priv(pair()), "mailto:a@b.pt").enabled());
        assertFalse(new WebPushService(repo, new ObjectMapper(), "nonsense", "x", "mailto:a@b.pt").enabled());
        WebPushService on = service();
        assertTrue(on.enabled());
        assertNotNull(on.publicKey());
    }

    @Test
    void onlyRealBrowserPushServicesAreAccepted() {
        assertTrue(WebPushService.allowedEndpoint("https://fcm.googleapis.com/fcm/send/abc"));
        assertTrue(WebPushService.allowedEndpoint("https://updates.push.services.mozilla.com/wpush/v2/x"));
        assertTrue(WebPushService.allowedEndpoint("https://web.push.apple.com/QK1"));
        assertTrue(WebPushService.allowedEndpoint("https://wns2-db5p.notify.windows.com/w/?token=x"));
        assertFalse(WebPushService.allowedEndpoint("http://fcm.googleapis.com/x"));
        assertFalse(WebPushService.allowedEndpoint("https://evil.example/fcm.googleapis.com"));
        assertFalse(WebPushService.allowedEndpoint("https://push.apple.com.evil.example/x"));
        assertFalse(WebPushService.allowedEndpoint("https://fcm.googleapis.com:8443/x"));
        assertFalse(WebPushService.allowedEndpoint("https://user@fcm.googleapis.com/x"));
        assertFalse(WebPushService.allowedEndpoint(null));
    }

    @Test
    void subscribeSavesAValidBrowserForTheSignedInAccount() throws Exception {
        WebPushService s = service();
        when(repo.findByEndpoint(any())).thenReturn(Optional.empty());
        String auth = WebPushCrypto.b64(new byte[16]);
        assertTrue(s.subscribe("Ana", new WebPushService.Subscription("https://fcm.googleapis.com/fcm/send/1", pub(pair()), auth, "en-GB")));
        ArgumentCaptor<WebPushSubscription> saved = ArgumentCaptor.forClass(WebPushSubscription.class);
        verify(repo).save(saved.capture());
        assertEquals("ana", saved.getValue().getUsername());
        assertEquals("en", saved.getValue().getLanguage());

        assertFalse(s.subscribe("ana", new WebPushService.Subscription("https://evil.example/x", pub(pair()), auth, "pt")));
        assertFalse(s.subscribe("ana", new WebPushService.Subscription("https://fcm.googleapis.com/x", "bad", auth, "pt")));
        assertFalse(s.subscribe("ana", new WebPushService.Subscription("https://fcm.googleapis.com/x", pub(pair()), WebPushCrypto.b64(new byte[8]), "pt")));
        verify(repo, times(1)).save(any());
    }

    @Test
    void someoneElseCannotRemoveYourBrowser() throws Exception {
        WebPushService s = service();
        WebPushSubscription row = new WebPushSubscription();
        row.setUsername("ana");
        when(repo.findByEndpoint("https://fcm.googleapis.com/1")).thenReturn(Optional.of(row));
        s.unsubscribe("rui", "https://fcm.googleapis.com/1");
        verify(repo, never()).delete(any());
        s.unsubscribe("Ana", "https://fcm.googleapis.com/1");
        verify(repo).delete(row);
    }

    @Test
    @SuppressWarnings("unchecked")
    void sendsTheAlertInEachBrowsersLanguageAndOpensTheRightPage() throws Exception {
        WebPushService s = spy(service());
        WebPushSubscription en = new WebPushSubscription();
        en.setUsername("ana"); en.setEndpoint("https://fcm.googleapis.com/1"); en.setLanguage("en");
        WebPushSubscription stranger = new WebPushSubscription();
        stranger.setUsername("rui"); stranger.setEndpoint("https://fcm.googleapis.com/2");
        when(repo.findTop10ByUsernameOrderByUpdatedAtDesc("ana")).thenReturn(List.of(en, stranger));
        doNothing().when(s).deliver(any(), any(), any());

        s.send("ana", 5L, "CALL_INCOMING", null, null, "rui");
        ArgumentCaptor<Map<String, Object>> payload = ArgumentCaptor.forClass(Map.class);
        verify(s, times(1)).deliver(eq(en), payload.capture(), eq("CALL_INCOMING"));
        assertEquals("📞 rui is calling you", payload.getValue().get("title"));
        assertEquals("/menu/messages", payload.getValue().get("url"));
        assertEquals(true, payload.getValue().get("call"));

        s.send("ana", 6L, "CHAT_MESSAGE", new String[]{"Rui", "Bora jogar?"}, "direct:rui", "rui");
        verify(s, times(1)).deliver(eq(en), payload.capture(), eq("CHAT_MESSAGE"));
        assertEquals("Bora jogar?", payload.getValue().get("body"));
        assertEquals("direct:rui", payload.getValue().get("tag"));
        assertEquals("/menu/notifications", WebPushService.urlFor("SESSION_UPDATED"));
    }

    @Test
    void nothingIsSentWhileOff() {
        WebPushService off = new WebPushService(repo, new ObjectMapper(), "", "", "mailto:a@b.pt");
        off.send("ana", 1L, "CHAT_MESSAGE", null, null, null);
        assertFalse(off.subscribe("ana", new WebPushService.Subscription("https://fcm.googleapis.com/1", "x", "y", "pt")));
        verifyNoInteractions(repo);
    }

    /** A database that only knows the one keys row. */
    static class KeysTable extends org.springframework.jdbc.core.JdbcTemplate {
        String[] row;
        int inserts;
        @Override public int update(String sql, Object... args) {
            if (!sql.startsWith("INSERT INTO desporto24.web_push_vapid")) throw new IllegalStateException(sql);
            inserts++;
            if (row == null) row = new String[]{(String) args[0], (String) args[1]};
            return 1;
        }
        @Override @SuppressWarnings("unchecked")
        public <T> List<T> query(String sql, org.springframework.jdbc.core.RowMapper<T> mapper) {
            return row == null ? List.of() : (List<T>) List.<String[]>of(row);
        }
    }

    @Test
    void withoutConfiguredKeysTheServerCreatesItsOwnPairOnceAndKeepsIt() {
        KeysTable db = new KeysTable();
        WebPushService first = new WebPushService(repo, new ObjectMapper(), db, "", "", "mailto:suporte@jynlosports.com");
        first.onReady();
        assertTrue(first.enabled());
        assertEquals(db.row[0], first.publicKey());
        assertEquals(1, db.inserts);

        // Next start (or a second server): same keys, nothing new created.
        WebPushService second = new WebPushService(repo, new ObjectMapper(), db, "", "", "mailto:suporte@jynlosports.com");
        second.onReady();
        assertEquals(first.publicKey(), second.publicKey());
        assertEquals(1, db.inserts);
    }

    @Test
    @SuppressWarnings("unchecked")
    void databaseNotReadyMeansOffForNowAndRetriedLater() {
        org.springframework.jdbc.core.JdbcTemplate jdbc = mock(org.springframework.jdbc.core.JdbcTemplate.class);
        when(jdbc.query(anyString(), any(org.springframework.jdbc.core.RowMapper.class)))
                .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("down"));
        WebPushService s = new WebPushService(repo, new ObjectMapper(), jdbc, "", "", "mailto:a@b.pt");
        s.onReady();
        assertFalse(s.enabled());
        verify(jdbc, atLeast(2)).query(anyString(), any(org.springframework.jdbc.core.RowMapper.class));
    }
}
