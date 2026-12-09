package com.won.payday.global.security;

import static org.junit.jupiter.api.Assertions.*;
import com.won.payday.member.dto.LoginData;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class BrowserSessionTest {
    @Test
    void optInDoesNotExposeTokenAndUsesSessionCookie() {
        var req = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        req.addHeader("X-Payday-Browser", "1");
        req.addHeader("Sec-Fetch-Site", "same-origin");
        var res = new MockHttpServletResponse();
        var original = new LoginData("test-token", "Bearer", 3600, new LoginData.User("user_1", "test"));
        var result = BrowserSession.login(original, req, res);
        assertNull(result.accessToken());
        assertEquals("Cookie", result.tokenType());
        assertEquals(3600, result.expiresIn());
        String header = res.getHeader("Set-Cookie");
        assertNotNull(header);
        assertTrue(header.startsWith("__Host-payday-session=test-token"));
        assertTrue(header.contains("HttpOnly"));
        assertTrue(header.contains("Secure"));
        assertTrue(header.contains("SameSite=Strict"));
        assertFalse(header.contains("Max-Age"));
    }

    @Test
    void demoCookiePersistsOnlyForRemainingSessionLifetime() {
        var req = new MockHttpServletRequest("POST", "/api/v1/auth/demo-invite/exchange");
        req.addHeader("X-Payday-Browser", "1");
        req.addHeader("Sec-Fetch-Site", "same-origin");
        var res = new MockHttpServletResponse();
        var result = BrowserSession.loginDemo(
                new LoginData("test-token", "Bearer", 120, new LoginData.User("user_1", "test")), req, res);
        assertNull(result.accessToken());
        assertEquals("Cookie", result.tokenType());
        String header = res.getHeader("Set-Cookie");
        assertNotNull(header);
        assertTrue(header.contains("Max-Age=120"));
        assertTrue(header.contains("HttpOnly") && header.contains("Secure") && header.contains("SameSite=Strict"));
    }

    @Test
    void rejectsCrossSiteAndMissingIntent() {
        var req = new MockHttpServletRequest("POST", "/api/v1/auth/logout");
        assertFalse(BrowserSession.browserIntent(req));
        req.addHeader("X-Payday-Browser", "1");
        req.addHeader("Sec-Fetch-Site", "cross-site");
        assertFalse(BrowserSession.browserIntent(req));
    }

    @Test
    void legacyResponseAndCookieDeletion() {
        var req = new MockHttpServletRequest();
        var res = new MockHttpServletResponse();
        var original = new LoginData("test-token", "Bearer", 3600, new LoginData.User("user_1", "test"));
        assertSame(original, BrowserSession.login(original, req, res));
        assertNull(res.getHeader("Set-Cookie"));
        BrowserSession.clear(res);
        assertTrue(res.getHeader("Set-Cookie").contains("Max-Age=0"));
    }
}
