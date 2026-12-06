package com.won.payday.mydata;

import com.won.payday.ai.dto.AnalysisRunDtos;
import com.won.payday.ai.service.AnalysisRunStore;
import com.won.payday.ai.service.FinancialPreparationProbe;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.mydata.service.MockMydataPolicy;
import com.won.payday.mydata.service.MockSourceReplay;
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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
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
    "app.mydata.mock.enabled=true", "app.mydata.mock.terms-version=demo-v1",
    "app.mydata.mock.consent-validity-seconds=86400"
})
@ActiveProfiles("local")
@EnabledIfEnvironmentVariable(named="PAYDAY_DATED_HTTP_TEST",matches="true")
@Transactional
class DemoDatePostgresIntegrationTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String SENTINEL = "!MOCK_FIXTURE_LOGIN_DISABLED!";
    private static final Set<String> DATES = Set.of("2026-12-07","2026-12-08","2026-12-10");
    @MockitoSpyBean JdbcTemplate jdbc;
    @Autowired EntityManager em;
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

    @Test
    void datedP01FinancialPreparationSelectionPreviewApplyAndDashboard() throws Exception {
        verifyDatedP01(false);
    }

    @Test
    void datedP01DirectInvestmentApplyApproveAndExecutionCheck() throws Exception {
        verifyDatedP01(true);
    }

    private void verifyDatedP01(boolean directInvestment) throws Exception {
        String day = date();
        LocalDate today = LocalDate.parse(day);
        LocalDate next = LocalDate.parse("2026-12-07".equals(day) ? "2027-01-07" : "2027-01-08");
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
        doReturn(simulated).when(jdbc).queryForObject(eq("SELECT clock_timestamp()"),
                org.mockito.ArgumentMatchers.<RowMapper<OffsetDateTime>>any());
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
        putData("/settings/payroll",Map.of("salaryAccountRef","P01-B001","livingAccountRef","P01-B001",
                "employer","MOCK_EMPLOYER_P01","payday",today.getDayOfMonth(),"notifications",false,
                "paydayShiftRule","PREVIOUS_BUSINESS_DAY"));
        postData("/onboarding/complete","date-onboarding",Map.of(),200);
        var home = getData("/dashboard");
        assertEquals(false,home.get("hasPlan"));
        String salaryId = (String)home.get("currentSalaryId");
        assertNotNull(salaryId);
        var salary = getData("/salaries/"+salaryId);
        assertEquals(day,salary.get("creditedDate"));
        assertEquals("ELIGIBLE",salary.get("eligibility"));
        long deposit = jdbc.queryForObject("""
                SELECT t.id FROM bank_transaction t JOIN bank_account a ON a.id=t.account_id
                WHERE a.user_id=? AND t.source_row_key=?
                """,Long.class,owner,salaryId);
        var prepared = FinancialPreparationProbe.inspect(context,owner,deposit,3200000L);
        assertNotNull(prepared.fact(),"dated source must prepare real server facts");
        var facts = (Map<?,?>)prepared.fact().get("facts");
        assertEquals(2050000L,amount(facts,"mandatory_need_krw"));
        assertEquals(1250000L,amount(facts,"baseline_cash_need_krw"));
        assertEquals(1150000L,amount(prepared.fact(),"discretionary_krw"));
        assertEquals((int)ChronoUnit.DAYS.between(today,next),prepared.nextPaydayOffset());
        var comparison=(Map<?,?>)prepared.analyzePayload().get("context");
        assertEquals(prepared.nextPaydayOffset().longValue(),amount(comparison,"comparison_end_day"));
        for(var role:prepared.preparePayloads())
            assertEquals(prepared.nextPaydayOffset().longValue(),amount((Map<?,?>)role.get("context"),"comparison_end_day"));
        FinancialPreparationProbe.assertDatedSavingEffectRejected(context,owner,deposit,3200000L);
        // Q001 발행/실행일은 당일이지만 최소 부분상환금은 미확인이다. 견적이 있다고 상환을 허용하지 않는다.
        assertEquals(today,jdbc.queryForObject("""
                SELECT q.execution_date FROM loan_repayment_quote q JOIN loan l ON l.id=q.loan_id
                WHERE l.user_id=? AND q.quote_key='Q001'
                """,LocalDate.class,owner));
        long fee="2026-12-07".equals(day)?4916L:4909L;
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

        var created = postData("/runs","date-create",Map.of("salaryId",salaryId,"principalKrw",3200000L),201);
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
            assertTrue(amount(nowLine,"amountKrw")>0 && amount(nowLine,"amountKrw")<=1150000L);
            plan=postData(path+"/apply","date-apply",Map.of("salaryId",salaryId,"revision",1L,
                    "factPackVersion",1L,"expectedPlanVersion",0,"candidateId",candidateId,"source","CANDIDATE"),200);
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
        assertEquals(3200000L,amount(plan,"principalKrw"));
        assertEquals(next,jdbc.queryForObject("SELECT next_payday FROM allocation_plan WHERE user_id=?",LocalDate.class,owner));
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM analysis_session WHERE id=?",Long.class,id));
        assertEquals(3200000L,jdbc.queryForObject("""
                SELECT sum(i.planned_amount) FROM allocation_item i JOIN allocation_plan p ON p.id=i.plan_id
                WHERE p.user_id=?
                """,Long.class,owner));
        assertEquals(true,getData("/dashboard").get("hasPlan"));
        String planPath="/plans/"+plan.get("planId");
        var detail=getData(planPath);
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
        if(directInvestment) {
            var direct=approvedLines.stream().filter(x->"NOW".equals(x.get("timing"))
                    && "SECURITIES_DEPOSIT".equals(x.get("purpose"))).findFirst().orElseThrow();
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
            doReturn(simulated.plusHours(13)).when(jdbc).queryForObject(eq("SELECT clock_timestamp()"),
                    org.mockito.ArgumentMatchers.<RowMapper<OffsetDateTime>>any());
            var wrongDay=postData(checkPath,"date-wrong-day",request,200);
            assertEquals("BLOCKED",wrongDay.get("status"));
            assertNull(wrongDay.get("checkRef"));
            assertEquals("EXECUTION_DATE_NOT_READY",((Map<?,?>)((List<?>)wrongDay.get("issues")).getFirst()).get("code"));
            doReturn(simulated).when(jdbc).queryForObject(eq("SELECT clock_timestamp()"),
                    org.mockito.ArgumentMatchers.<RowMapper<OffsetDateTime>>any());
        } else {
            assertTrue(approvedLines.stream().allMatch(x->"KEEP".equals(x.get("timing"))));
        }
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM execution_check",Long.class));
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM allocation_execution",Long.class));
        assertEquals(bankBalance,jdbc.queryForObject("SELECT balance FROM bank_account WHERE user_id=? AND source_account_key='P01-B001'",Long.class,owner));
        assertEquals(securitiesBalance,jdbc.queryForObject("SELECT cash_balance FROM securities_account WHERE user_id=? AND source_account_key='P01-SEC001'",Long.class,owner));
        assertEquals(bankTransactions,jdbc.queryForObject("SELECT count(*) FROM bank_transaction",Long.class));
        var dec = (List<?>)getData("/calendar?month=2026-12").get("entries");
        assertTrue(dec.stream().map(x->(Map<?,?>)x).anyMatch(e->day.equals(e.get("date"))
                && "급여 입금".equals(e.get("label")) && "POSTED".equals(e.get("state"))));
        var jan = (List<?>)getData("/calendar?month=2027-01").get("entries");
        assertTrue(jan.stream().map(x->(Map<?,?>)x).anyMatch(e->next.toString().equals(e.get("date"))
                && "급여 입금 예정".equals(e.get("label"))));
    }
}
