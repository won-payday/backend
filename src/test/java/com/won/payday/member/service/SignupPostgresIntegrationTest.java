package com.won.payday.member.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.global.security.PasswordVerifier;
import com.won.payday.member.dto.SignupInput;
import com.won.payday.support.ReviewDatabase;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 기존 합성 Seed가 있는 격리 DB 전용. 모든 변경은 테스트 트랜잭션에서 되돌린다. */
@SpringBootTest(properties = {
        "spring.jpa.hibernate.ddl-auto=validate", "spring.sql.init.mode=never",
        "spring.ai.model.chat=none", "app.signup.enabled=false", "app.signup.max-accounts=20",
        "app.mydata.mock.enabled=true", "app.mydata.mock.terms-version=signup-review",
        "app.mydata.mock.consent-validity-seconds=86400"
})
@ActiveProfiles("local")
@EnabledIfEnvironmentVariable(named = "PAYDAY_AUTH_INTEGRATION_TEST", matches = "true")
@Transactional
class SignupPostgresIntegrationTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    @Autowired SignupProvisioner provisioner;
    @Autowired PasswordVerifier passwords;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired WebApplicationContext context;
    private MockMvc mvc;

    @DynamicPropertySource
    static void isolatedDb(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", ReviewDatabase::url);
        registry.add("spring.datasource.username", () -> System.getenv("PAYDAY_JPA_TEST_DB_USERNAME"));
        registry.add("spring.datasource.password", () -> System.getenv("PAYDAY_JPA_TEST_DB_PASSWORD"));
        String secret = UUID.randomUUID().toString() + UUID.randomUUID();
        registry.add("app.jwt.secret", () -> secret);
    }

    @BeforeEach
    void prepare() {
        assertEquals("payday_seed_review", jdbc.queryForObject("SELECT current_database()", String.class));
        assertEquals(5L, count("users"));
        assertEquals(0L, jdbc.queryForObject(
                "SELECT count(*) FROM bank_account WHERE source_account_key ~ '^SG[0-9]+-'", Long.class));
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private long count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class);
    }

    @Test
    @DisplayName("5종 및 같은 시나리오 2명을 독립 생성하고 기존 로그인과 최초 진입을 검증한다")
    void clonesAllFiveAndIsolatesSameScenario() throws Exception {
        var catalog = SignupCatalog.read("mock/signup/review-catalog.json");
        var originalBalances = jdbc.queryForList("SELECT id,balance FROM bank_account ORDER BY id");
        long terms = count("product_terms"), products = count("financial_product");
        String raw = "synthetic-" + UUID.randomUUID();
        String hash = passwords.encodeForSignup(raw);
        long[] expected = {3450000L, 7500000L, 2900000L, 6300000L, 8800000L};
        long first = 0L;
        for (int i = 0; i < 5; i++) {
            String persona = SignupCatalog.PERSONAS.get(i);
            long owner = provisioner.create(new SignupInput("SGTEST" + (i+1), raw, "체험"),
                    hash, catalog, persona, 20).owner();
            if (i == 0) first = owner;
            assertEquals(expected[i], jdbc.queryForObject(
                    "SELECT balance FROM bank_account WHERE user_id=? AND source_account_key=?",
                    Long.class, owner, "SG" + owner + "-" + persona + "-B001"));
            assertEquals(0L, jdbc.queryForObject("SELECT count(*) FROM finance_connection WHERE user_id=?", Long.class, owner));
            assertEquals(0L, jdbc.queryForObject("SELECT count(*) FROM allocation_plan WHERE user_id=?", Long.class, owner));
            if (Set.of("P01","P04").contains(persona)) {
                assertEquals(300000L, jdbc.queryForObject("""
                        SELECT b.minimum_eligible_amount FROM savings_contract s
                        JOIN savings_benefit b ON b.terms_id=s.applied_terms_id
                        JOIN product_terms t ON t.id=b.terms_id
                        JOIN savings_benefit_progress p ON p.contract_id=s.id AND p.benefit_id=b.id AND p.terms_id=t.id
                        WHERE s.user_id=? AND s.source_account_key=? AND b.condition_code='AUTO_TRANSFER_11'
                          AND b.verification_status='UNKNOWN' AND t.rules_json->>'source'='MOCK_CONTRACT'
                          AND p.status='CONDITIONAL' AND p.source_type='MOCK' AND p.recognized_count=10
                        """,Long.class,owner,"SG"+owner+"-"+persona+"-S-FREE"));
            }
        }
        long second = provisioner.create(new SignupInput("SGTEST6", raw, "체험"), hash, catalog, "P01", 20).owner();
        assertNotEquals(first, second);
        assertEquals(1, jdbc.update("UPDATE bank_account SET balance=balance-1 WHERE user_id=? AND source_account_key=?",
                first, "SG" + first + "-P01-B001"));
        assertEquals(3450000L, jdbc.queryForObject("SELECT balance FROM bank_account WHERE user_id=? AND source_account_key=?",
                Long.class, second, "SG" + second + "-P01-B001"));
        assertEquals(originalBalances, jdbc.queryForList("SELECT id,balance FROM bank_account WHERE source_account_key !~ '^SG[0-9]+-' ORDER BY id"));
        assertEquals(terms, count("product_terms"));
        assertEquals(products, count("financial_product"));
        assertEquals(11L, count("users"));
        var login = mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.writeValueAsString(Map.of("loginId","SGTEST6","password",raw))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.user.id").value("user_"+second))
                .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        var token = JSON.readTree(login).path("data").path("accessToken").asText();
        mvc.perform(get("/api/v1/entry").header("Authorization","Bearer "+token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.next").value("CONNECT"));

        // 동일 시나리오의 다른 고객으로 브라우저 로그인해도 인증 주체가 섞이지 않는다.
        var browser = mvc.perform(post("/api/v1/auth/login")
                        .header("X-Payday-Browser", "1").header("Sec-Fetch-Site", "same-origin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.writeValueAsString(Map.of("loginId", "SGTEST1", "password", raw))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.user.id").value("user_" + first))
                .andExpect(jsonPath("$.data.tokenType").value("Cookie"))
                .andExpect(jsonPath("$.data.accessToken").doesNotExist())
                .andReturn().getResponse();
        String cookieHeader = browser.getHeader("Set-Cookie");
        assertNotNull(cookieHeader);
        String cookieName = "__Host-payday-session";
        assertTrue(cookieHeader.startsWith(cookieName + "="));
        assertTrue(cookieHeader.contains("HttpOnly"));
        assertTrue(cookieHeader.contains("Secure"));
        assertTrue(cookieHeader.contains("SameSite=Strict"));
        var cookie = new Cookie(cookieName, cookieHeader.split(";", 2)[0].substring(cookieName.length() + 1));
        mvc.perform(get("/api/v1/auth/session").cookie(cookie))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.userId").value("user_" + first));
        mvc.perform(get("/api/v1/entry").cookie(cookie))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.next").value("CONNECT"));
        mvc.perform(get("/api/v1/auth/session").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.userId").value("user_" + second));
    }

    @Test
    @DisplayName("가입 ID 중복은 별도 고객 및 금융 원천을 만들지 않는다")
    void duplicateIdDoesNotCreateAnotherOwner() throws Exception {
        var catalog = SignupCatalog.read("mock/signup/review-catalog.json");
        String raw = "synthetic-" + UUID.randomUUID();
        String hash = passwords.encodeForSignup(raw);
        var input = new SignupInput("SGDUP", raw, "체험");
        long owner = provisioner.create(input, hash, catalog, "P01", 20).owner();
        long accounts = count("bank_account"), sync = count("finance_sync");
        assertEquals(ErrorCode.LOGIN_ID_UNAVAILABLE, assertThrows(BusinessException.class,
                () -> provisioner.create(input, hash, catalog, "P02", 20)).getErrorCode());
        assertEquals(6L, count("users"));
        assertEquals(owner, jdbc.queryForObject("SELECT id FROM users WHERE login_id=?", Long.class, input.loginId()));
        assertEquals(accounts, count("bank_account"));
        assertEquals(sync, count("finance_sync"));
    }

    @Test
    @DisplayName("전체 가입 정원이 차면 신규 ID와 금융 원천을 만들지 않는다")
    void globalAccountCapDoesNotCreateAnotherOwner() throws Exception {
        var catalog = SignupCatalog.read("mock/signup/review-catalog.json");
        String raw = "synthetic-" + UUID.randomUUID();
        String hash = passwords.encodeForSignup(raw);
        provisioner.create(new SignupInput("SGCAP1", raw, "체험"), hash, catalog, "P01", 1);
        long accounts = count("bank_account"), sync = count("finance_sync");
        assertEquals(ErrorCode.SIGNUP_LIMIT_REACHED, assertThrows(BusinessException.class,
                () -> provisioner.create(new SignupInput("SGCAP2", raw, "체험"), hash, catalog, "P02", 1)).getErrorCode());
        assertEquals(6L, count("users"));
        assertEquals(0L, jdbc.queryForObject("SELECT count(*) FROM users WHERE login_id='SGCAP2'", Long.class));
        assertEquals(accounts, count("bank_account"));
        assertEquals(sync, count("finance_sync"));
    }

    @Test
    @DisplayName("서로 다른 DB 트랜잭션의 같은 시나리오 가입은 잠금으로 직렬화되고 모두 격리 롤백한다")
    void concurrentTransactionsSerializeAndRollback() throws Exception {
        var catalog = SignupCatalog.read("mock/signup/review-catalog.json");
        long originalAccounts = count("bank_account"), originalSync = count("finance_sync");
        String raw = "synthetic-" + UUID.randomUUID();
        String hash = passwords.encodeForSignup(raw);
        long first = provisioner.create(new SignupInput("SGCON1", raw, "체험"), hash, catalog, "P01", 20).owner();
        assertTrue(TestTransaction.isActive());

        var lockObserved = new CountDownLatch(1);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var next = executor.submit(() -> {
                var template = new TransactionTemplate(transactions);
                template.setTimeout(30);
                return template.execute(tx -> {
                    tx.setRollbackOnly();
                    // 두 번째 연결에서는 첫 번째 미커밋 고객을 읽을 수 없고 동일 가입 잠금도 얻을 수 없다.
                    assertEquals(0L, jdbc.queryForObject("SELECT count(*) FROM users WHERE id=?", Long.class, first));
                    assertEquals(Boolean.FALSE, jdbc.queryForObject("SELECT pg_try_advisory_xact_lock(149, 1)", Boolean.class));
                    lockObserved.countDown();
                    jdbc.execute("SET LOCAL lock_timeout = '10s'");
                    long owner = provisioner.create(new SignupInput("SGCON2", raw, "체험"), hash, catalog, "P01", 20).owner();
                    assertNotEquals(first, owner);
                    assertEquals(3450000L, jdbc.queryForObject(
                            "SELECT balance FROM bank_account WHERE user_id=? AND source_account_key=?",
                            Long.class, owner, "SG" + owner + "-P01-B001"));
                    return owner;
                });
            });
            try {
                assertTrue(lockObserved.await(10, TimeUnit.SECONDS), "두 번째 연결의 가입 잠금 경합 미확인");
            } finally {
                // 실패하더라도 작업 스레드가 기다리는 잠금을 반드시 해제한다.
                TestTransaction.flagForRollback();
                TestTransaction.end();
            }
            assertNotNull(next.get(30, TimeUnit.SECONDS));
        }
        assertEquals(5L, count("users"));
        assertEquals(originalAccounts, count("bank_account"));
        assertEquals(originalSync, count("finance_sync"));
        assertEquals(0L, jdbc.queryForObject(
                "SELECT count(*) FROM bank_account WHERE source_account_key ~ '^SG[0-9]+-'", Long.class));
    }

    @Test
    @DisplayName("고객 원천 생성 중 실패하면 신규 고객까지 롤백한다")
    void rollbackWhenMappingFails() throws Exception {
        var catalog = SignupCatalog.read("mock/signup/review-catalog.json");
        long usersBefore = count("users"), accountsBefore = count("bank_account"), syncBefore = count("finance_sync");
        var plans = new LinkedHashMap<>(catalog.plans());
        var bad = new ArrayList<>(plans.get("P01"));
        // 문법/논리 키는 유효하지만 같은 고객의 은행 원천 키를 재삽입하여 실제 DB UNIQUE 실패를 유발한다.
        String duplicateBank = bad.stream().filter(s -> s.startsWith("WITH inserted AS (INSERT INTO public.bank_account "))
                .findFirst().orElseThrow();
        bad.add(duplicateBank.replaceFirst("', id FROM inserted;$", "-ROLLBACK', id FROM inserted;"));
        plans.put("P01", bad);
        var broken = new SignupCatalog.Catalog(catalog.version(),catalog.date(),catalog.sourceAsOf(),false,catalog.master(),plans);
        String raw = "synthetic-" + UUID.randomUUID();
        assertThrows(RuntimeException.class, () -> provisioner.create(new SignupInput("SGFAIL",raw,"체험"),
                passwords.encodeForSignup(raw),broken,"P01",20));
        TestTransaction.flagForRollback();
        TestTransaction.end();
        assertEquals(usersBefore, count("users"));
        assertEquals(accountsBefore, count("bank_account"));
        assertEquals(syncBefore, count("finance_sync"));
    }

    @Test
    @DisplayName("비활성 공개 가입 및 임의 시나리오·예약 ID를 거절한다")
    void publicSignupIsClosed() throws Exception {
        mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.writeValueAsString(Map.of("loginId","SGTEST","password","synthetic-test","name","체험"))))
                .andExpect(status().isServiceUnavailable()).andExpect(header().doesNotExist("Set-Cookie"));
        mvc.perform(post("/api/v1/auth/signup").header("X-Payday-Browser", "1").header("Sec-Fetch-Site", "same-origin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.writeValueAsString(Map.of("loginId","SGTEST","password","synthetic-test","name","체험"))))
                .andExpect(status().isServiceUnavailable()).andExpect(header().doesNotExist("Set-Cookie"));
        mvc.perform(post("/api/v1/auth/signup").header("X-Payday-Browser", "1").header("Sec-Fetch-Site", "cross-site")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.writeValueAsString(Map.of("loginId","SGTEST","password","synthetic-test","name","체험"))))
                .andExpect(status().isForbidden()).andExpect(header().doesNotExist("Set-Cookie"));
        mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.writeValueAsString(Map.of("loginId","PAYDAY","password","synthetic-test","name","체험"))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code").value("LOGIN_ID_UNAVAILABLE"));
        mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.writeValueAsString(Map.of("loginId","SGTEST","password","synthetic-test","name","체험","persona","P01"))))
                .andExpect(status().isBadRequest());
        assertEquals(5L, count("users"));
    }
}
