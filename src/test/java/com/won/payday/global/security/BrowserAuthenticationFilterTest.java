package com.won.payday.global.security;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.won.payday.member.domain.PaydayUser;
import com.won.payday.member.repository.PaydayUserRepository;
import jakarta.servlet.http.Cookie;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

/** 실제 JWT 검증과 요청 인증 경계의 합성 회귀. DB/외부 모델/실제 비밀값을 사용하지 않는다. */
class BrowserAuthenticationFilterTest {
    private static final Instant NOW = Instant.parse("2026-12-07T00:00:00Z");
    private static final String HASH = "$2a$12$" + "a".repeat(53);
    private static final String CHANGED_HASH = "$2a$12$" + "b".repeat(53);
    private static final String CUSTOMER_PATH = "/api/v1/notifications/heartbeat";
    private final String secret = randomToken();
    private final String bankKey = randomToken();
    private final String depositKey = randomToken();
    private final JwtTokenService tokens = at(NOW);
    private final PaydayUserRepository users = mock(PaydayUserRepository.class);

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("쿠키의 서명된 고객만 인증하고 동일 출처 변경 요청 및 기존 메타데이터 미지원 환경을 허용한다")
    void cookieUsesVerifiedCustomer() throws Exception {
        allowCustomer(1L, HASH);
        String token = tokens.issue(1L, HASH);
        var read = cookieRequest("GET", "/api/v1/auth/session", token);
        read.addParameter("userId", "2");
        assertCustomer(read, tokens, 1L);
        var write = cookieRequest("POST", CUSTOMER_PATH, token);
        write.addHeader(BrowserSession.INTENT, "1");
        write.addHeader("Sec-Fetch-Site", "same-origin");
        assertCustomer(write, tokens, 1L);
        var noMetadata = cookieRequest("POST", CUSTOMER_PATH, token);
        noMetadata.addHeader(BrowserSession.INTENT, "1");
        assertCustomer(noMetadata, tokens, 1L);
        verify(users, never()).findById(2L);
    }

    @Test
    @DisplayName("쿠키 변경 요청에서 누락·오류·중복 의도 헤더와 타 출처 메타데이터를 거절한다")
    void cookieWritesRejectAmbiguousOrCrossSiteIntent() throws Exception {
        String token = tokens.issue(1L, HASH);
        assertRejected(cookieRequest("POST", CUSTOMER_PATH, token), tokens, 403);
        for (String site : List.of("cross-site", "same-site", "none", "same-origin, cross-site", "")) {
            var req = cookieRequest("POST", CUSTOMER_PATH, token);
            req.addHeader(BrowserSession.INTENT, "1");
            req.addHeader("Sec-Fetch-Site", site);
            assertRejected(req, tokens, 403);
        }
        for (String intent : List.of("0", "1, 1", " 1", "")) {
            var req = cookieRequest("PUT", "/api/v1/settings/payroll", token);
            req.addHeader(BrowserSession.INTENT, intent);
            assertRejected(req, tokens, 403);
        }
        var duplicateIntent = cookieRequest("DELETE", "/api/v1/push/subscriptions/test", token);
        duplicateIntent.addHeader(BrowserSession.INTENT, "1");
        duplicateIntent.addHeader(BrowserSession.INTENT, "1");
        assertRejected(duplicateIntent, tokens, 403);
        var duplicateSite = cookieRequest("POST", CUSTOMER_PATH, token);
        duplicateSite.addHeader(BrowserSession.INTENT, "1");
        duplicateSite.addHeader("Sec-Fetch-Site", "same-origin");
        duplicateSite.addHeader("Sec-Fetch-Site", "cross-site");
        assertRejected(duplicateSite, tokens, 403);
        verifyNoInteractions(users);
    }

    @Test
    @DisplayName("명시 Bearer는 쿠키보다 우선하며 잘못된 Bearer는 정상 쿠키로 대체하지 않는다")
    void bearerIsExplicitAndNeverFallsBackToCookie() throws Exception {
        allowCustomer(2L, HASH);
        String cookie = tokens.issue(1L, HASH);
        String bearer = tokens.issue(2L, HASH);
        var req = cookieRequest("POST", CUSTOMER_PATH, cookie);
        req.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + bearer);
        req.addHeader("Sec-Fetch-Site", "cross-site");
        assertCustomer(req, tokens, 2L);
        verify(users, never()).findById(1L);
        clearContext();
        var invalid = cookieRequest("GET", "/api/v1/auth/session", cookie);
        invalid.addHeader(HttpHeaders.AUTHORIZATION, "Bearer invalid");
        assertRejected(invalid, tokens, 401);
        var duplicate = cookieRequest("GET", "/api/v1/auth/session", cookie);
        duplicate.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + bearer);
        duplicate.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + cookie);
        assertRejected(duplicate, tokens, 401);
    }

    @Test
    @DisplayName("빈 쿠키·중복 세션 쿠키·기관 경로의 쿠키로는 인증 주체를 만들지 않는다")
    void ambiguousCookiesAndInternalCookieDoNotAuthenticate() throws Exception {
        String token = tokens.issue(1L, HASH);
        for (String first : List.of("", token)) {
            var duplicate = cookieRequest("GET", "/api/v1/auth/session", token);
            duplicate.setCookies(new Cookie(BrowserSession.COOKIE, first),
                    new Cookie(BrowserSession.COOKIE, token));
            assertUnauthenticated(duplicate);
        }
        assertUnauthenticated(cookieRequest("GET", "/api/v1/auth/session", ""));
        assertUnauthenticated(cookieRequest("POST", SecurityConfig.PAYROLL_EVENT_PATH, token));
        assertUnauthenticated(cookieRequest("POST", SecurityConfig.DEMO_DEPOSIT_PATH, token));
        assertRejected(cookieRequest("GET", "/api/v1/auth/session", bankKey), tokens, 401);
        assertRejected(cookieRequest("GET", "/api/v1/auth/session", depositKey), tokens, 401);
        verifyNoInteractions(users);
    }

    @Test
    @DisplayName("만료 정각·변조·다른 서명 키·현재 계정 해시 변경 및 비활성화를 거절한다")
    void expiredAndRetiredCredentialsAreRejected() throws Exception {
        String token = tokens.issue(1L, HASH);
        assertRejected(cookieRequest("GET", "/api/v1/auth/session", token), at(NOW.plusSeconds(3600)), 401);
        assertRejected(cookieRequest("GET", "/api/v1/auth/session", token + "x"), tokens, 401);
        var foreign = new JwtTokenService(randomToken(), Clock.fixed(NOW, ZoneOffset.UTC));
        assertRejected(cookieRequest("GET", "/api/v1/auth/session", foreign.issue(1L, HASH)), tokens, 401);
        verifyNoInteractions(users);
        allowCustomer(1L, CHANGED_HASH);
        assertRejected(cookieRequest("GET", "/api/v1/auth/session", token), tokens, 401);
        allowCustomer(1L, "!MOCK_FIXTURE_LOGIN_DISABLED!");
        assertRejected(cookieRequest("GET", "/api/v1/auth/session", token), tokens, 401);
        when(users.findById(1L)).thenReturn(Optional.empty());
        assertRejected(cookieRequest("GET", "/api/v1/auth/session", token), tokens, 401);
    }

    @Test
    @DisplayName("계정 원천 장애는 인증 성공이나 자격 증명 오류로 숨기지 않고 503으로 차단한다")
    void unavailableIdentityFailsClosed() throws Exception {
        String token = tokens.issue(1L, HASH);
        when(users.findById(1L)).thenThrow(new TransientDataAccessResourceException("synthetic-private-marker"));
        var response = assertRejected(cookieRequest("GET", "/api/v1/auth/session", token), tokens, 503);
        assertFalse(response.getContentAsString().contains("synthetic-private-marker"));
    }

    private void allowCustomer(long id, String hash) {
        var user = mock(PaydayUser.class);
        when(user.passwordHashForAuthentication()).thenReturn(hash);
        when(users.findById(id)).thenReturn(Optional.of(user));
    }

    private JwtTokenService at(Instant instant) {
        return new JwtTokenService(secret, Clock.fixed(instant, ZoneOffset.UTC));
    }

    private JwtAuthenticationFilter filter(JwtTokenService verifier) {
        return new JwtAuthenticationFilter(verifier, users, new SecurityErrorWriter(), bankKey, depositKey);
    }

    private void assertCustomer(MockHttpServletRequest req, JwtTokenService verifier, long id) throws Exception {
        clearContext();
        var response = new MockHttpServletResponse();
        boolean[] reached = {false};
        filter(verifier).doFilter(req, response, (request, res) -> {
            var auth = SecurityContextHolder.getContext().getAuthentication();
            assertNotNull(auth);
            assertInstanceOf(CustomerPrincipal.class, auth.getPrincipal());
            assertEquals(id, ((CustomerPrincipal) auth.getPrincipal()).userId());
            assertEquals(1, auth.getAuthorities().size());
            assertEquals("ROLE_CUSTOMER", auth.getAuthorities().iterator().next().getAuthority());
            reached[0] = true;
        });
        assertTrue(reached[0]);
        assertEquals(200, response.getStatus());
        clearContext();
    }

    private MockHttpServletResponse assertRejected(MockHttpServletRequest req, JwtTokenService verifier, int status)
            throws Exception {
        clearContext();
        var response = new MockHttpServletResponse();
        filter(verifier).doFilter(req, response, (request, res) -> fail("거절된 요청이 업무 체인에 도달했습니다."));
        assertEquals(status, response.getStatus());
        assertNull(SecurityContextHolder.getContext().getAuthentication());
        assertEquals("no-store", response.getHeader(HttpHeaders.CACHE_CONTROL));
        assertTrue(response.getContentAsString().contains("\"success\":false"));
        return response;
    }

    private void assertUnauthenticated(MockHttpServletRequest req) throws Exception {
        clearContext();
        boolean[] reached = {false};
        filter(tokens).doFilter(req, new MockHttpServletResponse(), (request, res) -> {
            assertNull(SecurityContextHolder.getContext().getAuthentication());
            reached[0] = true;
        });
        // 필터가 주체를 만들지 않으며 실제 보호 경로는 SecurityFilterChain에서 거절한다.
        assertTrue(reached[0]);
    }

    private static MockHttpServletRequest cookieRequest(String method, String path, String token) {
        var req = new MockHttpServletRequest(method, path);
        req.setCookies(new Cookie(BrowserSession.COOKIE, token));
        return req;
    }

    private static String randomToken() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
