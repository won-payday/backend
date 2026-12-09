package com.won.payday.mydata;

import com.won.payday.ai.dto.AnalysisRunDtos;
import com.won.payday.ai.service.AnalysisRunStore;
import com.won.payday.ai.service.FinancialPreparationProbe;
import com.won.payday.allocation.service.AllocationPlanReference;
import com.won.payday.execution.service.MockExecutionService;
import com.won.payday.expense.service.SetupReferences;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.mydata.service.MockMydataPolicy;
import com.won.payday.mydata.service.MockSourceReplay;
import com.won.payday.payday.service.CompanyMatchToken;
import com.won.payday.support.ReviewDatabase;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.springframework.data.auditing.AuditingHandler;
import org.springframework.data.auditing.DateTimeProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.MethodOrderer;
import org.springframework.test.context.transaction.TestTransaction;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.ArgumentMatchers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 미래 시연일을 격리 CI에서 사전 검증한다. 오직 테스트의 JdbcTemplate 단일
 * 시계 조회만 대체한다. 실제 PostgreSQL 데이터, 서비스, 트랜잭션 및 HTTP를 사용한다.
 * 모델 응답/작업 실행은 기존 FinancialPreparationProbe의 합성 경로.
 * 인증 시간, 실제 DB/서버 시간, 운영 설정은 바꾸지 않는다.
 */
@SpringBootTest(properties = {
    "spring.jpa.hibernate.ddl-auto=validate", "spring.sql.init.mode=never", "spring.ai.model.chat=none",
    "payday.execution.recovery-delay=PT1H",
    "app.mydata.mock.enabled=true", "app.mydata.mock.terms-version=demo-v1",
    "app.mydata.mock.consent-validity-seconds=86400"
})
@ActiveProfiles("local")
@EnabledIfEnvironmentVariable(named="PAYDAY_DATED_HTTP_TEST",matches="true")
@Transactional
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class DemoDatePostgresIntegrationTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String SENTINEL = "!MOCK_FIXTURE_LOGIN_DISABLED!";
    private static final Set<String> DATES = Set.of("2026-12-06","2026-12-07","2026-12-08","2026-12-09","2026-12-10");
    @MockitoSpyBean JdbcTemplate jdbc;
    @Autowired EntityManager em;
    @Autowired AuditingHandler auditingHandler;
    @Autowired DateTimeProvider auditDateTimeProvider;

    @AfterEach
    void restoreAuditClock() {
        auditingHandler.setDateTimeProvider(auditDateTimeProvider);
    }
    @Autowired WebApplicationContext context;
    @Autowired AnalysisRunStore runs;
    @Autowired MockMydataPolicy policy;
    private MockMvc mvc;
    private String token;

    private static String date() {
        String value = System.getenv("DEMO_DATE");
        if (value == null || !DATES.contains(value)) throw new IllegalStateException("approved review date required");
        return value;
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

    private Map<?,?> data(MockHttpServletRequestBuilder request,int code) throws Exception {
        if (token != null) request.header("Authorization","Bearer "+token);
        String raw = mvc.perform(request).andExpect(status().is(code)).andReturn()
                .getResponse().getContentAsString(StandardCharsets.UTF_8);
        var response = JSON.readValue(raw, Map.class);
        assertEquals(true,response.get("success"));
        return (Map<?,?>)response.get("data");
    }

    private Map<?,?> postData(String path,String key,Map<String,?> body,int code) throws Exception {
        return data(post("/api/v1"+path).header("Idempotency-Key",key)
                .contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body)),code);
    }

    private Map<?,?> putData(String path,Map<String,?> body) throws Exception {
        return data(put("/api/v1"+path).contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(body)),200);
    }

    private Map<?,?> getData(String path) throws Exception { return data(get("/api/v1"+path),200); }
    private static long amount(Map<?,?> row,String key) { return ((Number)row.get(key)).longValue(); }

    private String consent(String institution,List<String> scopes) throws Exception {
        return (String)postData("/consents","date-"+institution,Map.of("institution",institution,"scopes",scopes,
                "accepted",true,"termsVersion","demo-v1"),201).get("consentId");
    }

    /** #58: 기존 날짜별 독립 기대값을 전 고객의 실제 API-13 및 금융 준비에 연결한다. */
    @Test @Order(0)
    void datedAllFiveExistingSalaryRecommendationMatchesIndependentFixture() throws Exception {
        String day = date();
        OffsetDateTime source = OffsetDateTime.parse(day+"T06:00:00+09:00");
        assertEquals("payday_seed_review",jdbc.queryForObject("SELECT current_database()",String.class));
        setTime(source.plusHours(6));
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var dated = independentDate(day);
        var independent = JSON.readTree(new org.springframework.core.io.ClassPathResource(
                "fixtures/verification/v2.1/selected-principal-remaining-expected.json").getContentAsByteArray());
        assertEquals(5,dated.required("people").size());
        assertEquals(5,independent.required("personas").size());
        var seen = new java.util.HashSet<String>();
        // 12/08 확정: 독립 원금 상한·필수 배정액으로 추천 여부를 검산한다.
        final long minimumPrincipalKrw = 200_000L;
        for (var expected : dated.required("people")) {
            String persona = expected.required("id").asText();
            assertTrue(seen.add(persona), "독립 기대값 중복");
            var original = java.util.stream.StreamSupport.stream(independent.required("personas").spliterator(),false)
                    .filter(p -> persona.equals(p.required("id").asText())).findFirst().orElseThrow();
            long salary = expected.required("salaryKrw").asLong();
            long cap = expected.required("selectableMaxKrw").asLong();
            long mandatory = expected.required("mandatoryKrw").asLong();
            long surplus = expected.required("discretionaryKrw").asLong();
            assertEquals(original.required("salary").asLong(),salary,persona);
            assertEquals(original.required("selectableMax").asLong(),cap,persona);
            assertEquals(original.required("mandatory").asLong(),mandatory,persona);
            assertEquals(original.required("discretionary").asLong(),surplus,persona);
            assertEquals(expected.required("alreadySpentSalaryKrw").asLong(),salary-cap,persona);
            String account = persona+"-B001";
            long owner = jdbc.queryForObject("SELECT id FROM users WHERE login_id=?",Long.class,persona);
            String raw = UUID.randomUUID().toString();
            String login = "P01".equals(persona) ? "PAYDAY" : "PAYDAY"+persona.substring(1);
            assertEquals(1,jdbc.update("UPDATE users SET login_id=?,password_hash=? WHERE id=? AND password_hash=?",
                    login,new BCryptPasswordEncoder(12).encode(raw),owner,SENTINEL));
            em.clear();
            token = null;
            token = (String)postData("/auth/login","existing-salary-login-"+persona,
                    Map.of("loginId",login,"password",raw),200).get("accessToken");
            assertNotNull(token,persona);
            var ids = List.of(consent("BANK",List.of("ACCOUNT","TRANSACTION","LOAN")),
                    consent("CARD",List.of("ACCOUNT","BILL","TRANSACTION")),
                    consent("SECURITIES",List.of("ACCOUNT","TRANSACTION","HOLDING")));
            String sync = (String)postData("/syncs","existing-salary-sync-"+persona,Map.of("consentIds",ids),202).get("syncId");
            assertEquals("COMPLETED",getData("/syncs/"+sync).get("state"),persona);
            var recommendation = (Map<?,?>)getData("/assets").get("payrollRecommendation");
            assertNotNull(recommendation,persona);
            assertEquals(account,recommendation.get("salaryAccountRef"),persona);
            putData("/settings/payroll",Map.of("salaryAccountRef",account,"livingAccountRef",account,
                    "employer",recommendation.get("employer"),"payday",recommendation.get("payday"),
                    "notifications",false,"paydayShiftRule","PREVIOUS_BUSINESS_DAY"));
            postData("/onboarding/complete","existing-salary-complete-"+persona,Map.of(),200);
            var home = getData("/dashboard");
            assertNull(home.get("currentSalaryId"),persona);
            String salaryId = (String)home.get("availableSalaryId");
            assertNotNull(salaryId,persona);
            var before = getData("/salaries/"+salaryId);
            assertEquals("ELIGIBLE",before.get("eligibility"),persona);
            assertEquals("NOT_REQUESTED",before.get("allocationRecommendationStatus"),persona);
            assertEquals(salary,amount(before,"amountKrw"),persona);
            assertEquals(cap,amount(before,"selectableMaxKrw"),persona);
            var counts = new LinkedHashMap<String,Long>();
            for (String table : List.of("analysis_session","allocation_plan","finance_access_request",
                    "finance_sync","bank_transaction","payday_notification","payroll_event_receipt"))
                counts.put(table,jdbc.queryForObject("SELECT count(*) FROM "+table,Long.class));
            var preview = getData("/salaries/"+salaryId+"?includeRecommendation=true");
            assertEquals(cap,amount(preview,"selectableMaxKrw"),persona);
            assertEquals(mandatory,amount(preview,"requiredReserveKrw"),persona);
            assertEquals(surplus,amount(preview,"allocatableSurplusKrw"),persona);
            boolean expectedRecommended = cap >= minimumPrincipalKrw && cap >= mandatory;
            String recommendationContext = persona+" (원금 하한 "+minimumPrincipalKrw+"원)";
            assertEquals(expectedRecommended,preview.get("allocationRecommended"),recommendationContext);
            assertEquals(expectedRecommended ? "RECOMMENDED" : cap < minimumPrincipalKrw ? "BELOW_THRESHOLD" : "INSUFFICIENT",
                    preview.get("allocationRecommendationStatus"),recommendationContext);
            assertEquals(preview,getData("/salaries/"+salaryId+"?includeRecommendation=true"),persona);
            assertEquals(before,getData("/salaries/"+salaryId),persona);
            counts.forEach((table,count)->assertEquals(count,jdbc.queryForObject("SELECT count(*) FROM "+table,Long.class),persona+" "+table));
            long deposit = jdbc.queryForObject("""
                    SELECT t.id FROM bank_transaction t JOIN bank_account a ON a.id=t.account_id
                    WHERE a.user_id=? AND t.source_row_key=?
                    """,Long.class,owner,salaryId);
            var prepared = FinancialPreparationProbe.inspect(context,owner,deposit,cap);
            assertNotNull(prepared.fact(),persona);
            assertNull(prepared.shortfallKrw(),persona);
            var facts = (Map<?,?>)prepared.fact().get("facts");
            assertEquals(expected.required("livingKrw").asLong(),amount(facts,"baseline_cash_need_krw"),persona);
            assertEquals(mandatory,amount(facts,"mandatory_need_krw"),persona);
            assertEquals(surplus,amount(prepared.fact(),"discretionary_krw"),persona);
            assertEquals(dated.required("daysToNext").asInt(),prepared.nextPaydayOffset(),persona);
            System.out.printf("FINANCE_CHECK date=%s case=%s salary=%d cap=%d mandatory=%d surplus=%d result=PASS%n",
                    day,persona,salary,cap,mandatory,surplus);
        }
        assertEquals(Set.of("P01","P02","P03","P04","P05"),seen);
    }

    private static tools.jackson.databind.JsonNode independentDate(String day) throws Exception {
        var report = JSON.readTree(java.nio.file.Files.readString(
                java.nio.file.Path.of("docs/seed/v2.1/demo-date/verification.json"),StandardCharsets.UTF_8));
        return java.util.stream.StreamSupport.stream(report.required("dates").spliterator(),false)
                .filter(entry -> day.equals(entry.required("date").asText())).findFirst().orElseThrow();
    }

    @Test @Order(1)
    void datedP01FinancialPreparationSelectionPreviewApplyAndDashboard() throws Exception {
        verifyDatedP01(false,false);
    }

    @Test @Order(2)
    void datedP01DirectInvestmentApplyApproveAndExecutionCheck() throws Exception {
        verifyDatedP01(true,false);
    }

    @Test @Order(3)
    @EnabledIfEnvironmentVariable(named="PAYDAY_DATED_EXECUTION_COMMIT_TEST",matches="true")
    void datedP01CommittedExecutionRefreshAndReconnect() throws Exception {
        // CI는 격리 DB의 초기 archive를 먼저 보존하고 이 테스트 직후 복원/검증한다.
        assertEquals("payday_seed_review",jdbc.queryForObject("SELECT current_database()",String.class));
        verifyDatedP01(true,true);
    }

    @Test @Order(0)
    void datedQuoteExpiryRejectsPendingAnswerAndRestart() throws Exception {
        verifyDatedP01(false,false,1);
    }

    @Test @Order(0)
    void datedQuoteExpiryRejectsPublishedCandidateSelectionAndApply() throws Exception {
        verifyDatedP01(false,false,2);
    }

    @Test @Order(0)
    void datedP01ExactMandatoryPrincipal() throws Exception {
        verifyDatedP01(false,false,0,2_050_000L);
    }

    @Test @Order(0)
    void datedP01OneWonDiscretionaryPrincipal() throws Exception {
        verifyDatedP01(false,false,0,2_050_001L);
    }

    private void verifyDatedP01(boolean directInvestment,boolean execute) throws Exception {
        verifyDatedP01(directInvestment,execute,0);
    }

    private void verifyDatedP01(boolean directInvestment,boolean execute,int expiryCase) throws Exception {
        verifyDatedP01(directInvestment,execute,expiryCase,null);
    }

    private void verifyDatedP01(boolean directInvestment,boolean execute,int expiryCase,Long boundaryPrincipal) throws Exception {
        String day = date();
        LocalDate today = LocalDate.parse(day);
        String credited = "2026-12-06".equals(day) ? "2026-12-04" : day;
        LocalDate next = LocalDate.parse(switch (day) {
            case "2026-12-06" -> "2027-01-06";
            case "2026-12-07" -> "2027-01-07";
            default -> "2027-01-08";
        });
        OffsetDateTime source = OffsetDateTime.parse(day+"T06:00:00+09:00");
        assertEquals("payday_seed_review",jdbc.queryForObject("SELECT current_database()",String.class));
        assertEquals(5L,jdbc.queryForObject("SELECT count(*) FROM users WHERE password_hash=?",Long.class,SENTINEL));
        assertEquals(78L,jdbc.queryForObject("SELECT count(*) FROM finance_sync WHERE data_as_of=?",Long.class,source));
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM allocation_plan",Long.class));

        // Unmodified real DB clock: do not mistake a future seed for an already usable source.
        OffsetDateTime real = jdbc.queryForObject("SELECT pg_catalog.clock_timestamp()",
                (rs,n)->rs.getObject(1,OffsetDateTime.class));
        if (real.isBefore(source)) assertThrows(BusinessException.class,()->policy.requireEnabled(real));
        else assertTrue(source.isEqual(policy.requireEnabled(real)));

        // Scoped Mockito spy only: all other JDBC calls continue to hit real PostgreSQL.
        OffsetDateTime simulated = source.plusHours(6);
        setTime(simulated);
        assertTrue(source.isEqual(policy.requireEnabled(simulated)),"DB date without runtime property");
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        long owner = jdbc.queryForObject("SELECT id FROM users WHERE login_id='P01'",Long.class);
        String raw = UUID.randomUUID().toString();
        String hash = new BCryptPasswordEncoder(12).encode(raw);
        assertEquals(1,jdbc.update("UPDATE users SET login_id='PAYDAY',password_hash=? WHERE id=? AND password_hash=?",
                hash,owner,SENTINEL));
        em.clear();
        var auth = postData("/auth/login","date-login",Map.of("loginId","PAYDAY","password",raw),200);
        token = (String)auth.get("accessToken");
        assertNotNull(token);
        var ids = List.of(consent("BANK",List.of("ACCOUNT","TRANSACTION","LOAN")),
                consent("CARD",List.of("ACCOUNT","BILL","TRANSACTION")),
                consent("SECURITIES",List.of("ACCOUNT","TRANSACTION","HOLDING")));
        String sync = (String)postData("/syncs","date-sync",Map.of("consentIds",ids),202).get("syncId");
        assertEquals("COMPLETED",getData("/syncs/"+sync).get("state"));
        var assets=getData("/assets");
        var recommendation=(Map<?,?>)assets.get("payrollRecommendation");
        assertNotNull(recommendation,"dated salary recommendation required");
        assertEquals("P01-B001",recommendation.get("salaryAccountRef"));
        assertEquals("모의회사 P01",recommendation.get("employer"));
        assertEquals(today.getDayOfMonth(),((Number)recommendation.get("payday")).intValue());
        assertEquals(4,((Number)recommendation.get("sampleCount")).intValue());
        var account=((List<?>)assets.get("accounts")).stream().map(v->(Map<?,?>)v)
                .filter(v->"P01-B001".equals(v.get("accountRef"))).findFirst().orElseThrow();
        assertEquals("우리 급여통장",account.get("label"));
        assertEquals("****4821",account.get("maskedNumber"));
        putData("/settings/payroll",Map.of("salaryAccountRef",recommendation.get("salaryAccountRef"),
                "livingAccountRef","P01-B001","employer",recommendation.get("employer"),
                "payday",recommendation.get("payday"),"notifications",false,
                "paydayShiftRule","PREVIOUS_BUSINESS_DAY"));
        assertEquals(CompanyMatchToken.of("모의회사 P01"),jdbc.queryForObject(
                "SELECT company_match_token FROM payday_setting WHERE user_id=?",String.class,owner));
        postData("/onboarding/complete","date-onboarding",Map.of(),200);
        var home = getData("/dashboard");
        assertEquals(false,home.get("hasPlan"));
        assertTrue(home.containsKey("currentSalaryId"));
        assertNull(home.get("currentSalaryId"));
        String salaryId = (String)home.get("availableSalaryId");
        assertNotNull(salaryId);
        var salary = getData("/salaries/"+salaryId);
        assertEquals(credited,salary.get("creditedDate"));
        assertEquals("ELIGIBLE",salary.get("eligibility"));
        assertEquals(3200000L,amount(salary,"amountKrw"));
        assertEquals(3100000L,amount(salary,"selectableMaxKrw"));
        assertEquals("NOT_REQUESTED", salary.get("allocationRecommendationStatus"));
        assertEquals(Boolean.FALSE, salary.get("allocationRecommended"));
        if (!directInvestment && !execute && expiryCase == 0) {
            // 독립 날짜별 검산: 생활 125만 + 대출 50만 + 적금 자동납입 30만 + 증권 정기이체 0원.
            // 공통 분석 결과를 기대값으로 재사용하지 않고 실제 GET에서 205만/105만을 각각 확인한다.
            long sessionsBefore = jdbc.queryForObject("SELECT count(*) FROM analysis_session WHERE user_id=?",Long.class,owner);
            var preview = getData("/salaries/"+salaryId+"?includeRecommendation=true");
            assertEquals(3_100_000L,amount(preview,"selectableMaxKrw"));
            assertEquals(2_050_000L,amount(preview,"requiredReserveKrw"));
            assertEquals(1_050_000L,amount(preview,"allocatableSurplusKrw"));
            assertEquals("RECOMMENDED",preview.get("allocationRecommendationStatus"));
            assertEquals(Boolean.TRUE,preview.get("allocationRecommended"));
            assertEquals(sessionsBefore,jdbc.queryForObject("SELECT count(*) FROM analysis_session WHERE user_id=?",Long.class,owner));
        }
        long deposit = jdbc.queryForObject("""
                SELECT t.id FROM bank_transaction t JOIN bank_account a ON a.id=t.account_id
                WHERE a.user_id=? AND t.source_row_key=?
                """,Long.class,owner,salaryId);
        if (boundaryPrincipal != null) {
            verifyPrincipalBoundary(owner,salaryId,deposit,boundaryPrincipal);
            return;
        }
        var prepared = FinancialPreparationProbe.inspect(context,owner,deposit,3100000L);
        assertNotNull(prepared.fact(),"dated source must prepare real server facts");
        var facts = (Map<?,?>)prepared.fact().get("facts");
        assertEquals(2050000L,amount(facts,"mandatory_need_krw"));
        assertEquals(1250000L,amount(facts,"baseline_cash_need_krw"));
        assertEquals(1050000L,amount(prepared.fact(),"discretionary_krw"));
        assertEquals((int)ChronoUnit.DAYS.between(today,next),prepared.nextPaydayOffset());
        var comparison=(Map<?,?>)prepared.analyzePayload().get("context");
        assertEquals(prepared.nextPaydayOffset().longValue(),amount(comparison,"comparison_end_day"));
        for(var role:prepared.preparePayloads())
            assertEquals(prepared.nextPaydayOffset().longValue(),amount((Map<?,?>)role.get("context"),"comparison_end_day"));
        FinancialPreparationProbe.assertDatedSavingEffectRejected(context,owner,deposit,3100000L);
        // Q001 발행/실행일은 당일이지만 최소 부분상환금은 미확인이다. 견적이 있다고 상환을 허용하지 않는다.
        assertEquals(today,jdbc.queryForObject("""
                SELECT q.execution_date FROM loan_repayment_quote q JOIN loan l ON l.id=q.loan_id
                WHERE l.user_id=? AND q.quote_key='Q001'
                """,LocalDate.class,owner));
        long fee=switch(day) { case "2026-12-06" -> 4922L; case "2026-12-07" -> 4916L; default -> 4909L; };
        assertEquals(1000000L+fee,jdbc.queryForObject("""
                SELECT q.total_debit_amount FROM loan_repayment_quote q JOIN loan l ON l.id=q.loan_id
                WHERE l.user_id=? AND q.quote_key='Q001' AND q.quote_as_of=? AND q.quote_valid_until=?
                """,Long.class,owner,source,source.withHour(23).withMinute(59).withSecond(59)));
        assertNull(jdbc.queryForObject("""
                SELECT l.minimum_partial_repayment FROM loan_repayment_quote q JOIN loan l ON l.id=q.loan_id
                WHERE l.user_id=? AND q.quote_key='Q001'
                """,Long.class,owner));
        assertTrue(((List<?>)prepared.fact().get("options")).stream().map(x->(Map<?,?>)x)
                .noneMatch(x->"EXTRA_REPAYMENT".equals(x.get("purpose"))));
        var cash = (Map<?,?>)prepared.analyzePayload().get("cashflow");
        assertEquals(3,((List<?>)cash.get("completed_salary_cycles")).size());
        assertEquals(2,((List<?>)cash.get("variable_plan_choices")).size());

        if(expiryCase!=0) {
            verifyQuoteExpiry(owner,salaryId,source,expiryCase==2);
            return;
        }

        var created = postData("/runs","date-create",Map.of("salaryId",salaryId,"principalKrw",3100000L),201);
        UUID id = UUID.fromString((String)created.get("runId"));
        String path = "/runs/"+id;
        var lease = runs.start(owner,id,"date-start",new AnalysisRunDtos.RunInput(0,1L)).lease();
        var question = FinancialPreparationProbe.pausePriorityVariableQuestion(context,runs,lease);
        assertEquals("COMMON",question.askedBy());
        assertEquals("NEEDS_INPUT",getData(path).get("state"));
        var answer = new LinkedHashMap<String,Object>();
        answer.put("revision",lease.revision()); answer.put("factPackVersion",null);
        answer.put("answerType","SKIP"); answer.put("globalApplicationConfirmed",false);
        var resumed = runs.answer(owner,id,question.questionId(),"date-skip",
                AnalysisRunDtos.AnswerInput.fromJson(answer)).lease();
        assertNotNull(resumed);
        if(directInvestment) FinancialPreparationProbe.publishForSelectionWithDirectInvestment(context,runs,resumed);
        else FinancialPreparationProbe.publishForSelection(context,runs,resumed);
        assertEquals("READY",getData(path).get("state"));
        var cards = (List<?>)getData(path+"/candidates").get("candidates");
        assertEquals(3,cards.size());
        // 12/07 모의 약정: 30만원 정상 자동이체 11회 인정 가정.
        // 독립 날짜별 Decimal 검산(verify_demo_date_finance.py)에서 확인한 세전 조건부 차액.
        long expectedBonus = independentDate(day).required("saving").required("freeConditionalBonusIncrementKrw").asLong();
        for (var rawCard:cards) {
            var savingLines=((List<?>)((Map<?,?>)rawCard).get("lines")).stream()
                    .map(x->(Map<?,?>)x).filter(x->"SAVING_DEPOSIT".equals(x.get("purpose"))
                            &&"KEEP".equals(x.get("timing"))).toList();
            assertEquals(1,savingLines.size());
            var savingLine=savingLines.getFirst();
            assertEquals(300000L,amount(savingLine,"amountKrw"));
            var bonus=((List<?>)savingLine.get("effects")).stream().map(x->(Map<?,?>)x)
                    .filter(x->"BONUS_INTEREST".equals(x.get("metric"))).toList();
            assertEquals(1,bonus.size(),"승인된 모의 약정의 11회 조건부 우대 차액");
            assertEquals(expectedBonus,amount(bonus.getFirst(),"amountKrw"));
            assertEquals("CONDITIONAL",bonus.getFirst().get("certainty"));
            assertEquals("PRE_TAX",bonus.getFirst().get("taxBasis"));
        }
        for (Object cardRaw:cards) {
            var candidate=(Map<?,?>)cardRaw;
            assertInstanceOf(List.class,candidate.get("advantages"));
            assertFalse(((List<?>)candidate.get("premises")).isEmpty());
            assertNotNull(candidate.get("finalReason"));
            assertFalse(candidate.get("finalReason").toString().isBlank());
        }
        var card = directInvestment?cards.stream().map(x->(Map<?,?>)x)
                .filter(x->"DOOJI".equals(x.get("role"))).findFirst().orElseThrow():(Map<?,?>)cards.getFirst();
        String candidateId = (String)card.get("candidateId");
        putData(path+"/selection",Map.of("candidateId",candidateId,"revision",1L,"factPackVersion",1L,"planVersion",0));
        Map<?,?> plan;
        if(directInvestment) {
            var nowLine=((List<?>)card.get("lines")).stream().map(x->(Map<?,?>)x)
                    .filter(x->"SECURITIES_DEPOSIT".equals(x.get("purpose")) && "NOW".equals(x.get("timing")))
                    .findFirst().orElseThrow();
            assertEquals(day,nowLine.get("executionDate"));
            assertTrue(amount(nowLine,"amountKrw")>0 && amount(nowLine,"amountKrw")<=1050000L);
            var expectedScore=expectedDepositScore(amount(nowLine,"amountKrw"));
            assertScore(expectedScore,card.get("postDepositScore"));
            var effects=((List<?>)nowLine.get("effects")).stream().map(x->(Map<?,?>)x).toList();
            assertEquals(1,effects.size());
            assertEquals("POST_DEPOSIT_SCORE",effects.getFirst().get("metric"));
            assertScore(expectedScore,effects.getFirst().get("score"));
            assertTrue(card.get("finalReason").toString().contains("직접 증권계좌 입금"));
            assertTrue(card.get("finalReason").toString().contains("실제 매수 아님"));
            assertNull(card.get("hypotheticalPurchaseScore"));
            if (!execute) {
                // 실제 API-20 검산 및 저장/재조회, 적용까지 동일 입금 효과를 유지한다.
                // 기존 원금을 그대로 사용하는 유효 수정이므로 별도 차액 재배정은 필요하지 않다.
                var pending=runs.revise(owner,id,"date-investment-preview",AnalysisRunDtos.EditInput.fromJson(
                        Map.of("planVersion",0,"revision",1L,"factPackVersion",1L,"items",List.of(
                                Map.of("lineId",nowLine.get("lineId"),"amountKrw",nowLine.get("amountKrw"),
                                        "executionDate",nowLine.get("executionDate"))))));
                assertNotNull(pending.lease());
                assertTrue(FinancialPreparationProbe.finishSelectionRevision(context,runs,pending.lease()));
                var impact=(Map<?,?>)getData(path).get("impact");
                assertEquals(true,impact.get("executable"));
                assertScore(expectedScore,impact.get("originalPostDepositScore"));
                assertScore(expectedScore,impact.get("editedPostDepositScore"));
                assertEquals(card.get("lines"),impact.get("original"));
                assertEquals(card.get("lines"),impact.get("edited"));
                plan=postData(path+"/apply","date-apply",Map.of("salaryId",salaryId,"revision",2L,
                        "factPackVersion",1L,"expectedPlanVersion",0,"candidateId",candidateId,
                        "source","PREVIEW","previewId",impact.get("previewId")),200);
            } else {
                plan=postData(path+"/apply","date-apply",Map.of("salaryId",salaryId,"revision",1L,
                        "factPackVersion",1L,"expectedPlanVersion",0,"candidateId",candidateId,"source","CANDIDATE"),200);
            }
        } else {
            var living = (Map<?,?>)((List<?>)card.get("lines")).stream()
                    .filter(x->"LIVING".equals(((Map<?,?>)x).get("category"))).findFirst().orElseThrow();
            var line = new LinkedHashMap<String,Object>();
            line.put("lineId",living.get("lineId")); line.put("amountKrw",living.get("amountKrw"));
            line.put("executionDate",living.get("executionDate"));
            var pending = runs.revise(owner,id,"date-preview",AnalysisRunDtos.EditInput.fromJson(
                    Map.of("planVersion",0,"revision",1L,"factPackVersion",1L,"items",List.of(line))));
            assertNotNull(pending.lease());
            assertTrue(FinancialPreparationProbe.finishSelectionRevision(context,runs,pending.lease()));
            var impact = (Map<?,?>)getData(path).get("impact");
            assertEquals(true,impact.get("executable"));
            plan = postData(path+"/apply","date-apply",Map.of("salaryId",salaryId,"revision",2L,
                    "factPackVersion",1L,"expectedPlanVersion",0,"candidateId",candidateId,
                    "source","PREVIEW","previewId",impact.get("previewId")),200);
        }
        assertEquals("READY_FOR_CONFIRMATION",plan.get("status"));
        assertEquals(3100000L,amount(plan,"principalKrw"));
        assertEquals(0L,amount(plan,"unallocatedKrw"));
        assertEquals(0L,jdbc.queryForObject("SELECT unallocated_amount FROM allocation_plan WHERE user_id=?",Long.class,owner));
        assertEquals(next,jdbc.queryForObject("SELECT next_payday FROM allocation_plan WHERE user_id=?",LocalDate.class,owner));
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM analysis_session WHERE id=?",Long.class,id));
        assertEquals(3100000L,jdbc.queryForObject("""
                SELECT sum(i.planned_amount) FROM allocation_item i JOIN allocation_plan p ON p.id=i.plan_id
                WHERE p.user_id=?
                """,Long.class,owner));
        var appliedHome=getData("/dashboard");
        assertEquals(true,appliedHome.get("hasPlan"));
        String planPath="/plans/"+plan.get("planId");
        var detail=getData(planPath);
        assertEquals(0L,((Number)((Map<?,?>)detail.get("plan")).get("unallocatedKrw")).longValue());
        assertFalse(((List<?>)detail.get("latest")).isEmpty());
        assertEquals(List.of(),detail.get("approvalQuotes"),"정상 P01은 미확인 대출 조건으로 추가 상환 제외");
        long bankBalance=jdbc.queryForObject("SELECT balance FROM bank_account WHERE user_id=? AND source_account_key='P01-B001'",Long.class,owner);
        long securitiesBalance=jdbc.queryForObject("SELECT cash_balance FROM securities_account WHERE user_id=? AND source_account_key='P01-SEC001'",Long.class,owner);
        long bankTransactions=jdbc.queryForObject("SELECT count(*) FROM bank_transaction",Long.class);
        var approvalRequest=Map.of("planVersion",plan.get("version"),"confirmed",true,"confirmedQuotes",List.of());
        var approved=postData(planPath+"/approvals","date-approve",approvalRequest,201);
        assertEquals(plan.get("planId"),approved.get("planId"));
        assertEquals(amount(plan,"version"),amount(approved,"planVersion"));
        assertEquals(approved,postData(planPath+"/approvals","date-approve",approvalRequest,200));
        assertEquals("APPROVED",((Map<?,?>)getData(planPath).get("plan")).get("status"));
        var approvedLines=((List<?>)approved.get("items")).stream().map(x->(Map<?,?>)x).toList();
        var keep=approvedLines.stream().filter(x->"KEEP".equals(x.get("timing"))).findFirst().orElseThrow();
        var blocked=postData(planPath+"/items/"+keep.get("lineId")+"/execution-check","date-keep-check",
                Map.of("approvalId",approved.get("approvalId"),"planVersion",approved.get("planVersion"),
                        "requestedKrw",keep.get("amountKrw")),200);
        assertEquals("BLOCKED",blocked.get("status"));
        assertNull(blocked.get("checkRef"));
        // #191: AI 호출/리포트 없는 날짜별 실제 적용·승인·KEEP 차단 후 API-24 재조회.
        // 승인/차단만으로 생활비 및 실제 금융 상태가 달라지면 안 된다.
        var approvedHome=getData("/dashboard");
        assertEquals(true,approvedHome.get("hasPlan"));
        for(String field:List.of("reservedKrw","spentKrw","remainingLivingKrw","pending"))
            assertEquals(appliedHome.get(field),approvedHome.get(field),field);
        assertEquals(approvedHome,getData("/dashboard"));
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM allocation_execution",Long.class));
        if(directInvestment) {
            var direct=approvedLines.stream().filter(x->"NOW".equals(x.get("timing"))
                    && "SECURITIES_DEPOSIT".equals(x.get("purpose"))).findFirst().orElseThrow();
            assertTrue(((List<?>)appliedHome.get("pending")).stream().map(x->(Map<?,?>)x)
                    .anyMatch(item->direct.get("lineId").equals(item.get("lineId"))),
                    "직접 증권 입금 항목은 적용 직후 대시보드 pending에 표시되어야 한다");
            assertEquals(day,direct.get("executionDate"));
            assertEquals(amount(direct,"amountKrw"),amount(direct,"executionTotalKrw"));
            String checkPath=planPath+"/items/"+direct.get("lineId")+"/execution-check";
            var request=Map.of("approvalId",approved.get("approvalId"),"planVersion",approved.get("planVersion"),
                    "requestedKrw",direct.get("executionTotalKrw"));
            var ready=postData(checkPath,"date-ready",request,200);
            assertEquals("READY",ready.get("status"));
            assertEquals(amount(direct,"amountKrw"),amount(ready,"remainingKrw"));
            assertEquals(amount(direct,"amountKrw"),amount(ready,"currentlyExecutableKrw"));
            String checkRef=(String)ready.get("checkRef");
            assertNotNull(checkRef);
            assertEquals(32,Base64.getUrlDecoder().decode(checkRef).length);
            assertEquals(simulated.plusMinutes(5).toInstant(),OffsetDateTime.parse((String)ready.get("expiresAt")).toInstant());
            assertEquals(MockSourceReplay.sha256(checkRef),jdbc.queryForObject("""
                    SELECT c.token_hash FROM execution_check c JOIN allocation_plan p ON p.id=c.plan_id
                    WHERE p.user_id=?
                    """,String.class,owner));
            // 다음 날(동의 유효기간 안)에 READY 미발급, 이전 확인값 폐기.
            setTime(simulated.plusHours(13));
            var wrongDay=postData(checkPath,"date-wrong-day",request,200);
            assertEquals("BLOCKED",wrongDay.get("status"));
            assertNull(wrongDay.get("checkRef"));
            assertEquals("EXECUTION_DATE_NOT_READY",((Map<?,?>)((List<?>)wrongDay.get("issues")).getFirst()).get("code"));
            setTime(simulated);
        } else {
            assertTrue(approvedLines.stream().allMatch(x->"KEEP".equals(x.get("timing"))));
        }
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM execution_check",Long.class));
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM allocation_execution",Long.class));
        assertEquals(bankBalance,jdbc.queryForObject("SELECT balance FROM bank_account WHERE user_id=? AND source_account_key='P01-B001'",Long.class,owner));
        assertEquals(securitiesBalance,jdbc.queryForObject("SELECT cash_balance FROM securities_account WHERE user_id=? AND source_account_key='P01-SEC001'",Long.class,owner));
        assertEquals(bankTransactions,jdbc.queryForObject("SELECT count(*) FROM bank_transaction",Long.class));
        var dec = (List<?>)getData("/calendar?month=2026-12").get("entries");
        assertTrue(dec.stream().map(x->(Map<?,?>)x).anyMatch(e->credited.equals(e.get("date"))
                && "급여 입금".equals(e.get("label")) && "POSTED".equals(e.get("state"))));
        var jan = (List<?>)getData("/calendar?month=2027-01").get("entries");
        assertTrue(jan.stream().map(x->(Map<?,?>)x).anyMatch(e->next.toString().equals(e.get("date"))
                && "급여 입금 예정".equals(e.get("label"))));
        if(execute) {
            var direct=approvedLines.stream().filter(x->"NOW".equals(x.get("timing"))
                    && "SECURITIES_DEPOSIT".equals(x.get("purpose"))).findFirst().orElseThrow();
            long total=amount(direct,"amountKrw");
            assertTrue(total>=2);
            // 접수/실행 REQUIRES_NEW가 실제로 독립 커밋하는 것을 확인한다.
            TestTransaction.flagForCommit(); TestTransaction.end();
            verifyCommitted(owner,raw,day,source,simulated,planPath,direct,approved,bankBalance,securitiesBalance,bankTransactions,total);
        }
    }

    /** 독립 P01 날짜별 기대값: 생활 125만, 대출 50만, 적금 30만, 정기 증권 0. */
    private void verifyPrincipalBoundary(long owner,String salaryId,long deposit,long principal) throws Exception {
        final long mandatory = 2_050_000L;
        final long cap = 3_100_000L;
        long surplus = principal - mandatory;
        var shortage = FinancialPreparationProbe.inspect(context,owner,deposit,mandatory-1);
        assertNull(shortage.fact());
        assertEquals(1L,shortage.shortfallKrw());
        for (long budget : new long[]{mandatory,mandatory+1,mandatory+199_999L,cap}) {
            var prepared = FinancialPreparationProbe.inspect(context,owner,deposit,budget);
            assertNotNull(prepared.fact(),"principal="+budget);
            assertNull(prepared.shortfallKrw());
            assertEquals(mandatory,amount((Map<?,?>)prepared.fact().get("facts"),"mandatory_need_krw"));
            assertEquals(budget-mandatory,amount(prepared.fact(),"discretionary_krw"));
        }

        var created = postData("/runs","boundary-create",Map.of("salaryId",salaryId,"principalKrw",principal),201);
        UUID id = UUID.fromString((String)created.get("runId"));
        String path = "/runs/"+id;
        var lease = runs.start(owner,id,"boundary-start",new AnalysisRunDtos.RunInput(0,1L)).lease();
        assertNotNull(lease);
        // 최대 전망은 원금을 초과하므로 공통 변동생활비 질문을 발급하지 않는다.
        FinancialPreparationProbe.publishForSelection(context,runs,lease);
        assertEquals("READY",getData(path).get("state"));
        var cards = ((List<?>)getData(path+"/candidates").get("candidates")).stream().map(x->(Map<?,?>)x).toList();
        assertEquals(3,cards.size());
        assertEquals(3L,cards.stream().map(c->c.get("candidateId")).distinct().count());
        for (var card : cards) {
            assertEquals("VALID",card.get("validationStatus"));
            assertEquals(principal,amount(card,"totalNewAllocationKrw"));
            var lines = ((List<?>)card.get("lines")).stream().map(x->(Map<?,?>)x).toList();
            assertEquals(principal,lines.stream().mapToLong(x->amount(x,"amountKrw")).sum());
            assertEquals(1_250_000L,lines.stream().filter(x->"LIVING".equals(x.get("category"))).mapToLong(x->amount(x,"amountKrw")).sum());
            assertEquals(500_000L,lines.stream().filter(x->"REQUIRED_DEBT".equals(x.get("category"))).mapToLong(x->amount(x,"amountKrw")).sum());
            assertEquals(300_000L,lines.stream().filter(x->"SAVING".equals(x.get("category"))).mapToLong(x->amount(x,"amountKrw")).sum());
            var cash = lines.stream().filter(x->"EXTRA_CASH".equals(x.get("category"))).toList();
            assertEquals(surplus==0?0:1,cash.size());
            assertEquals(surplus,cash.stream().mapToLong(x->amount(x,"amountKrw")).sum());
            assertTrue(lines.stream().allMatch(x->"KEEP".equals(x.get("timing"))));
        }
        var card = cards.getFirst();
        String candidateId = (String)card.get("candidateId");
        putData(path+"/selection",Map.of("candidateId",candidateId,"revision",1L,"factPackVersion",1L,"planVersion",0));
        var living = ((List<?>)card.get("lines")).stream().map(x->(Map<?,?>)x)
                .filter(x->"LIVING".equals(x.get("category"))).findFirst().orElseThrow();
        var line = new LinkedHashMap<String,Object>();
        line.put("lineId",living.get("lineId")); line.put("amountKrw",living.get("amountKrw"));
        line.put("executionDate",living.get("executionDate"));
        var pending = runs.revise(owner,id,"boundary-preview",AnalysisRunDtos.EditInput.fromJson(
                Map.of("planVersion",0,"revision",1L,"factPackVersion",1L,"items",List.of(line))));
        assertNotNull(pending.lease());
        assertTrue(FinancialPreparationProbe.finishSelectionRevision(context,runs,pending.lease()));
        var impact = (Map<?,?>)getData(path).get("impact");
        assertEquals(true,impact.get("executable"));
        assertEquals(List.of(),impact.get("changes"));
        var plan = postData(path+"/apply","boundary-apply",Map.of("salaryId",salaryId,"revision",2L,
                "factPackVersion",1L,"expectedPlanVersion",0,"candidateId",candidateId,
                "source","PREVIEW","previewId",impact.get("previewId")),200);
        assertEquals("READY_FOR_CONFIRMATION",plan.get("status"));
        assertEquals(principal,amount(plan,"principalKrw"));
        assertEquals(cap-principal,amount(plan,"unallocatedKrw"));
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM analysis_session WHERE id=?",Long.class,id));
        assertEquals(principal,jdbc.queryForObject("""
                SELECT sum(i.planned_amount) FROM allocation_item i JOIN allocation_plan p ON p.id=i.plan_id
                WHERE p.user_id=?
                """,Long.class,owner));
        String planPath = "/plans/"+plan.get("planId");
        var before = getData("/dashboard");
        assertEquals(true,before.get("hasPlan"));
        long balance = jdbc.queryForObject("SELECT balance FROM bank_account WHERE user_id=? AND source_account_key='P01-B001'",Long.class,owner);
        long transactions = jdbc.queryForObject("SELECT count(*) FROM bank_transaction",Long.class);
        var approval = postData(planPath+"/approvals","boundary-approve",
                Map.of("planVersion",plan.get("version"),"confirmed",true,"confirmedQuotes",List.of()),201);
        var approved = ((List<?>)approval.get("items")).stream().map(x->(Map<?,?>)x).toList();
        assertFalse(approved.isEmpty());
        assertTrue(approved.stream().allMatch(x->"KEEP".equals(x.get("timing"))));
        for (var item : approved) {
            var blocked = postData(planPath+"/items/"+item.get("lineId")+"/execution-check",
                    "boundary-keep-"+item.get("lineId"),Map.of("approvalId",approval.get("approvalId"),
                            "planVersion",approval.get("planVersion"),"requestedKrw",item.get("amountKrw")),200);
            assertEquals("BLOCKED",blocked.get("status"));
            assertNull(blocked.get("checkRef"));
        }
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM execution_check",Long.class));
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM allocation_execution",Long.class));
        assertEquals(balance,jdbc.queryForObject("SELECT balance FROM bank_account WHERE user_id=? AND source_account_key='P01-B001'",Long.class,owner));
        assertEquals(transactions,jdbc.queryForObject("SELECT count(*) FROM bank_transaction",Long.class));
        var after = getData("/dashboard");
        assertEquals(true,after.get("hasPlan"));
        for (String field : List.of("reservedKrw","spentKrw","remainingLivingKrw","pending"))
            assertEquals(before.get(field),after.get(field),field);
        var detail = getData(planPath);
        assertEquals("APPROVED",((Map<?,?>)detail.get("plan")).get("status"));
        assertEquals(cap-principal,amount((Map<?,?>)detail.get("plan"),"unallocatedKrw"));
        assertTrue(((List<?>)getData("/plans").get("items")).stream().map(x->(Map<?,?>)x)
                .anyMatch(x->plan.get("planId").equals(x.get("planId"))));
    }

    /** 실제 PostgreSQL 견적은 수정하지 않고 시연일의 DB 관측 시각만 경계로 이동한다. */
    private void verifyQuoteExpiry(long owner,String salaryId,OffsetDateTime source,boolean ready) throws Exception {
        var deadline=source.withHour(23).withMinute(59).withSecond(59);
        setTime(deadline.minusSeconds(60));
        var created=runs.create(owner,"expiry-create",new AnalysisRunDtos.SessionInput(salaryId,3100000L));
        UUID id=created.response().runId();
        var lease=runs.start(owner,id,"expiry-start",new AnalysisRunDtos.RunInput(0,1L)).lease();
        assertNotNull(lease);
        var question=FinancialPreparationProbe.pausePriorityVariableQuestion(context,runs,lease);
        var skip=new AnalysisRunDtos.AnswerInput(lease.revision(),null,AnalysisRunDtos.AnswerType.SKIP,null,null,false);
        String candidateId=null;
        if(ready) {
            var resumed=runs.answer(owner,id,question.questionId(),"expiry-answer",skip).lease();
            assertNotNull(resumed);
            FinancialPreparationProbe.publishForSelectionWithDirectInvestment(context,runs,resumed);
            var candidate=runs.candidates(owner,id).candidates().stream()
                    .filter(card->"DOOJI".equals(card.get("role"))).findFirst().orElseThrow();
            // 실제 효과를 공개한 후보도 #141의 견적 만료 이후에는 조회·선택·적용할 수 없다.
            assertNotNull(candidate.get("postDepositScore"));
            candidateId=(String)candidate.get("candidateId");
            runs.select(owner,id,new AnalysisRunDtos.SelectInput(candidateId,1L,1L,0));
        }
        setTime(deadline.minusNanos(1000));
        assertEquals(ready?"READY":"NEEDS_INPUT",runs.get(owner,id).state());
        if(ready) assertEquals(3,runs.candidates(owner,id).candidates().size());
        setTime(deadline);
        var expired=runs.get(owner,id);
        assertEquals("NEEDS_REANALYSIS",expired.state());
        assertNull(expired.currentQuestion());
        assertTrue(expired.speeches().isEmpty());
        assertNull(expired.impact());
        var codes=com.won.payday.global.exception.ErrorCode.STALE_VERSION;
        assertEquals(codes,assertThrows(BusinessException.class,
                ()->runs.start(owner,id,"expiry-retry",new AnalysisRunDtos.RunInput(0,1L))).getErrorCode());
        if(!ready) {
            assertEquals(codes,assertThrows(BusinessException.class,
                    ()->runs.answer(owner,id,question.questionId(),"expiry-answer",skip)).getErrorCode());
        } else {
            String chosen=candidateId;
            assertEquals(com.won.payday.global.exception.ErrorCode.RUN_NOT_READY,assertThrows(BusinessException.class,
                    ()->runs.candidates(owner,id)).getErrorCode());
            assertEquals(codes,assertThrows(BusinessException.class,()->runs.select(owner,id,
                    new AnalysisRunDtos.SelectInput(chosen,1L,1L,0))).getErrorCode());
            var apply=new com.won.payday.ai.dto.AnalysisFinalizationDtos.ApplyInput(salaryId,1L,1L,0,chosen,
                    com.won.payday.ai.dto.AnalysisFinalizationDtos.Source.CANDIDATE,null);
            var finalization=context.getBean(com.won.payday.ai.service.AnalysisFinalizationService.class);
            assertEquals(com.won.payday.global.exception.ErrorCode.APPLY_CONFLICT,assertThrows(BusinessException.class,
                    ()->finalization.apply(owner,id,apply)).getErrorCode());
        }
        setTime(deadline.plusNanos(1000));
        assertEquals("NEEDS_REANALYSIS",runs.get(owner,id).state());
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM allocation_plan WHERE user_id=?",Long.class,owner));
    }

    private static java.math.BigDecimal expectedDepositScore(long transfer) {
        // P01 독립 Seed 원천의 분류액 1,440만원, 가중합 4,640만원. 입금은 1점 예수금으로만 반영.
        return java.math.BigDecimal.valueOf(46400000L+transfer).divide(
                java.math.BigDecimal.valueOf(14400000L+transfer),8,java.math.RoundingMode.HALF_UP);
    }

    private static void assertScore(java.math.BigDecimal expected,Object value) {
        assertNotNull(value);
        assertEquals(0,expected.compareTo(new java.math.BigDecimal(value.toString())));
    }

    private void setTime(OffsetDateTime value) {
        // Keep test-only JPA audit times consistent with the simulated database observation clock.
        auditingHandler.setDateTimeProvider(()->java.util.Optional.of(value.withOffsetSameInstant(java.time.ZoneOffset.UTC)));
        doReturn(value).when(jdbc).queryForObject(eq("SELECT clock_timestamp()"),
                ArgumentMatchers.<RowMapper<OffsetDateTime>>any());
    }
    private String errorPost(String path,String key,Map<String,?> body,int code) throws Exception {
        return (String)errorBody(path,key,body,code).get("code");
    }
    private Map<?,?> errorBody(String path,String key,Map<String,?> body,int code) throws Exception {
        var request=post("/api/v1"+path).header("Authorization","Bearer "+token).header("Idempotency-Key",key)
                .contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body));
        var response=JSON.readValue(mvc.perform(request).andExpect(status().is(code)).andReturn()
                .getResponse().getContentAsString(StandardCharsets.UTF_8),Map.class);
        assertEquals(false,response.get("success"));
        return (Map<?,?>)response.get("error");
    }

    private void verifyCommitted(long owner,String raw,String day,OffsetDateTime source,OffsetDateTime simulated,
            String planPath,Map<?,?> direct,Map<?,?> approved,long bankBalance,long secBalance,long bankTransactions,long total) throws Exception {
        String itemPath=planPath+"/items/"+direct.get("lineId");
        String checkPath=itemPath+"/execution-check", executePath=itemPath+"/executions";
        long first=total/2;
        var base=Map.of("approvalId",approved.get("approvalId"),"planVersion",approved.get("planVersion"));
        var checkBody=new LinkedHashMap<String,Object>(base);checkBody.put("requestedKrw",first);
        var beforeHome=getData("/dashboard");
        // 날짜별 독립 baseline 125만원 = 고정 예정 105만원 + 검증 전망 20만원.
        assertEquals(1050000L,amount(beforeHome,"reservedKrw"));
        assertEquals(200000L,amount(beforeHome,"remainingLivingKrw"));
        assertEquals(0L,amount(beforeHome,"spentKrw"));
        var initial=postData(checkPath,"commit-initial",checkBody,200);
        assertEquals("READY",initial.get("status"));
        var request=new LinkedHashMap<String,Object>(checkBody);
        request.put("checkRef",initial.get("checkRef"));request.put("confirmed",true);
        setTime(simulated.plusMinutes(5));
        var expired=errorBody(executePath,"expired-attempt",request,409);
        assertEquals("CHECK_EXPIRED",expired.get("code"));
        assertFalse(expired.containsKey("executionId"),"다른 오류에 실행 ID를 노출하지 않는다");
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM allocation_execution",Long.class));

        // DB 제약을 이용해 실제 은행 출금 이후 대상 기관 쓰기가 실패하도록 한다.
        // 이 임시 제약은 격리 CI DB에서만 적용되며 성공/실패 후 archive로 복구한다.
        setTime(simulated.plusMinutes(6));
        var failCheck=postData(checkPath,"commit-fail-check",checkBody,200);
        assertEquals("READY",failCheck.get("status"));request.put("checkRef",failCheck.get("checkRef"));
        jdbc.execute("ALTER TABLE securities_transaction ADD CONSTRAINT ck_ci_execution_rollback CHECK (source_row_key NOT LIKE 'mock-execution-%')");
        try {
            var accepted=postData(executePath,"commit-fail",request,202);
            assertEquals("PENDING",accepted.get("status"));
            var failed=getData("/executions/"+accepted.get("executionId"));
            assertEquals("FAILED",failed.get("status"));
            assertNull(failed.get("executedKrw"));
            assertEquals(failed,postData(executePath,"commit-fail",request,200));
            assertEquals(bankBalance,jdbc.queryForObject("SELECT balance FROM bank_account WHERE user_id=? AND source_account_key='P01-B001'",Long.class,owner));
            assertEquals(secBalance,jdbc.queryForObject("SELECT cash_balance FROM securities_account WHERE user_id=? AND source_account_key='P01-SEC001'",Long.class,owner));
            assertEquals(bankTransactions,jdbc.queryForObject("SELECT count(*) FROM bank_transaction",Long.class));
            assertTrue(source.isEqual(policy.requireEnabled(owner,simulated.plusMinutes(6))));
        } finally { jdbc.execute("ALTER TABLE securities_transaction DROP CONSTRAINT ck_ci_execution_rollback"); }

        verifyInterrupted(owner,simulated,planPath,direct,approved,checkPath,executePath,checkBody,first,bankTransactions,bankBalance);
        setTime(simulated.plusMinutes(10));
        var ready=postData(checkPath,"commit-first-check",checkBody,200);
        assertEquals("READY",ready.get("status"));request.put("checkRef",ready.get("checkRef"));
        var intake=postData(executePath,"commit-first",request,202);
        assertEquals("PENDING",intake.get("status"));
        var firstResult=getData("/executions/"+intake.get("executionId"));
        assertEquals("SUCCEEDED",firstResult.get("status"));
        assertEquals(first,amount(firstResult,"executedKrw"));
        assertEquals(total-first,amount(firstResult,"remainingKrw"));
        assertEquals(true,firstResult.get("investmentFollowupAvailable"));
        assertEquals(firstResult,postData(executePath,"commit-first",request,200));
        var changed=new LinkedHashMap<String,Object>(request);changed.put("requestedKrw",first+1);
        assertEquals("IDEMPOTENCY_CONFLICT",errorPost(executePath,"commit-first",changed,409));
        assertEquals("CHECK_EXPIRED",errorPost(executePath,"consumed-other-key",request,409));
        assertEquals(bankBalance-first,jdbc.queryForObject("SELECT balance FROM bank_account WHERE user_id=? AND source_account_key='P01-B001'",Long.class,owner));
        assertEquals(secBalance+first,jdbc.queryForObject("SELECT cash_balance FROM securities_account WHERE user_id=? AND source_account_key='P01-SEC001'",Long.class,owner));
        assertEquals(bankTransactions+1,jdbc.queryForObject("SELECT count(*) FROM bank_transaction",Long.class));
        assertTrue(simulated.plusMinutes(10).isEqual(policy.requireEnabled(owner,simulated.plusMinutes(10))));
        assertEquals(62L,jdbc.queryForObject("SELECT count(*) FROM finance_sync WHERE user_id<>? AND data_as_of=?",Long.class,owner,source));
        // 초기 Seed 전용의 전체 공통 시각과 실행 후 고객별 시각을 구분한다.
        OffsetDateTime executedAt=simulated.plusMinutes(10);
        assertThrows(BusinessException.class,()->policy.requireEnabled(executedAt));
        long otherOwner=jdbc.queryForObject("SELECT id FROM users WHERE login_id='P02'",Long.class);
        assertTrue(source.isEqual(policy.requireEnabled(otherOwner,executedAt)));
        assertEquals(16L,jdbc.queryForObject("SELECT count(*) FROM finance_sync WHERE user_id=? AND requested_at=? AND data_as_of=?",
                Long.class,owner,executedAt,executedAt));
        assertEquals(62L,jdbc.queryForObject("SELECT count(*) FROM finance_sync WHERE user_id<>? AND requested_at=? AND data_as_of=?",
                Long.class,owner,source,source));
        assertEquals("DASHBOARD",getData("/entry").get("next"));
        var afterHome=getData("/dashboard");
        for(String field:List.of("reservedKrw","remainingLivingKrw","spentKrw"))assertEquals(beforeHome.get(field),afterHome.get(field));
        assertEquals(1L,((List<?>)afterHome.get("pending")).stream().map(x->(Map<?,?>)x)
                .filter(x->direct.get("lineId").equals(x.get("lineId"))&&amount(x,"remainingKrw")==total-first).count());
        assertPostedOnce(owner,day,first);
        // 실제 재로그인/재조회에서 새 검증 그룹과 거래를 재사용한다.
        token=null;token=(String)postData("/auth/login","commit-relogin",Map.of("loginId","PAYDAY","password",raw),200).get("accessToken");
        assertEquals("DASHBOARD",getData("/entry").get("next"));
        assertEquals(firstResult,getData("/executions/"+intake.get("executionId")));
        assertPostedOnce(owner,day,first);
        var detail=getData(planPath);
        assertTrue(((List<?>)detail.get("executions")).stream().map(x->(Map<?,?>)x)
                .anyMatch(x->intake.get("executionId").equals(x.get("executionId"))&&"SUCCEEDED".equals(x.get("status"))));

        setTime(simulated.plusMinutes(11));
        checkBody.put("requestedKrw",total-first);
        var last=postData(checkPath,"commit-final-check",checkBody,200);
        assertEquals("READY",last.get("status"));
        var finalRequest=new LinkedHashMap<String,Object>(checkBody);
        finalRequest.put("checkRef",last.get("checkRef"));finalRequest.put("confirmed",true);
        var lastIntake=concurrentSameKey(executePath,"commit-final",finalRequest);
        var result=getData("/executions/"+lastIntake.get("executionId"));
        assertEquals("SUCCEEDED",result.get("status"));assertEquals(0L,amount(result,"remainingKrw"));
        assertEquals(bankBalance-total,jdbc.queryForObject("SELECT balance FROM bank_account WHERE user_id=? AND source_account_key='P01-B001'",Long.class,owner));
        assertEquals(secBalance+total,jdbc.queryForObject("SELECT cash_balance FROM securities_account WHERE user_id=? AND source_account_key='P01-SEC001'",Long.class,owner));
        assertEquals(bankTransactions+2,jdbc.queryForObject("SELECT count(*) FROM bank_transaction",Long.class));
        assertEquals(2L,jdbc.queryForObject("""
                SELECT count(*) FROM allocation_execution e JOIN bank_transaction b ON b.id=e.mock_transaction_id
                JOIN securities_transaction s ON s.bank_transaction_id=b.id
                JOIN transaction_match m ON m.bank_transaction_id=b.id AND m.securities_transaction_id=s.id
                WHERE e.status='EXECUTED' AND b.category='FIXED_SAVING' AND b.consumption_included=false
                AND s.trans_type='CASH_DEPOSIT' AND s.product_code IS NULL AND s.amount=b.amount
                AND m.match_type='SECURITIES_TRANSFER' AND m.match_status='CONFIRMED' AND m.matched_amount=b.amount
                """,Long.class));
        assertEquals(total,jdbc.queryForObject("SELECT sum(executed_amount) FROM allocation_execution WHERE status='EXECUTED'",Long.class));
        assertEquals(0L,jdbc.queryForObject("""
                SELECT reserved_amount FROM allocation_item WHERE id=(SELECT item_id FROM allocation_execution WHERE status='EXECUTED' LIMIT 1)
                """,Long.class));
        var after=getData("/dashboard");
        assertFalse(((List<?>)after.get("pending")).stream().map(x->(Map<?,?>)x).anyMatch(x->direct.get("lineId").equals(x.get("lineId"))));
        for(String field:List.of("reservedKrw","remainingLivingKrw","spentKrw"))assertEquals(beforeHome.get(field),after.get(field));
        assertEquals(result,postData(executePath,"commit-final",finalRequest,200));
        assertEquals("ALREADY_EXECUTED",errorPost(executePath,"already-executed",finalRequest,409));
        assertEquals(2L,((List<?>)getData("/calendar?month=2026-12").get("entries")).stream().map(x->(Map<?,?>)x)
                .filter(x->"POSTED".equals(x.get("state"))&&day.equals(x.get("date"))&&"저축·투자 납입".equals(x.get("label"))).count());
        assertEquals("DASHBOARD",getData("/entry").get("next"));
        assertEquals(total,amount((Map<?,?>)((List<?>)getData("/plans").get("items")).getFirst(),"actualExecutedKrw"));
    }

    private void verifyInterrupted(long owner,OffsetDateTime simulated,String planPath,Map<?,?> direct,Map<?,?> approved,
            String checkPath,String executePath,Map<String,Object> checkBody,long requested,long bankTransactions,long bankBalance) throws Exception {
        // 격리 fixture: 접수 COMMIT 직후 프로세스가 중단된 상황을 유효한 API-29 스냅샷으로 재현한다.
        var acceptedAt=simulated.plusMinutes(7);
        setTime(acceptedAt);
        var ready=postData(checkPath,"commit-interrupted-check",checkBody,200);
        assertEquals("READY",ready.get("status"));
        String checkToken=(String)ready.get("checkRef"),key="commit-interrupted";
        String planRef=planPath.substring("/plans/".length()),lineRef=(String)direct.get("lineId");
        String approvalRef=(String)approved.get("approvalId");
        String tokenHash=MockSourceReplay.sha256(checkToken);
        String fingerprint=MockSourceReplay.sha256(JSON.writeValueAsString(List.of("execution-v1",owner,planRef,lineRef,
                approvalRef,amount(approved,"planVersion"),tokenHash,requested,true)));
        long id=jdbc.queryForObject("""
                WITH consumed AS (DELETE FROM execution_check WHERE token_hash=? RETURNING *)
                INSERT INTO allocation_execution(item_id,execution_kind,quote_id,idempotency_key,request_fingerprint,
                    accepted_at,requested_amount,available_amount_at_check,status,approved_at,checked_at,
                    plan_id,plan_version,approval_id,check_ref,accepted_snapshot_json)
                SELECT c.item_id,'MOCK_APPROVED',i.quote_id,?,?,?,c.requested_amount,
                    (c.checked_snapshot_json->>'availableKrw')::bigint,'PENDING',a.approved_at,c.issued_at,
                    c.plan_id,c.plan_version,c.approval_id,c.id::text,
                    jsonb_build_object('format','execution-accepted-v1','planRef',?::text,'lineRef',?::text,
                    'approvalRef',?::text,'checkId',c.id::text,'checked',c.checked_snapshot_json,'expiresAt',c.expires_at)
                FROM consumed c JOIN allocation_approval a ON a.id=c.approval_id
                JOIN allocation_item i ON i.id=c.item_id RETURNING id
                """,Long.class,tokenHash,MockSourceReplay.sha256(key),fingerprint,acceptedAt,planRef,lineRef,approvalRef);
        String ref=AllocationPlanReference.execution(owner,id);
        var request=new LinkedHashMap<String,Object>(checkBody);
        request.put("checkRef",checkToken);request.put("confirmed",true);
        var pending=postData(executePath,key,request,200);
        assertEquals(ref,pending.get("executionId"));assertEquals("PENDING",pending.get("status"));
        var conflict=errorBody(executePath,"other-pending-key",request,409);
        assertEquals("EXECUTION_IN_PROGRESS",conflict.get("code"));assertEquals(ref,conflict.get("executionId"));
        assertEquals("BLOCKED",postData(checkPath,"pending-check",checkBody,200).get("status"));
        setTime(acceptedAt.plusMinutes(2));
        var unknown=getData("/executions/"+ref);
        assertEquals("UNKNOWN",unknown.get("status"));assertNull(unknown.get("executedKrw"));assertNull(unknown.get("remainingKrw"));
        assertEquals(unknown,postData(executePath,key,request,200));
        var service=context.getBean(MockExecutionService.class);
        service.recoverExpired();service.recoverExpired();
        var failed=getData("/executions/"+ref);
        assertEquals("FAILED",failed.get("status"));assertEquals("EXECUTION_INTERRUPTED",failed.get("reason"));
        assertEquals(failed,postData(executePath,key,request,200));
        assertEquals(bankTransactions,jdbc.queryForObject("SELECT count(*) FROM bank_transaction",Long.class));
        assertEquals(bankBalance,jdbc.queryForObject("SELECT balance FROM bank_account WHERE user_id=? AND source_account_key='P01-B001'",Long.class,owner));
    }

    private Map<?,?> concurrentSameKey(String path,String key,Map<String,?> body) throws Exception {
        var barrier=new CyclicBarrier(2);
        Callable<MvcResult> send=()->{
            barrier.await(10,TimeUnit.SECONDS);
            return mvc.perform(post("/api/v1"+path).header("Authorization","Bearer "+token)
                    .header("Idempotency-Key",key).contentType(MediaType.APPLICATION_JSON)
                    .content(JSON.writeValueAsString(body))).andReturn();
        };
        try(var pool=Executors.newFixedThreadPool(2)) {
            var a=pool.submit(send);var b=pool.submit(send);
            var responses=List.of(a.get(45,TimeUnit.SECONDS),b.get(45,TimeUnit.SECONDS));
            assertEquals(1L,responses.stream().filter(x->x.getResponse().getStatus()==202).count());
            Map<?,?> accepted=null;
            for(var response:responses) {
                int status=response.getResponse().getStatus();
                assertTrue(Set.of(200,202,503).contains(status),"unexpected concurrent HTTP "+status);
                if(status==202) {
                    var envelope=JSON.readValue(response.getResponse().getContentAsString(StandardCharsets.UTF_8),Map.class);
                    accepted=(Map<?,?>)envelope.get("data");
                }
            }
            assertNotNull(accepted);
            assertEquals(accepted.get("executionId"),postData(path,key,body,200).get("executionId"));
            return accepted;
        }
    }

    private void assertPostedOnce(long owner,String day,long amount) throws Exception {
        long id=jdbc.queryForObject("SELECT mock_transaction_id FROM allocation_execution WHERE status='EXECUTED'",Long.class);
        String ref=SetupReferences.ref(owner,"calendar-bank",id);
        var rows=((List<?>)getData("/calendar?month=2026-12").get("entries")).stream().map(x->(Map<?,?>)x)
                .filter(x->ref.equals(x.get("entryId"))).toList();
        assertEquals(1,rows.size());var posted=rows.getFirst();
        assertEquals("POSTED",posted.get("state"));assertEquals(day,posted.get("date"));
        assertEquals("OUT",posted.get("direction"));assertEquals(amount,amount(posted,"amountKrw"));
    }
}
