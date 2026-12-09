package com.won.payday.member.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.global.security.PasswordVerifier;
import com.won.payday.member.dto.SignupInput;
import com.won.payday.mydata.service.MockMydataPolicy;
import com.won.payday.mydata.service.MockSourceReplay;
import com.won.payday.support.ReviewDatabase;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 승인 fixture는 격리 DB 테스트에서만 사용한다. 실제 서비스는 기존 DB 시계를 사용한다. */
@SpringBootTest(properties = {
        "spring.jpa.hibernate.ddl-auto=validate", "spring.sql.init.mode=never",
        "spring.ai.model.chat=none", "app.signup.enabled=false",
        "app.signup.access-controls-approved=true", "app.signup.max-attempts-per-minute=20",
        "app.signup.max-in-flight=2", "app.signup.rolling-enabled=false",
        "app.signup.student-enabled=true", "app.signup.student-origin=https://student.example.invalid",
        "app.mydata.mock.enabled=true", "app.mydata.mock.terms-version=rolling-review",
        "app.mydata.mock.consent-validity-seconds=86400"
})
@ActiveProfiles("local")
@Import(RollingSignupRuntimePostgresTest.IsolatedConfig.class)
@EnabledIfEnvironmentVariable(named = "PAYDAY_ROLLING_SIGNUP_RUNTIME_TEST", matches = "true")
class RollingSignupRuntimePostgresTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String ADMIN = adminKey(), ADMIN_SIGN = adminKey();
    private static String adminKey() {
        byte[] bytes=new byte[32];
        new java.security.SecureRandom().nextBytes(bytes);
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
    private static final AtomicReference<OffsetDateTime> CLOCK = new AtomicReference<>();
    private static final String FIRST = "2026-12-09", SECOND = "2027-02-10", FAIL = "2026-12-11";
    // The legacy rolling QR test shares its review DB with the subsequent 12/09 and
    // 12/10 pre-credit tests. Give it a distinct synthetic event window, not runner wall time.
    private static final OffsetDateTime LEGACY_EVENT_TIME=OffsetDateTime.parse("2026-12-09T00:10:00+09:00");
    @Autowired JdbcTemplate jdbc;
    @Autowired SignupCatalog catalog;
    @Autowired SignupProvisioner provisioner;
    @Autowired PasswordVerifier passwords;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean JudgeAccessService judges;

    @org.junit.jupiter.api.BeforeEach
    void isolateLegacyJudgeCatalog() {
        org.mockito.Mockito.doReturn(JudgePreCreditCatalog.unconfigured()).when(judges).payrollCatalog();
    }
    @Autowired org.springframework.core.env.ConfigurableEnvironment environment;
    @Autowired WebApplicationContext context;

    @DynamicPropertySource
    static void isolatedDb(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", ReviewDatabase::url);
        registry.add("spring.datasource.username", () -> System.getenv("PAYDAY_JPA_TEST_DB_USERNAME"));
        registry.add("spring.datasource.password", () -> System.getenv("PAYDAY_JPA_TEST_DB_PASSWORD"));
        String secret = UUID.randomUUID().toString() + UUID.randomUUID();
        registry.add("app.jwt.secret", () -> secret);
        var now=LEGACY_EVENT_TIME.toInstant();
        registry.add("app.admin.enabled",()->true);
        registry.add("app.admin.access-controls-approved",()->true);
        registry.add("app.admin.token",()->ADMIN);
        registry.add("app.admin.ticket-key",()->ADMIN_SIGN);
        registry.add("app.admin.origin",()->"https://admin.example.invalid");
        registry.add("app.admin.starts-at",()->now.minusSeconds(60).toString());
        registry.add("app.admin.ends-at",()->now.plusSeconds(3600).toString());
        registry.add("app.admin.targets",()->"");
        registry.add("app.admin.student-targets-enabled",()->false);
        String event=UUID.randomUUID().toString(), judgeKey=adminKey();
        registry.add("app.judge.enabled",()->true);
        registry.add("app.judge.access-controls-approved",()->true);
        registry.add("app.judge.event",()->event);
        registry.add("app.judge.key",()->judgeKey);
        registry.add("app.judge.origin",()->"https://judge.example.invalid");
        registry.add("app.judge.starts-at",()->now.minusSeconds(60).toString());
        registry.add("app.judge.ends-at",()->now.plusSeconds(3600).toString());
        registry.add("app.judge.max-accounts",()->4);
    }

    private static Path packDir() {
        return Path.of(System.getenv("PAYDAY_ROLLING_REVIEW_PACK"));
    }
    private static Resource resource(String name, boolean approveForTest) {
        String file = name.substring(RollingSignupPack.ROOT.length());
        Path path = packDir().resolve(file);
        if (!approveForTest || !file.equals("manifest.json")) return new FileSystemResource(path);
        try {
            String source = Files.readString(path);
            if (!source.contains("\"approved\": false")) throw new IllegalStateException("검토 pack만 테스트 승인 가능");
            return new ByteArrayResource(source.replace("\"approved\": false", "\"approved\": true")
                    .getBytes(StandardCharsets.UTF_8));
        } catch (java.io.IOException error) {
            throw new IllegalStateException(error);
        }
    }

    @TestConfiguration
    static class IsolatedConfig {
        @Bean @Primary
        java.time.Clock legacyEventClock() {
            return java.time.Clock.fixed(LEGACY_EVENT_TIME.toInstant(),java.time.ZoneOffset.UTC);
        }
        @Bean @Primary
        SignupCatalog approvedTestCatalog() throws Exception {
            var fixed = SignupCatalog.read("mock/signup/review-catalog.json");
            var pack = new RollingSignupPack(true, (java.util.function.Function<String, Resource>) name -> resource(name, true));
            return new SignupCatalog(true, 20, Map.of(java.time.LocalDate.parse(fixed.date()), fixed), pack);
        }
        @Bean @Primary
        SignupProvisioner controlledTestClock(JdbcTemplate jdbc, MockSourceReplay replay, MockMydataPolicy policy) {
            return new TestClockProvisioner(jdbc, replay, policy);
        }
    }
    static class TestClockProvisioner extends SignupProvisioner {
        TestClockProvisioner(JdbcTemplate jdbc, MockSourceReplay replay, MockMydataPolicy policy) {
            super(jdbc, replay, policy);
        }
        @Override OffsetDateTime databaseNow() { return java.util.Objects.requireNonNull(CLOCK.get()); }
    }

    private long count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }
    private void time(String date) {
        CLOCK.set(OffsetDateTime.parse(date + "T00:00:00+09:00"));
    }
    private long terms(String date) {
        return count("SELECT count(*) FROM product_terms WHERE terms_version LIKE ?", "%-ROLLING-V1-" + date.replace("-", ""));
    }
    private long benefits(String date) {
        return count("""
                SELECT count(*) FROM savings_benefit b JOIN product_terms t ON t.id=b.terms_id
                WHERE t.terms_version LIKE ?
                """, "%-ROLLING-V1-" + date.replace("-", ""));
    }
    private String request(String id, String raw) {
        return JSON.writeValueAsString(Map.of("loginId", id, "password", raw, "name", "체험"));
    }

    @Test
    @DisplayName("검토 pack·잘못된 digest·미지원 날짜 및 고정 경로 우회를 차단한다")
    void rejectsUnapprovedOrCorruptedPack() {
        var now = OffsetDateTime.parse(FIRST + "T00:00:00+09:00");
        var review = new RollingSignupPack(true, (java.util.function.Function<String, Resource>) name -> resource(name, false));
        assertFalse(review.prepared());
        assertThrows(BusinessException.class, () -> review.require(now));
        var corrupt = new RollingSignupPack(true, (java.util.function.Function<String, Resource>) name ->
                name.endsWith(".json.gz") ? new ByteArrayResource(new byte[]{1,2,3}) : resource(name, true));
        assertTrue(corrupt.prepared());
        assertThrows(BusinessException.class, () -> corrupt.require(now));
        assertThrows(BusinessException.class, () -> catalog.requireSelection(OffsetDateTime.parse("2027-12-01T00:00:00+09:00")));
        var fixedReview = assertDoesNotThrow(() -> SignupCatalog.read("mock/signup/review-catalog.json"));
        var fixed = new SignupCatalog.Catalog(fixedReview.version(), fixedReview.date(), fixedReview.sourceAsOf(), true,
                fixedReview.master(), fixedReview.plans());
        var closed = new SignupCatalog(true, 20, Map.of(java.time.LocalDate.parse(fixed.date()), fixed), review);
        assertThrows(BusinessException.class, closed::requirePrepared);
        var original = new SignupCatalog(true, 20, fixed);
        assertSame(fixed, original.requireSelection(OffsetDateTime.parse(fixed.sourceAsOf())).catalog());
        var selection = catalog.requireSelection(now);
        assertEquals(8, selection.rollingMasters().byLookup().size());
        assertEquals(4, selection.rollingMasters().benefitCounts().size());
        assertEquals(FIRST, selection.catalog().date());
        assertEquals("2026-12-10", catalog.requireSelection(OffsetDateTime.parse("2026-12-09T15:00:00Z")).catalog().date());
    }

    @Test
    @DisplayName("실제 가입 HTTP가 당일 약정을 자동 추가·재사용하고 두 날짜의 고객을 격리하며 쿠키를 발급한다")
    void commitsThroughActualSignupAndRollsBackFailures() throws Exception {
        assertEquals("payday_seed_review", jdbc.queryForObject("SELECT current_database()", String.class));
        assertEquals(5L, count("SELECT count(*) FROM users"));
        var originalTerms = jdbc.queryForList("SELECT * FROM product_terms WHERE terms_version NOT LIKE '%-ROLLING-V1-%' ORDER BY id");
        var originalBalances = jdbc.queryForList("SELECT id,balance FROM bank_account WHERE source_account_key !~ '^SG[0-9]+-' ORDER BY id");
        assertEquals(0L, terms(FIRST));
        assertEquals(0L, terms(SECOND));
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        // SSE 기본 OFF: 실제 SecurityFilterChain은 기존 인증을 먼저 확인하고 새 경로만 허용한다.
        mvc.perform(get("/api/v1/internal/admin/events").secure(true)
                .header("X-Payday-Admin","1").header("Sec-Fetch-Site","same-origin")
                .header("Origin","https://admin.example.invalid"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/internal/admin/events").secure(true)
                .header("Authorization","Bearer "+ADMIN).header("X-Payday-Admin","1")
                .header("Sec-Fetch-Site","same-origin").header("Origin","https://admin.example.invalid"))
                .andExpect(status().isNotFound()).andExpect(header().string("Cache-Control","no-store"));
        String raw = "synthetic-" + UUID.randomUUID();
        time(FIRST);
        mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content(request("STUCLASS1",raw)))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/v1/auth/signup").secure(true).header("X-Payday-Student","1")
                        .header("X-Payday-Browser","1").header("Origin","https://wrong.example.invalid")
                        .contentType(MediaType.APPLICATION_JSON).content(request("STUCLASS1",raw)))
                .andExpect(status().isForbidden());
        assertEquals(5L,count("SELECT count(*) FROM users"));
        int number = 1;
        var students=new ArrayList<Long>();
        for (String date : java.util.List.of(FIRST, FIRST, SECOND)) {
            time(date);
            boolean student=number<3;
            String login = (student ? "STUCLASS" : "RGAPI") + number++;
            var req=post("/api/v1/auth/signup")
                    .header("X-Payday-Browser", "1").header("Sec-Fetch-Site", "same-origin")
                    .contentType(MediaType.APPLICATION_JSON).content(request(login, raw));
            if(student)req.secure(true).header("X-Payday-Student","1").header("Origin","https://student.example.invalid");
            var response = mvc.perform(req)
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.tokenType").value("Cookie"))
                    .andExpect(jsonPath("$.data.accessToken").doesNotExist()).andReturn().getResponse();
            long owner = count("SELECT id FROM users WHERE login_id=?", login);
            if(student) {
                students.add(owner);
                assertEquals(1L,count("SELECT count(*) FROM bank_account WHERE user_id=? AND source_account_key=?",owner,"SG"+owner+"-P01-B001"));
            }
            String header = response.getHeader("Set-Cookie");
            assertNotNull(header);
            assertTrue(header.startsWith("__Host-payday-session=") && header.contains("HttpOnly")
                    && header.contains("Secure") && header.contains("SameSite=Strict"));
            var cookie = new Cookie("__Host-payday-session", header.split(";",2)[0].substring("__Host-payday-session=".length()));
            mvc.perform(get("/api/v1/auth/session").cookie(cookie)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.userId").value("user_" + owner));
            assertEquals(1L, count("""
                    SELECT count(*) FROM bank_account WHERE user_id=? AND source_account_key ~ '^SG[0-9]+-P0[1-5]-B001$'
                    """, owner));
            assertEquals(4L, terms(date));
            assertEquals(4L, benefits(date));
            assertEquals(0L, count("""
                    SELECT count(*) FROM savings_contract s JOIN product_terms t ON t.id=s.applied_terms_id
                    WHERE s.user_id=? AND t.terms_version NOT LIKE ?
                    """, owner, "%-ROLLING-V1-" + date.replace("-", "")));
            assertEquals(0L, count("""
                    SELECT count(*) FROM loan l JOIN product_terms t ON t.id=l.applied_terms_id
                    WHERE l.user_id=? AND t.terms_version NOT LIKE ?
                    """, owner, "%-ROLLING-V1-" + date.replace("-", "")));
        }
        assertEquals(8L, count("SELECT count(*) FROM users"));
        assertEquals(2,students.size());
        // 승인 지급 배정이 없어도 실제 일반/학생 가입 원천은 keyset 목록에 포함된다.
        // 이름/예약 접두사만 가진 미검증 활성 계정은 상세 노출하지 않는다.
        long normal=count("SELECT id FROM users WHERE login_id='RGAPI3'");
        long fake=count("""
                INSERT INTO users(login_id,password_hash,name,created_at)
                VALUES ('STUFAKE',?,'격리 검증',clock_timestamp()) RETURNING id
                """,passwords.encodeForSignup(raw));
        try {
            var first=mvc.perform(get("/api/v1/internal/admin/users").secure(true)
                    .header("Authorization","Bearer "+ADMIN).header("X-Payday-Admin","1")
                    .header("Sec-Fetch-Site","same-origin").header("Origin","https://admin.example.invalid")
                    .param("size","2"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.registeredUsers").value(9))
                    .andExpect(jsonPath("$.data.users.length()").value(2))
                    .andExpect(jsonPath("$.data.users[0].role").value("STUDENT"))
                    .andExpect(jsonPath("$.data.users[1].role").value("STUDENT"))
                    .andExpect(jsonPath("$.data.users[0].payrollStatus").value("NO_APPROVED_SOURCE"))
                    .andExpect(jsonPath("$.data.nextCursor").value("user_"+students.getLast()))
                    .andReturn().getResponse();
            var envelope=JSON.readValue(first.getContentAsString(StandardCharsets.UTF_8),Map.class);
            String cursor=(String)((Map<?,?>)envelope.get("data")).get("nextCursor");
            mvc.perform(get("/api/v1/internal/admin/users").secure(true)
                    .header("Authorization","Bearer "+ADMIN).header("X-Payday-Admin","1")
                    .header("Sec-Fetch-Site","same-origin").header("Origin","https://admin.example.invalid")
                    .param("size","2").param("cursor",cursor))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.users.length()").value(1))
                    .andExpect(jsonPath("$.data.users[0].userId").value("user_"+normal))
                    .andExpect(jsonPath("$.data.users[0].role").value("MEMBER"))
                    .andExpect(jsonPath("$.data.users[0].payrollStatus").value("NO_APPROVED_SOURCE"))
                    .andExpect(jsonPath("$.data.users[0].amountKrw").isEmpty())
                    .andExpect(jsonPath("$.data.nextCursor").isEmpty());
            mvc.perform(post("/api/v1/internal/admin/payroll/preview").secure(true)
                    .header("Authorization","Bearer "+ADMIN).header("X-Payday-Admin","1")
                    .header("Sec-Fetch-Site","same-origin").header("Origin","https://admin.example.invalid")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(JSON.writeValueAsString(Map.of("scope","SELECTED","userIds",
                            java.util.List.of("user_"+normal,"user_"+students.getFirst())))))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.eligibleCount").value(0))
                    .andExpect(jsonPath("$.data.candidates[0].status").value("NOT_APPROVED"))
                    .andExpect(jsonPath("$.data.candidates[1].status").value("NOT_APPROVED"))
                    .andExpect(jsonPath("$.data.ticket").isEmpty());
        } finally {
            assertEquals(1,jdbc.update("DELETE FROM users WHERE id=? AND login_id='STUFAKE'",fake));
        }
        assertNotEquals(students.get(0),students.get(1));
        long firstStudent=students.getFirst(), secondStudent=students.getLast();
        long originalSecond=jdbc.queryForObject("SELECT balance FROM bank_account WHERE user_id=? AND source_account_key=?",Long.class,secondStudent,"SG"+secondStudent+"-P01-B001");
        assertEquals(originalSecond,jdbc.queryForObject("SELECT balance FROM bank_account WHERE user_id=? AND source_account_key=?",Long.class,firstStudent,"SG"+firstStudent+"-P01-B001"));
        // 격리 복원본의 합성 고객만 수정하여 동일 초기 P01이라도 서로 격리되는지 검증한다.
        assertEquals(1,jdbc.update("UPDATE bank_account SET balance=balance-1 WHERE user_id=? AND source_account_key=?",firstStudent,"SG"+firstStudent+"-P01-B001"));
        try {
            assertEquals(originalSecond,jdbc.queryForObject("SELECT balance FROM bank_account WHERE user_id=? AND source_account_key=?",Long.class,secondStudent,"SG"+secondStudent+"-P01-B001"));
        } finally {
            assertEquals(1,jdbc.update("UPDATE bank_account SET balance=balance+1 WHERE user_id=? AND source_account_key=?",firstStudent,"SG"+firstStudent+"-P01-B001"));
        }
        time(FIRST);
        mvc.perform(post("/api/v1/auth/signup").secure(true).header("X-Payday-Student","1")
                        .header("X-Payday-Browser","1").header("Origin","https://student.example.invalid")
                        .contentType(MediaType.APPLICATION_JSON).content(request("STUCLASS1",raw)))
                .andExpect(status().isConflict());
        assertEquals(8L,count("SELECT count(*) FROM users"));
        assertEquals(originalTerms, jdbc.queryForList("SELECT * FROM product_terms WHERE terms_version NOT LIKE '%-ROLLING-V1-%' ORDER BY id"));
        assertEquals(originalBalances, jdbc.queryForList("SELECT id,balance FROM bank_account WHERE source_account_key !~ '^SG[0-9]+-' ORDER BY id"));

        // Exact same-version conflict must not overwrite even a synthetic contract.
        time(FIRST);
        String version = "MOCK-CONTRACT-20260105-ROLLING-V1-" + FIRST.replace("-", "");
        String before = jdbc.queryForObject("SELECT source_clause FROM product_terms WHERE terms_version=?", String.class, version);
        assertEquals(1, jdbc.update("UPDATE product_terms SET source_clause='isolated test conflict' WHERE terms_version=?", version));
        try {
            mvc.perform(post("/api/v1/auth/signup").contentType(MediaType.APPLICATION_JSON)
                            .content(request("RGCONFLICT", raw)))
                    .andExpect(status().isServiceUnavailable()).andExpect(header().doesNotExist("Set-Cookie"));
            assertEquals("isolated test conflict", jdbc.queryForObject("SELECT source_clause FROM product_terms WHERE terms_version=?", String.class, version));
            assertEquals(0L, count("SELECT count(*) FROM users WHERE login_id='RGCONFLICT'"));
        } finally {
            assertEquals(1, jdbc.update("UPDATE product_terms SET source_clause=? WHERE terms_version=?", before, version));
        }
        // New day: a late customer INSERT failure must rollback all newly added masters as well.
        time(FAIL);
        assertEquals(0L, terms(FAIL));
        var selected = catalog.requireSelection(CLOCK.get());
        var original = selected.catalog();
        var plans = new LinkedHashMap<>(original.plans());
        var bad = new ArrayList<>(plans.get("P01"));
        String duplicate = bad.stream().filter(s -> s.startsWith("WITH inserted AS (INSERT INTO public.bank_account ")).findFirst().orElseThrow();
        bad.add(duplicate.replaceFirst("', id FROM inserted;$", "-ROLLBACK', id FROM inserted;"));
        plans.put("P01", bad);
        var broken = new SignupCatalog.Catalog(original.version(), original.date(), original.sourceAsOf(), false, original.master(), plans);
        var rejected = new SignupCatalog.Selection(broken, SignupSqlGuard.rollingMasters(broken));
        assertThrows(RuntimeException.class, () -> provisioner.createSelected(new SignupInput("RGFAIL", raw, "체험"),
                passwords.encodeForSignup(raw), rejected, "P01", 20));
        assertEquals(0L, count("SELECT count(*) FROM users WHERE login_id='RGFAIL'"));
        assertEquals(0L, terms(FAIL));
        assertEquals(0L, benefits(FAIL));
        assertEquals(8L, count("SELECT count(*) FROM users"));
        assertEquals(originalTerms, jdbc.queryForList("SELECT * FROM product_terms WHERE terms_version NOT LIKE '%-ROLLING-V1-%' ORDER BY id"));
        assertEquals(originalBalances, jdbc.queryForList("SELECT id,balance FROM bank_account WHERE source_account_key !~ '^SG[0-9]+-' ORDER BY id"));

        // 공통 QR과 동일한 prepare/enter 서비스로 독립 브라우저 4개를 발급하고 복구/한도/조회 경계를 검증한다.
        time(FIRST);
        var judgeIds=new java.util.LinkedHashSet<String>();
        for(int i=1;i<=4;i++){
            var prepared=judges.prepare(null);
            var login=judges.enter(prepared.cookie());
            assertTrue(judgeIds.add(login.user().id()));
            assertEquals("심사위원%02d".formatted(i),login.user().name());
            long owner=Long.parseLong(login.user().id().substring(5));
            // Like the later dated test, only align the isolated fixture's creation time:
            // the production INSERT uses PostgreSQL clock_timestamp(), not the test Clock.
            assertEquals(1,jdbc.update("UPDATE public.users SET created_at=? WHERE id=? AND login_id ~ '^J9[A-F0-9]{8}$'",
                    LEGACY_EVENT_TIME,owner));
            assertEquals(login.user().id(),judges.enter(prepared.cookie()).user().id());
            assertEquals(1L,count("SELECT count(*) FROM bank_account WHERE user_id=? AND source_account_key ~ '^SG[0-9]+-P0[1-5]-B001$'",owner));
        }
        assertEquals(ErrorCode.SIGNUP_LIMIT_REACHED,assertThrows(BusinessException.class,
                ()->judges.enter(judges.prepare(null).cookie())).getErrorCode());
        assertEquals(12L,count("SELECT count(*) FROM users"));
        assertEquals(4L,count("""
                SELECT count(*) FROM public.users WHERE login_id ~ '^J9[A-F0-9]{8}$'
                  AND created_at>=? AND created_at<?
                """,LEGACY_EVENT_TIME.minusMinutes(1),LEGACY_EVENT_TIME.plusHours(1)));
        assertEquals(0L,count("""
                SELECT count(*) FROM public.users WHERE login_id ~ '^J9[A-F0-9]{8}$' AND created_at>=?
                """,OffsetDateTime.parse("2026-12-09T05:59:00+09:00")),
                "legacy QR fixtures must not occupy later pre-credit event slots");
        var judgeResponse=mvc.perform(get("/api/v1/internal/admin/users").secure(true)
                .header("Authorization","Bearer "+ADMIN).header("X-Payday-Admin","1")
                .header("Sec-Fetch-Site","same-origin").header("Origin","https://admin.example.invalid")
                .param("size","50"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.judgeEvent.registeredAccounts").value(4))
                .andExpect(jsonPath("$.data.judgeEvent.maxAccounts").value(4)).andReturn().getResponse();
        var result=(Map<?,?>)JSON.readValue(judgeResponse.getContentAsString(StandardCharsets.UTF_8),Map.class).get("data");
        var visible=new java.util.LinkedHashSet<String>();
        for(Object item:(java.util.List<?>)result.get("users")){
            var row=(Map<?,?>)item;
            if(row.get("judge")==null)continue;
            assertEquals("JUDGE",row.get("role"));
            assertTrue(((String)row.get("displayName")).matches("심사위원[0-9]{2}"));
            assertEquals("NO_APPROVED_SOURCE",row.get("payrollStatus"));
            assertEquals("NOT_RECORDED",((Map<?,?>)row.get("judge")).get("analysisStatus"));
            assertEquals(false,((Map<?,?>)row.get("judge")).get("confirmedPlan"));
            visible.add((String)row.get("userId"));
        }
        assertEquals(judgeIds,visible);

        // #217의 기간 미설정 기본값에서도 QR 인증은 유효하지만 관리자 현재 행사 집계는 미확인이다.
        // 격리 테스트 컨텍스트의 해당 설정만 임시로 덮어쓰며 DB 및 다른 권한을 변경하지 않는다.
        String overrideName="isolated-judge-open-window";
        environment.getPropertySources().addFirst(new org.springframework.core.env.MapPropertySource(overrideName,
                Map.of("app.judge.starts-at","1970-01-01T00:00:00Z",
                       "app.judge.ends-at","9999-12-31T23:59:59Z")));
        try {
            assertNull(judges.adminWindow());
            long maxAge=judges.prepare(null).maxAge();
            assertTrue(maxAge>0&&maxAge<=14400L);
            var unbounded=mvc.perform(get("/api/v1/internal/admin/users").secure(true)
                    .header("Authorization","Bearer "+ADMIN).header("X-Payday-Admin","1")
                    .header("Sec-Fetch-Site","same-origin").header("Origin","https://admin.example.invalid")
                    .param("size","50")).andExpect(status().isOk()).andReturn().getResponse();
            var unboundedPage=(Map<?,?>)JSON.readValue(unbounded.getContentAsString(StandardCharsets.UTF_8),Map.class).get("data");
            assertNull(unboundedPage.get("judgeEvent"));
            var stillListed=new java.util.HashSet<String>();
            for(Object item:(java.util.List<?>)unboundedPage.get("users")){
                var row=(Map<?,?>)item;
                assertNull(row.get("judge"));
                if(judgeIds.contains(row.get("userId"))){
                    assertEquals("MEMBER",row.get("role"));
                    assertEquals("NO_APPROVED_SOURCE",row.get("payrollStatus"));
                    stillListed.add((String)row.get("userId"));
                }
            }
            assertEquals(judgeIds,stillListed);
        } finally {
            environment.getPropertySources().remove(overrideName);
        }
        assertNotNull(judges.adminWindow());
        mvc.perform(post("/api/v1/internal/admin/payroll/preview").secure(true)
                .header("Authorization","Bearer "+ADMIN).header("X-Payday-Admin","1")
                .header("Sec-Fetch-Site","same-origin").header("Origin","https://admin.example.invalid")
                .contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(Map.of("scope","SELECTED","userIds",judgeIds.stream().toList()))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.eligibleCount").value(0))
                .andExpect(jsonPath("$.data.ticket").isEmpty());
    }
}
