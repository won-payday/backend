package com.won.payday.transaction.classify;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.won.payday.mydata.service.MockSourceReplay;
import com.won.payday.support.ReviewDatabase;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.ArgumentMatchers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.auditing.AuditingHandler;
import org.springframework.data.auditing.DateTimeProvider;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;

/**
 * 격리 검증 DB(payday_seed_review)에서 자동 분류가 조회 증빙과 seed 분류를 깨지 않는지 확인한다.
 * DB 접속·시계 대체 방식은 DemoDatePostgresIntegrationTest와 같다. 모든 변경은 테스트 트랜잭션으로 되돌린다.
 */
@SpringBootTest(properties = {
    "spring.jpa.hibernate.ddl-auto=validate", "spring.sql.init.mode=never", "spring.ai.model.chat=none",
    "payday.execution.recovery-delay=PT1H",
    "app.mydata.mock.enabled=true", "app.mydata.mock.terms-version=demo-v1",
    "app.mydata.mock.consent-validity-seconds=86400"
})
@ActiveProfiles("local")
@EnabledIfEnvironmentVariable(named = "PAYDAY_DATED_HTTP_TEST", matches = "true")
@Transactional
class AutoClassificationPostgresTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String SENTINEL = "!MOCK_FIXTURE_LOGIN_DISABLED!";
    private static final Set<String> DATES = Set.of("2026-12-06", "2026-12-07", "2026-12-08", "2026-12-09", "2026-12-10");

    @MockitoSpyBean JdbcTemplate jdbc;
    @Autowired EntityManager em;
    @Autowired AuditingHandler auditingHandler;
    @Autowired DateTimeProvider auditDateTimeProvider;
    @Autowired WebApplicationContext context;
    @Autowired MockSourceReplay replay;
    private MockMvc mvc;
    private String token;

    @AfterEach
    void restoreAuditClock() {
        auditingHandler.setDateTimeProvider(auditDateTimeProvider);
    }

    @DynamicPropertySource
    static void isolated(DynamicPropertyRegistry r) {
        String url = ReviewDatabase.url();
        String user = System.getenv("PAYDAY_JPA_TEST_DB_USERNAME");
        String password = System.getenv("PAYDAY_JPA_TEST_DB_PASSWORD");
        if (user == null || password == null) throw new IllegalStateException("review DB credentials required");
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        String secret = Base64.getEncoder().encodeToString(key);
        r.add("spring.datasource.url", () -> url);
        r.add("spring.datasource.username", () -> user);
        r.add("spring.datasource.password", () -> password);
        r.add("app.jwt.secret", () -> secret);
    }

    @Test
    @DisplayName("P01 조회 뒤 자동 분류를 해도 조회 증빙이 같고 재전송·새 조회가 충돌하지 않는다")
    void autoClassificationKeepsSyncProof() throws Exception {
        OffsetDateTime source = sourceAsOf();
        long owner = login("P01");
        var ids = consents();
        var before = replay.snapshot(owner, source);
        long matchesBefore = matchCount(owner);

        String sync = (String) postData("/syncs", "auto-sync", Map.of("consentIds", ids), 202).get("syncId");
        em.flush();

        assertEquals(before, replay.snapshot(owner, source), "자동 분류가 조회 증빙을 바꾸면 안 된다");
        assertTrue(matchCount(owner) >= matchesBefore);
        assertEquals("COMPLETED", getData("/syncs/" + sync).get("state"));
        // 같은 키 재전송은 저장된 결과를 돌려주고, 자동 분류는 다시 돌지 않는다.
        assertEquals(sync, postData("/syncs", "auto-sync", Map.of("consentIds", ids), 202).get("syncId"));
        String again = (String) postData("/syncs", "auto-sync-2", Map.of("consentIds", ids), 202).get("syncId");
        assertNotEquals(sync, again);
        assertEquals("COMPLETED", getData("/syncs/" + again).get("state"));
        assertNotNull(getData("/assets"));
        assertEquals(before, replay.snapshot(owner, source));
    }

    @Test
    @DisplayName("P01~P05 seed를 그대로 조회하면 원천(SOURCE) 분류는 한 건도 바뀌지 않는다")
    void seedClassificationsUntouched() throws Exception {
        for (String persona : List.of("P01", "P02", "P03", "P04", "P05")) {
            long owner = login(persona);
            var ids = consents();
            var before = sourceClassifications(owner);
            long matchesBefore = matchCount(owner);
            assertFalse(before.isEmpty(), persona);

            postData("/syncs", "seed-sync-" + persona, Map.of("consentIds", ids), 202);
            em.flush();

            assertEquals(before, sourceClassifications(owner), persona);
            // seed 행은 모두 SOURCE+CONFIRMED라 새 연결도 만들지 않는다.
            assertEquals(matchesBefore, matchCount(owner), persona);
        }
    }

    private List<Map<String, Object>> sourceClassifications(long owner) {
        return jdbc.queryForList("""
                SELECT 'B' AS kind, t.id, t.category, t.classification_status, t.classification_source, t.consumption_included
                FROM bank_transaction t JOIN bank_account a ON a.id=t.account_id
                WHERE a.user_id=? AND t.classification_source='SOURCE'
                UNION ALL
                SELECT 'C', u.id, u.category, u.classification_status, u.classification_source, u.consumption_included
                FROM card_usage u JOIN card c ON c.id=u.card_id
                WHERE c.user_id=? AND u.classification_source='SOURCE'
                ORDER BY 1, 2
                """, owner, owner);
    }

    private long matchCount(long owner) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM transaction_match m JOIN bank_transaction t ON t.id=m.bank_transaction_id
                JOIN bank_account a ON a.id=t.account_id WHERE a.user_id=?
                """, Long.class, owner);
    }

    private OffsetDateTime sourceAsOf() {
        String day = System.getenv("DEMO_DATE");
        if (day == null || !DATES.contains(day)) throw new IllegalStateException("approved review date required");
        assertEquals("payday_seed_review", jdbc.queryForObject("SELECT current_database()", String.class));
        OffsetDateTime source = OffsetDateTime.parse(day + "T06:00:00+09:00");
        setTime(source.plusHours(6));
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        return source;
    }

    private long login(String persona) throws Exception {
        if (mvc == null) sourceAsOf();
        long owner = jdbc.queryForObject("SELECT id FROM users WHERE login_id=?", Long.class, persona);
        String raw = UUID.randomUUID().toString();
        String login = "AUTO" + persona;
        assertEquals(1, jdbc.update("UPDATE users SET login_id=?,password_hash=? WHERE id=? AND password_hash=?",
                login, new BCryptPasswordEncoder(12).encode(raw), owner, SENTINEL));
        em.clear();
        token = null;
        token = (String) postData("/auth/login", "auto-login-" + persona,
                Map.of("loginId", login, "password", raw), 200).get("accessToken");
        assertNotNull(token, persona);
        return owner;
    }

    private List<String> consents() throws Exception {
        return List.of(consent("BANK", List.of("ACCOUNT", "TRANSACTION", "LOAN")),
                consent("CARD", List.of("ACCOUNT", "BILL", "TRANSACTION")),
                consent("SECURITIES", List.of("ACCOUNT", "TRANSACTION", "HOLDING")));
    }

    private String consent(String institution, List<String> scopes) throws Exception {
        return (String) postData("/consents", "auto-" + institution + "-" + UUID.randomUUID(), Map.of("institution",
                institution, "scopes", scopes, "accepted", true, "termsVersion", "demo-v1"), 201).get("consentId");
    }

    private void setTime(OffsetDateTime value) {
        auditingHandler.setDateTimeProvider(() -> java.util.Optional.of(value.withOffsetSameInstant(java.time.ZoneOffset.UTC)));
        doReturn(value).when(jdbc).queryForObject(eq("SELECT clock_timestamp()"),
                ArgumentMatchers.<RowMapper<OffsetDateTime>>any());
    }

    private Map<?, ?> data(MockHttpServletRequestBuilder request, int code) throws Exception {
        if (token != null) request.header("Authorization", "Bearer " + token);
        String raw = mvc.perform(request).andExpect(status().is(code)).andReturn()
                .getResponse().getContentAsString(StandardCharsets.UTF_8);
        var response = JSON.readValue(raw, Map.class);
        assertEquals(true, response.get("success"));
        return (Map<?, ?>) response.get("data");
    }

    private Map<?, ?> postData(String path, String key, Map<String, ?> body, int code) throws Exception {
        return data(post("/api/v1" + path).header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body)), code);
    }

    private Map<?, ?> getData(String path) throws Exception { return data(get("/api/v1" + path), 200); }
}
