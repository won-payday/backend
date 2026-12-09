package com.won.payday.member;

import com.won.payday.support.ReviewDatabase;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import jakarta.persistence.EntityManager;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;

/** #13에서 생성·보완·적재한 전용 격리 DB에서 HTTP 인증 전체 경로를 확인한다. */
@SpringBootTest(properties = {
        "spring.jpa.hibernate.ddl-auto=validate", "spring.sql.init.mode=never", "spring.ai.model.chat=none", "app.push.enabled=false"
})
@ActiveProfiles("local")
@EnabledIfEnvironmentVariable(named = "PAYDAY_AUTH_INTEGRATION_TEST", matches = "true")
@Transactional
class AuthPostgresIntegrationTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String SENTINEL = "!MOCK_FIXTURE_LOGIN_DISABLED!";
    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager entityManager;
    private MockMvc mvc;

    @DynamicPropertySource
    static void isolatedDb(DynamicPropertyRegistry registry) {
        String url = ReviewDatabase.url();
        String user = System.getenv("PAYDAY_JPA_TEST_DB_USERNAME");
        String password = System.getenv("PAYDAY_JPA_TEST_DB_PASSWORD");
        if (user == null || password == null) throw new IllegalStateException("격리 DB 계정 필요");
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        String secret = Base64.getEncoder().encodeToString(key);
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> user);
        registry.add("spring.datasource.password", () -> password);
        registry.add("app.jwt.secret", () -> secret);
    }

    @BeforeEach
    void prepare() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        assertEquals("payday_seed_review", jdbc.queryForObject("SELECT current_database()", String.class));
        assertEquals(5L, jdbc.queryForObject(
                "SELECT count(*) FROM users WHERE password_hash=? AND login_id IN ('P01','P02','P03','P04','P05')",
                Long.class, SENTINEL));
    }

    private String input(String loginId, String raw) {
        return JSON.writeValueAsString(Map.of("loginId", loginId, "password", raw));
    }

    private String rejectedLogin(String loginId, String raw) throws Exception {
        return mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(input(loginId, raw)))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error.code").value("INVALID_CREDENTIALS"))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
    }

    private void connect(long userId) {
        for (String code : java.util.List.of("0010001", "MOCK:WOORI_CARD", "MOCK:SECURITIES")) {
            assertEquals(1, jdbc.update("""
                INSERT INTO finance_connection
                  (user_id, institution_code, status, consented_at, consent_scopes, terms_version,
                   consent_expires_at, updated_at)
                VALUES (?, ?, 'CONNECTED', CURRENT_TIMESTAMP - INTERVAL '1 day',
                        '["TEST_SCOPE"]'::jsonb, 'test-terms',
                        CURRENT_TIMESTAMP + INTERVAL '1 day', CURRENT_TIMESTAMP)
                """, userId, code));
        }
        entityManager.clear();
    }

    @Test
    @DisplayName("실제 합성 고객의 로그인·Bearer·초기 진입과 비활성화 후 기존 JWT 차단을 검증한다")
    void loginEntryAndRetirement() throws Exception {
        Long p01 = jdbc.queryForObject("SELECT id FROM users WHERE login_id='P01'", Long.class);
        assertNotNull(p01);
        String raw = UUID.randomUUID().toString();
        String hash = new BCryptPasswordEncoder(12).encode(raw);
        assertEquals(1, jdbc.update("UPDATE users SET login_id='PAYDAY', password_hash=? WHERE id=? AND password_hash=?",
                hash, p01, SENTINEL));
        entityManager.clear();

        String result = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(input("PAYDAY", raw)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.data.expiresIn").value(3600))
                .andExpect(jsonPath("$.data.user.id").value("user_" + p01))
                .andExpect(jsonPath("$.data.user.passwordHash").doesNotExist())
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        Map<?, ?> data = (Map<?, ?>) JSON.readValue(result, Map.class).get("data");
        String token = (String) data.get("accessToken");
        assertNotNull(token);
        assertFalse(token.contains(hash));

        // 브라우저 인증은 응답 본문에 JWT를 노출하지 않고 쿠키로만 복원한다.
        var browserLogin = mvc.perform(post("/api/v1/auth/login").secure(true)
                        .header("X-Payday-Browser", "1").header("Sec-Fetch-Site", "same-origin")
                        .contentType(MediaType.APPLICATION_JSON).content(input("PAYDAY", raw)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tokenType").value("Cookie"))
                .andExpect(jsonPath("$.data.accessToken").doesNotExist())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andReturn().getResponse();
        String setCookie = browserLogin.getHeader(HttpHeaders.SET_COOKIE);
        assertNotNull(setCookie);
        assertTrue(setCookie.contains("HttpOnly"));
        assertTrue(setCookie.contains("Secure"));
        assertTrue(setCookie.contains("SameSite=Strict"));
        assertFalse(setCookie.contains("Max-Age"));
        String cookieValue = setCookie.substring(setCookie.indexOf('=') + 1, setCookie.indexOf(';'));
        var cookie = new jakarta.servlet.http.Cookie("__Host-payday-session", cookieValue);
        mvc.perform(get("/api/v1/auth/session").cookie(cookie))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.userId").value("user_" + p01))
                .andExpect(jsonPath("$.data.demoInvite").value(false));
        mvc.perform(get("/api/v1/auth/session")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/auth/session").cookie(cookie,
                        new jakarta.servlet.http.Cookie("__Host-payday-session", cookieValue)))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/auth/session").cookie(cookie)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer invalid"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/auth/login").secure(true)
                        .header("X-Payday-Browser", "1", "1").header("Sec-Fetch-Site", "same-origin")
                        .contentType(MediaType.APPLICATION_JSON).content(input("PAYDAY", raw)))
                .andExpect(status().isForbidden()).andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
        mvc.perform(post("/api/v1/auth/login").secure(true)
                        .header("X-Payday-Browser", "1").header("Sec-Fetch-Site", "same-origin", "cross-site")
                        .contentType(MediaType.APPLICATION_JSON).content(input("PAYDAY", raw)))
                .andExpect(status().isForbidden()).andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
        mvc.perform(post("/api/v1/internal/payroll-events").cookie(cookie))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/internal/demo-payroll-deposits").cookie(cookie))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/notifications/heartbeat").cookie(cookie))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/auth/logout").cookie(cookie)
                        .header("X-Payday-Browser", "1").header("Sec-Fetch-Site", "cross-site"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/auth/logout").cookie(cookie)
                        .header("X-Payday-Browser", "1").header("Sec-Fetch-Site", "same-origin"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.SET_COOKIE, org.hamcrest.Matchers.containsString("Max-Age=0")));

        // 선택 알림도 기존 JWT 권한 경계를 사용하고 OFF 시 금융 화면은 그대로 이용한다.
        mvc.perform(get("/api/v1/push/config")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/push/config").header(HttpHeaders.AUTHORIZATION,"Bearer "+token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.enabled").value(false))
                .andExpect(jsonPath("$.data.vapidPublicKey").doesNotExist());
        String pushBeat=JSON.writeValueAsString(Map.of("deviceId",UUID.randomUUID().toString(),
                "clientId",UUID.randomUUID().toString(),"sequence",1,"active",true,
                "acknowledgedNotificationIds",java.util.List.of()));
        mvc.perform(post("/api/v1/notifications/heartbeat").contentType(MediaType.APPLICATION_JSON)
                .content(pushBeat)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/notifications/heartbeat").header(HttpHeaders.AUTHORIZATION,"Bearer "+token)
                .contentType(MediaType.APPLICATION_JSON).content(pushBeat))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.notificationsEnabled").value(false))
                .andExpect(jsonPath("$.data.subscribed").value(false)).andExpect(jsonPath("$.data.notifications").isEmpty());
        mvc.perform(post("/api/v1/notifications/heartbeat").header(HttpHeaders.AUTHORIZATION,"Bearer "+token)
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isBadRequest());
        // 합성 브라우저 요청: 로그아웃은 쿠키 삭제이며 JWT 즉시 전역 폐기는 별도 계약이다.
        mvc.perform(post("/api/v1/notifications/heartbeat").secure(true).cookie(cookie)
                        .header("X-Payday-Browser", "1").header("Sec-Fetch-Site", "same-origin")
                        .contentType(MediaType.APPLICATION_JSON).content(pushBeat))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.notificationsEnabled").value(false));
        mvc.perform(post("/api/v1/notifications/heartbeat").secure(true).cookie(cookie)
                        .header("X-Payday-Browser", "1").header("Sec-Fetch-Site", "same-origin", "cross-site")
                        .contentType(MediaType.APPLICATION_JSON).content(pushBeat))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error.code").value("COMMON_403"));

        String missing = rejectedLogin("NOSUCHID", raw);
        assertEquals(missing, rejectedLogin("PAYDAY", "wrong-password"));
        assertEquals(missing, rejectedLogin("P02", raw));
        assertEquals(missing, rejectedLogin("PAYDAY", "x".repeat(73)));

        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"loginId\":\"bad@email\",\"password\":\"x\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("COMMON_400"));
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"loginId\":123,\"password\":\"x\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"loginId\":\"PAYDAY\",\"password\":\"x\",\"userId\":2}"))
                .andExpect(status().isBadRequest());

        // 형식 오류는 등록 여부와 무관하게 400. 소문자를 서버에서 자동 변환하지 않는다.
        for (String invalid : java.util.List.of("", "payday", "Payday", "PAYDAYa", "PAY-DAY",
                " PAYDAY", "PAYDAY ", "ABCDEFGHIJK", "한글")) {
            mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                            .content(input(invalid, raw)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("COMMON_400"));
        }
        // 대문자/숫자, 최소 1자와 최대 10자는 형식상 유효하되 미등록이면 동일 401.
        for (String valid : java.util.List.of("A", "1", "A123456789", "1234567890", "PAYDAY02")) {
            assertEquals(missing, rejectedLogin(valid, raw));
        }

        // 실행 Swagger의 인증 방식도 정적 OpenAPI 계약과 맞는지 확인한다.
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.scheme").value("bearer"))
                .andExpect(jsonPath("$.components.schemas.LoginInput.properties.loginId.pattern").value("^[A-Z0-9]{1,10}$"))
                .andExpect(jsonPath("$.paths['/api/v1/entry'].get.security[0].bearerAuth").isArray());

        mvc.perform(get("/api/v1/entry"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("COMMON_401"));
        mvc.perform(get("/api/v1/entry").header(HttpHeaders.AUTHORIZATION, "Bearer invalid"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("COMMON_401"));
        Long p02 = jdbc.queryForObject("SELECT id FROM users WHERE login_id='P02'", Long.class);
        assertNotNull(p02);
        // P02는 세 기관 연결, P01은 미연결: 요청 ID를 바꿔도 P01 상태만 반환해야 한다.
        connect(p02);
        mvc.perform(get("/api/v1/entry").header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .param("userId", p02.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.next").value("CONNECT"))
                .andExpect(jsonPath("$.data.completed").value(false));
        mvc.perform(get("/api/v1/entry").cookie(cookie).param("userId", p02.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.next").value("CONNECT"));
        connect(p01);
        mvc.perform(get("/api/v1/entry").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.next").value("SETTINGS"))
                .andExpect(jsonPath("$.data.completed").value(false));
        assertEquals(1, jdbc.update("""
                UPDATE finance_connection SET consent_expires_at=CURRENT_TIMESTAMP - INTERVAL '1 second'
                WHERE user_id=? AND institution_code='MOCK:SECURITIES'
                """, p01));
        entityManager.clear();
        mvc.perform(get("/api/v1/entry").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.next").value("CONNECT"));
        mvc.perform(post("/api/v1/internal/payroll-events").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("COMMON_403"));
        mvc.perform(get("/api/v1/no-such-resource").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("COMMON_404"));

        String rotated = new BCryptPasswordEncoder(12).encode(UUID.randomUUID().toString());
        assertEquals(1, jdbc.update("UPDATE users SET password_hash=? WHERE id=?", rotated, p01));
        entityManager.clear();
        mvc.perform(get("/api/v1/entry").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/auth/session").cookie(cookie)).andExpect(status().isUnauthorized());
        assertEquals(1, jdbc.update("UPDATE users SET password_hash=? WHERE id=?", SENTINEL, p01));
        entityManager.clear();
        assertEquals(missing, rejectedLogin("PAYDAY", raw));
        mvc.perform(get("/api/v1/entry").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("COMMON_401"));
        mvc.perform(get("/api/v1/auth/session").cookie(cookie)).andExpect(status().isUnauthorized());
        assertEquals(4L, jdbc.queryForObject("SELECT count(*) FROM users WHERE id<>? AND password_hash=?",
                Long.class, p01, SENTINEL));
        // 나머지 합성 고객도 대문자+숫자 시연 ID로 원래 내부 ID에 로그인할 수 있다.
        for (int i = 2; i <= 5; i++) {
            String persona = "P%02d".formatted(i);
            String login = "PAYDAY%02d".formatted(i);
            Long customerId = jdbc.queryForObject("SELECT id FROM users WHERE login_id=?", Long.class, persona);
            assertNotNull(customerId);
            assertEquals(1, jdbc.update("UPDATE users SET login_id=?, password_hash=? WHERE id=? AND password_hash=?",
                    login, hash, customerId, SENTINEL));
            entityManager.clear();
            mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                            .content(input(login, raw)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.user.id").value("user_" + customerId));
        }
        // Spring 테스트 트랜잭션이 로그인 ID·해시 변경을 모두 롤백한다.
    }
}
