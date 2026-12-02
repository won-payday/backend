package com.won.payday.member;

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
        "spring.jpa.hibernate.ddl-auto=validate", "spring.sql.init.mode=never", "spring.ai.model.chat=none"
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
        String url = System.getenv("PAYDAY_JPA_TEST_DB_URL");
        if (!"jdbc:postgresql://localhost:5432/payday_seed_review".equals(url)
                && !"jdbc:postgresql://127.0.0.1:5432/payday_seed_review".equals(url)) {
            throw new IllegalStateException("격리된 로컬 payday_seed_review만 허용");
        }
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
        assertEquals(1, jdbc.update("UPDATE users SET login_id='payday', password_hash=? WHERE id=? AND password_hash=?",
                hash, p01, SENTINEL));
        entityManager.clear();

        String result = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(input("payday", raw)))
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

        String missing = rejectedLogin("NoSuchId", raw);
        assertEquals(missing, rejectedLogin("payday", "wrong-password"));
        assertEquals(missing, rejectedLogin("P02", raw));
        assertEquals(missing, rejectedLogin("payday", "x".repeat(73)));

        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"loginId\":\"bad@email\",\"password\":\"x\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("COMMON_400"));
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"loginId\":123,\"password\":\"x\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"loginId\":\"payday\",\"password\":\"x\",\"userId\":2}"))
                .andExpect(status().isBadRequest());

        // 실행 Swagger의 인증 방식도 정적 OpenAPI 계약과 맞는지 확인한다.
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.scheme").value("bearer"))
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
        assertEquals(1, jdbc.update("UPDATE users SET password_hash=? WHERE id=?", SENTINEL, p01));
        entityManager.clear();
        assertEquals(missing, rejectedLogin("payday", raw));
        mvc.perform(get("/api/v1/entry").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("COMMON_401"));
        assertEquals(4L, jdbc.queryForObject("SELECT count(*) FROM users WHERE id<>? AND password_hash=?",
                Long.class, p01, SENTINEL));
        // Spring 테스트 트랜잭션이 로그인 ID·해시 변경을 모두 롤백한다.
    }
}
