package com.example.desporto24.filter;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.*;

class PublicWriteRateLimitFilterTest {

    private MockHttpServletResponse post(PublicWriteRateLimitFilter filter, String uri, String ip) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", uri);
        request.addHeader("CF-Connecting-IP", ip);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }

    @Test
    void blocksMassSignUpFromOneAddressButNotOthers() throws Exception {
        PublicWriteRateLimitFilter filter = new PublicWriteRateLimitFilter();
        for (int i = 0; i < 10; i++) {
            assertEquals(200, post(filter, "/api/auth/register", "1.1.1.1").getStatus());
        }
        assertEquals(429, post(filter, "/api/auth/register/mobile", "1.1.1.1").getStatus());
        assertEquals(200, post(filter, "/api/auth/register", "2.2.2.2").getStatus());
    }

    @Test
    void limitsGuestJoinsPerAddress() throws Exception {
        PublicWriteRateLimitFilter filter = new PublicWriteRateLimitFilter();
        for (int i = 0; i < 40; i++) {
            assertEquals(200, post(filter, "/api/sessions/" + i + "/guest-requests", "3.3.3.3").getStatus());
        }
        assertEquals(429, post(filter, "/api/sessions/9/guest-requests", "3.3.3.3").getStatus());
        // Polling the roster is a different, much larger budget.
        assertEquals(200, post(filter, "/api/sessions/9/guest-roster", "3.3.3.3").getStatus());
    }

    @Test
    void ignoresReadsAndPrivateEndpoints() throws Exception {
        PublicWriteRateLimitFilter filter = new PublicWriteRateLimitFilter();
        assertNull(PublicWriteRateLimitFilter.match("/api/sessions/5/join"));
        MockHttpServletRequest get = new MockHttpServletRequest("GET", "/api/auth/register");
        assertTrue(filter.shouldNotFilter(get));
    }

    @Test
    void registerRuleWinsOverLoginForSocialSignUp() {
        assertEquals("register", PublicWriteRateLimitFilter.match("/api/auth/google/register").bucket());
        assertEquals("login", PublicWriteRateLimitFilter.match("/api/auth/google/login").bucket());
    }
}
