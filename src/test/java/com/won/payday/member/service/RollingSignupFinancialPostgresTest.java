package com.won.payday.member.service;

import com.won.payday.ai.dto.AnalysisRunDtos;
import com.won.payday.ai.service.AnalysisRunStore;
import com.won.payday.ai.service.FinancialPreparationProbe;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.global.security.PasswordVerifier;
import com.won.payday.member.dto.SignupInput;
import com.won.payday.mydata.service.MockMydataPolicy;
import com.won.payday.support.ReviewDatabase;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.ArgumentMatchers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.auditing.AuditingHandler;
import org.springframework.data.auditing.DateTimeProvider;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.method.HandlerMethod;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/** #167/#58: actual PostgreSQL and actual finance HTTP/services; no external model.
 * Only the isolated test observation clock and synthetic model replies are simulated.
 * The second case commits a synthetic execution on the disposable CI database. */
@SpringBootTest(properties={
        "spring.jpa.hibernate.ddl-auto=validate", "spring.sql.init.mode=never", "spring.ai.model.chat=none",
        "app.signup.enabled=false", "app.signup.rolling-enabled=false",
        "payday.execution.recovery-delay=PT1H",
        "app.mydata.mock.enabled=true", "app.mydata.mock.terms-version=demo-v1",
        "app.mydata.mock.consent-validity-seconds=86400"
})
@ActiveProfiles("local")
@EnabledIfEnvironmentVariable(named="PAYDAY_ROLLING_FINANCE_TEST", matches="true")
@Transactional
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class RollingSignupFinancialPostgresTest {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    @MockitoSpyBean JdbcTemplate jdbc;
    @Autowired EntityManager em;
    @Autowired AuditingHandler auditingHandler;
    @Autowired DateTimeProvider auditDateTimeProvider;
    @Autowired WebApplicationContext context;
    @Autowired SignupProvisioner provisioner;
    @Autowired PasswordVerifier passwords;
    @Autowired AnalysisRunStore runs;
    @Autowired com.won.payday.ai.service.StudentAnalysisAccess students;
    @Autowired MockMydataPolicy policy;
    private MockMvc mvc;
    private String token;
    private Day dayUnderTest;
    private String personaUnderTest;

    @AfterEach
    void restoreAuditClock() { auditingHandler.setDateTimeProvider(auditDateTimeProvider); }

    @DynamicPropertySource
    static void isolated(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", ReviewDatabase::url);
        registry.add("spring.datasource.username", () -> System.getenv("PAYDAY_JPA_TEST_DB_USERNAME"));
        registry.add("spring.datasource.password", () -> System.getenv("PAYDAY_JPA_TEST_DB_PASSWORD"));
        String secret=UUID.randomUUID().toString()+UUID.randomUUID();
        registry.add("app.jwt.secret", () -> secret);
        registry.add("app.ai.student-fixed-enabled", () -> "true");
    }

    // Independently pinned calendar cases: 7th, month-end adjustment, Lunar New Year
    // preceding business day, and February month boundary. Not derived from generator reports.
    record Day(String date, int payday, String credited, String next) {
        OffsetDateTime source() { return OffsetDateTime.parse(date+"T00:00:00+09:00"); }
        int offset() { return Math.toIntExact(ChronoUnit.DAYS.between(LocalDate.parse(date),LocalDate.parse(next))); }
    }
    private static final List<Day> DAYS=List.of(
            new Day("2026-12-08",7,"2026-12-07","2027-01-07"),
            new Day("2026-12-31",30,"2026-12-30","2027-01-29"),
            new Day("2027-02-09",8,"2027-02-05","2027-03-08"),
            new Day("2027-02-28",27,"2027-02-26","2027-03-26"));

    private long scalar(String sql,Object... args) { return jdbc.queryForObject(sql,Long.class,args); }
    private void isolatedDb() {
        assertEquals("payday_seed_review",jdbc.queryForObject("SELECT current_database()",String.class));
        assertEquals(17L,scalar("SELECT current_setting('server_version_num')::int / 10000"));
    }
    private SignupCatalog.Catalog source(Day day) throws Exception {
        // Review-only pack generated in this CI run from repository-pinned source.
        try(var in=new GZIPInputStream(Files.newInputStream(
                Path.of(System.getenv("PAYDAY_ROLLING_REVIEW_PACK")).resolve(day.date()+".json.gz")))) {
            var catalog=JSON.readValue(in,SignupCatalog.Catalog.class);
            assertFalse(catalog.approved());
            assertEquals(day.date(),catalog.date());
            assertEquals(day.source(),OffsetDateTime.parse(catalog.sourceAsOf()));
            return catalog;
        }
    }
    private long provision(Day day,String persona,String login,String raw,String hash) throws Exception {
        dayUnderTest=day;
        personaUnderTest=persona;
        setTime(day.source().plusMinutes(1));
        var catalog=source(day);
        // Deterministic persona coverage, separate from random HTTP signup acceptance.
        var selection=new SignupCatalog.Selection(catalog,SignupSqlGuard.rollingMasters(catalog));
        long owner=provisioner.createSelected(new SignupInput(login,raw,"체험"),hash,selection,persona,50).owner();
        em.clear();
        return owner;
    }
    private String setup(Day day,String persona,long owner,String login,String raw) throws Exception {
        token=null;
        token=(String)postData("/auth/login","rolling-login-"+login,Map.of("loginId",login,"password",raw),200).get("accessToken");
        assertNotNull(token);
        var ids=List.of(consent("BANK",List.of("ACCOUNT","TRANSACTION","LOAN")),
                consent("CARD",List.of("ACCOUNT","BILL","TRANSACTION")),
                consent("SECURITIES",List.of("ACCOUNT","TRANSACTION","HOLDING")));
        String sync=(String)postData("/syncs","rolling-sync-"+login,Map.of("consentIds",ids),202).get("syncId");
        assertEquals("COMPLETED",getData("/syncs/"+sync).get("state"),persona);
        String account="SG"+owner+"-"+persona+"-B001";
        var assets=getData("/assets");
        var accounts=((List<?>)assets.get("accounts")).stream().map(x->(Map<?,?>)x).toList();
        assertFalse(accounts.isEmpty(), "신규 가입 고객의 검증된 자산 조회 필수");
        assertTrue(accounts.stream().allMatch(a->String.valueOf(a.get("accountRef")).startsWith("SG"+owner+"-")));
        assertTrue(accounts.stream().anyMatch(a->account.equals(a.get("accountRef"))));
        assertTrue(accounts.stream().anyMatch(a->("SG"+owner+"-"+persona+"-SEC001").equals(a.get("accountRef"))));
        var recommendation=(Map<?,?>)assets.get("payrollRecommendation");
        assertNotNull(recommendation,persona+" "+day.date());
        assertEquals(account,recommendation.get("salaryAccountRef"));
        assertEquals("모의회사 "+persona,recommendation.get("employer"));
        assertEquals(4L,amount(recommendation,"sampleCount"));
        // Four history rows can still leave the nominal day ambiguous. Do not force
        // the service to guess; the user can enter the independently pinned day.
        if(recommendation.get("payday")!=null) assertEquals(day.payday(),((Number)recommendation.get("payday")).intValue());
        putData("/settings/payroll",Map.of("salaryAccountRef",account,"livingAccountRef",account,
                "employer",recommendation.get("employer"),"payday",day.payday(),
                "notifications",false,"paydayShiftRule","PREVIOUS_BUSINESS_DAY"));
        postData("/onboarding/complete","rolling-complete-"+login,Map.of(),200);
        var home=getData("/dashboard");
        assertNull(home.get("currentSalaryId"));
        assertFalse((Boolean)home.get("hasPlan"));
        String salaryId=(String)home.get("availableSalaryId");
        assertNotNull(salaryId,persona+" "+day.date());
        assertTrue(salaryId.startsWith("SG"+owner+"-"));
        return salaryId;
    }
    private long salaryTxn(long owner,String salaryId) {
        return scalar("""
                SELECT t.id FROM bank_transaction t JOIN bank_account a ON a.id=t.account_id
                WHERE a.user_id=? AND t.source_row_key=?
                """,owner,salaryId);
    }
    private List<Map<String,Object>> originalBank() {
        return jdbc.queryForList("SELECT id,balance FROM bank_account WHERE source_account_key !~ '^SG[0-9]+-' ORDER BY id");
    }
    private List<Map<String,Object>> originalTerms() {
        return jdbc.queryForList("SELECT * FROM product_terms WHERE terms_version NOT LIKE '%-ROLLING-V1-%' ORDER BY id");
    }
    private long conditionalBonus(long owner) {
        // Independently calculate gross interest from persisted paid and scheduled amounts;
        // no generator report or production Java interest result is used as the oracle.
        BigDecimal weighted=jdbc.queryForObject("""
                WITH contract AS (
                  SELECT id,maturity_date FROM savings_contract WHERE user_id=? AND source_account_key LIKE '%-P01-S-FREE'
                ), payments AS (
                  SELECT d.amount,c.maturity_date-d.transaction_date AS days
                    FROM savings_deposit d JOIN contract c ON c.id=d.contract_id
                  UNION ALL
                  SELECT f.amount,c.maturity_date-f.expected_processing_date AS days
                    FROM planned_cashflow f JOIN contract c ON c.id=f.savings_contract_id
                    WHERE f.source_kind='AUTO_TRANSFER' AND f.status='SCHEDULED'
                )
                SELECT sum(amount::numeric * days) FROM payments
                """,BigDecimal.class,owner);
        assertNotNull(weighted);
        BigDecimal denominator=BigDecimal.valueOf(365);
        long base=weighted.multiply(new BigDecimal("0.025")).divide(denominator,0,RoundingMode.DOWN).longValueExact();
        long withBonus=weighted.multiply(new BigDecimal("0.027")).divide(denominator,0,RoundingMode.DOWN).longValueExact();
        assertTrue(withBonus>base);
        assertEquals(11L,scalar("""
                SELECT count(*) FROM savings_deposit d JOIN savings_contract s ON s.id=d.contract_id
                WHERE s.user_id=? AND s.source_account_key LIKE '%-P01-S-FREE'
                """,owner));
        return withBonus-base;
    }
    private void verifyIndependentLoan(Day day,long owner) {
        String quote="SG"+owner+"-Q001";
        var row=jdbc.queryForMap("""
                SELECT l.fee_rate_reference_date,l.next_exemption_date,l.prepayment_fee_rate,
                       l.minimum_partial_repayment,q.principal_amount,q.prepayment_fee_amount,
                       q.total_debit_amount,q.execution_date,q.quote_as_of,q.quote_valid_until
                  FROM loan l JOIN loan_repayment_quote q ON q.loan_id=l.id
                 WHERE l.user_id=? AND q.quote_key=?
                """,owner,quote);
        LocalDate start=LocalDate.parse(row.get("fee_rate_reference_date").toString());
        LocalDate end=start.plusYears(3);
        LocalDate today=LocalDate.parse(day.date());
        long days=ChronoUnit.DAYS.between(today,end), duration=ChronoUnit.DAYS.between(start,end);
        assertEquals(1_000_000L,amount(row,"principal_amount"));
        assertEquals(0,new BigDecimal("0.0073").compareTo((BigDecimal)row.get("prepayment_fee_rate")));
        long fee=BigDecimal.valueOf(1_000_000).multiply(new BigDecimal("0.0073"))
                .multiply(BigDecimal.valueOf(days)).divide(BigDecimal.valueOf(duration),0,RoundingMode.HALF_UP).longValueExact();
        assertEquals(fee,amount(row,"prepayment_fee_amount"));
        assertEquals(1_000_000L+fee,amount(row,"total_debit_amount"));
        assertEquals(today,LocalDate.parse(row.get("execution_date").toString()));
        assertNull(row.get("minimum_partial_repayment"),"미확인 약정의 실제 부분상환 금지");
        assertEquals(1L,scalar("""
                SELECT count(*) FROM loan_repayment_quote q JOIN loan l ON l.id=q.loan_id
                WHERE l.user_id=? AND q.quote_key=? AND q.quote_as_of=? AND q.quote_valid_until=?
                """,owner,quote,day.source(),day.source().plusDays(1)));
    }

    @Test @Order(1)
    @DisplayName("신규 5종×4일 실제 급여 원금·필수금·여유금 및 금융 준비를 독립 기대값과 대조")
    void allFiveOnFourDatesMatchIndependentAmounts() throws Exception {
        isolatedDb();
        var original=originalBank(); var terms=originalTerms();
        long usersBefore=scalar("SELECT count(*) FROM users");
        var independent=JSON.readTree(new ClassPathResource("fixtures/verification/v2.1/selected-principal-remaining-expected.json").getContentAsByteArray());
        assertEquals(5,independent.required("personas").size());
        mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String raw="synthetic-"+UUID.randomUUID(),hash=passwords.encodeForSignup(raw);
        int number=1;
        for(Day day:DAYS) {
            for(var expected:independent.required("personas")) {
                String persona=expected.required("id").asText(),login="RGFIN"+number++;
                long owner=provision(day,persona,login,raw,hash);
                String salaryId=setup(day,persona,owner,login,raw);
                long salary=expected.required("salary").asLong(),cap=expected.required("selectableMax").asLong();
                long mandatory=expected.required("mandatory").asLong(),surplus=expected.required("discretionary").asLong();
                String label=day.date()+" "+persona;
                var before=getData("/salaries/"+salaryId);
                assertEquals("ELIGIBLE",before.get("eligibility"),label);
                assertEquals(day.credited(),before.get("creditedDate"),label);
                assertEquals(salary,amount(before,"amountKrw"),label);
                assertEquals(cap,amount(before,"selectableMaxKrw"),label);
                long sessions=scalar("SELECT count(*) FROM analysis_session WHERE user_id=?",owner);
                var preview=getData("/salaries/"+salaryId+"?includeRecommendation=true");
                assertEquals(mandatory,amount(preview,"requiredReserveKrw"),label);
                assertEquals(surplus,amount(preview,"allocatableSurplusKrw"),label);
                assertEquals(surplus>=200_000L,preview.get("allocationRecommended"),label);
                assertEquals(preview,getData("/salaries/"+salaryId+"?includeRecommendation=true"));
                assertEquals(sessions,scalar("SELECT count(*) FROM analysis_session WHERE user_id=?",owner));
                long txn=salaryTxn(owner,salaryId);
                var prepared=FinancialPreparationProbe.inspect(context,owner,txn,cap);
                assertNotNull(prepared.fact(),label);
                assertNull(prepared.shortfallKrw(),label);
                var facts=(Map<?,?>)prepared.fact().get("facts");
                assertEquals(expected.required("living").asLong(),amount(facts,"baseline_cash_need_krw"),label);
                assertEquals(mandatory,amount(facts,"mandatory_need_krw"),label);
                assertEquals(surplus,amount(prepared.fact(),"discretionary_krw"),label);
                assertEquals(day.offset(),prepared.nextPaydayOffset(),label);
                if("P01".equals(persona)) {
                    verifyIndependentLoan(day,owner);
                    assertTrue(conditionalBonus(owner)>0);
                    assertTrue(((List<?>)prepared.fact().get("options")).stream().map(x->(Map<?,?>)x)
                            .noneMatch(x->"EXTRA_REPAYMENT".equals(x.get("purpose"))));
                }
                // 같은 트랜잭션의 신규 고객 20명과 DB 검증은 유지한다.
                // 영속성 컨텍스트와 JdbcTemplate spy 호출 이력만 비워 테스트 메모리 누적을 막는다.
                // clearInvocations는 시계 stub을 유지한다. 실제 DB 행을 삭제하거나 롤백하지 않는다.
                em.flush();
                em.clear();
                clearInvocations(jdbc);
                System.out.printf("ROLLING_FINANCE date=%s persona=%s salary=%d cap=%d mandatory=%d surplus=%d PASS%n",
                        day.date(),persona,salary,cap,mandatory,surplus);
            }
        }
        assertEquals(20,number-1);
        assertEquals(usersBefore+20,scalar("SELECT count(*) FROM users"));
        assertEquals(original,originalBank());
        assertEquals(terms,originalTerms());
        // All 20 new owners and their test receipts roll back automatically.
    }

    @Test @Order(2)
    @DisplayName("학생 P01 고정 후보의 실제 금융 검산·조건부 이자·적용·승인·모의 실행 및 재로그인")
    void newP01AppliesAndExecutesWithIndependentLedgerCheck() throws Exception {
        isolatedDb();
        Day day=DAYS.getFirst();
        var original=originalBank(); var terms=originalTerms();
        mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String raw="synthetic-"+UUID.randomUUID(),login="STUROLL";
        long owner=provision(day,"P01",login,raw,passwords.encodeForSignup(raw));
        assertTrue(students.fixedMode(owner));
        assertThrows(com.won.payday.global.exception.BusinessException.class, () -> students.requirePaidAllowed(owner));
        String salaryId=setup(day,"P01",owner,login,raw);
        long bonus=conditionalBonus(owner);
        long deposit=salaryTxn(owner,salaryId);
        FinancialPreparationProbe.assertDatedSavingEffectRejected(context,owner,deposit,3_100_000L);
        var created=postData("/runs","rolling-exec-create",Map.of("salaryId",salaryId,"principalKrw",3_100_000L),201);
        UUID id=UUID.fromString((String)created.get("runId"));
        String path="/runs/"+id;
        var lease=runs.start(owner,id,"rolling-exec-start",new AnalysisRunDtos.RunInput(0,1L)).lease();
        var question=FinancialPreparationProbe.pausePriorityVariableQuestion(context,runs,lease);
        assertEquals("COMMON",question.askedBy());
        var answer=new LinkedHashMap<String,Object>();
        answer.put("revision",lease.revision()); answer.put("factPackVersion",null);
        answer.put("answerType","SKIP"); answer.put("globalApplicationConfirmed",false);
        var resumed=runs.answer(owner,id,question.questionId(),"rolling-exec-skip",
                AnalysisRunDtos.AnswerInput.fromJson(answer)).lease();
        assertNotNull(resumed);
        FinancialPreparationProbe.publishStudentFixedForSelection(context,runs,resumed);
        assertEquals("READY",getData(path).get("state"));
        var cards=(List<?>)getData(path+"/candidates").get("candidates");
        assertEquals(3,cards.size());
        // 학생 Mock 톤: 표지 문장이 아닌 검산 카드 기반 첫 발표와 카드 설명이 공개된다.
        var openings=((List<?>)getData(path).get("speeches")).stream().map(x->(Map<?,?>)x)
                .filter(x->"OPENING".equals(x.get("stage"))).toList();
        assertEquals(3,openings.size());
        var markers=List.of("필수 생활비와 안전한 여유 자금을 먼저 확보해요.",
                "약정된 상환액을 먼저 확보하고 남는 원금을 비교해요.","검산된 선택 범위 안에서 저축과 투자 가능성을 비교해요.");
        for(var opening:openings) assertFalse(markers.contains(opening.get("message")));
        for(Object candidate:cards) {
            assertEquals(1,((List<?>)((Map<?,?>)candidate).get("advantages")).size());
            assertEquals(1,((List<?>)((Map<?,?>)candidate).get("drawbacks")).size());
        }
        for(Object candidate:cards) {
            var lines=((List<?>)((Map<?,?>)candidate).get("lines")).stream().map(x->(Map<?,?>)x).toList();
            assertEquals(3_100_000L,lines.stream().mapToLong(x->amount(x,"amountKrw")).sum());
            var saving=lines.stream().filter(x->"SAVING_DEPOSIT".equals(x.get("purpose"))&&"KEEP".equals(x.get("timing"))).toList();
            assertEquals(1,saving.size());
            assertEquals(300_000L,amount(saving.getFirst(),"amountKrw"));
            var effects=((List<?>)saving.getFirst().get("effects")).stream().map(x->(Map<?,?>)x)
                    .filter(x->"BONUS_INTEREST".equals(x.get("metric"))).toList();
            assertEquals(1,effects.size());
            assertEquals(bonus,amount(effects.getFirst(),"amountKrw"));
            assertEquals("CONDITIONAL",effects.getFirst().get("certainty"));
            assertEquals("PRE_TAX",effects.getFirst().get("taxBasis"));
        }
        var card=cards.stream().map(x->(Map<?,?>)x).filter(x->"DOOJI".equals(x.get("role"))).findFirst().orElseThrow();
        String candidate=(String)card.get("candidateId");
        putData(path+"/selection",Map.of("candidateId",candidate,"revision",1L,"factPackVersion",1L,"planVersion",0));
        var plan=postData(path+"/apply","rolling-exec-apply",Map.of("salaryId",salaryId,"revision",1L,
                "factPackVersion",1L,"expectedPlanVersion",0,"candidateId",candidate,"source","CANDIDATE"),200);
        assertEquals("READY_FOR_CONFIRMATION",plan.get("status"));
        assertEquals(3_100_000L,amount(plan,"principalKrw"));
        assertEquals(0L,amount(plan,"unallocatedKrw"));
        String planPath="/plans/"+plan.get("planId");
        var approved=postData(planPath+"/approvals","rolling-exec-approve",
                Map.of("planVersion",plan.get("version"),"confirmed",true,"confirmedQuotes",List.of()),201);
        var direct=((List<?>)approved.get("items")).stream().map(x->(Map<?,?>)x)
                .filter(x->"NOW".equals(x.get("timing"))&&"SECURITIES_DEPOSIT".equals(x.get("purpose"))).findFirst().orElseThrow();
        long total=amount(direct,"amountKrw");
        assertTrue(total>0&&total<=1_050_000L);
        String bankKey="SG"+owner+"-P01-B001",secKey="SG"+owner+"-P01-SEC001";
        long bank=scalar("SELECT balance FROM bank_account WHERE user_id=? AND source_account_key=?",owner,bankKey);
        long sec=scalar("SELECT cash_balance FROM securities_account WHERE user_id=? AND source_account_key=?",owner,secKey);
        var other=jdbc.queryForList("SELECT id,requested_at,data_as_of FROM finance_sync WHERE user_id<>? ORDER BY id",owner);
        String itemPath=planPath+"/items/"+direct.get("lineId");
        var checkBody=Map.of("approvalId",approved.get("approvalId"),"planVersion",approved.get("planVersion"),"requestedKrw",total);

        // REQUIRES_NEW actual execution requires committed customer/plan.
        // This is the last job step against the disposable PostgreSQL service.
        TestTransaction.flagForCommit(); TestTransaction.end();
        OffsetDateTime executedAt=day.source().plusMinutes(3);
        setTime(executedAt);
        var check=postData(itemPath+"/execution-check","rolling-exec-check",checkBody,200);
        assertEquals("READY",check.get("status"));
        assertEquals(total,amount(check,"currentlyExecutableKrw"));
        var request=new LinkedHashMap<String,Object>(checkBody);
        request.put("checkRef",check.get("checkRef")); request.put("confirmed",true);
        var intake=postData(itemPath+"/executions","rolling-exec-submit",request,202);
        assertEquals("PENDING",intake.get("status"));
        var result=getData("/executions/"+intake.get("executionId"));
        assertEquals("SUCCEEDED",result.get("status"));
        assertEquals(total,amount(result,"executedKrw"));
        assertEquals(0L,amount(result,"remainingKrw"));
        assertEquals(result,postData(itemPath+"/executions","rolling-exec-submit",request,200));
        assertEquals(bank-total,scalar("SELECT balance FROM bank_account WHERE user_id=? AND source_account_key=?",owner,bankKey));
        assertEquals(sec+total,scalar("SELECT cash_balance FROM securities_account WHERE user_id=? AND source_account_key=?",owner,secKey));
        assertTrue(executedAt.isEqual(policy.requireEnabled(owner,executedAt)));
        assertEquals(other,jdbc.queryForList("SELECT id,requested_at,data_as_of FROM finance_sync WHERE user_id<>? ORDER BY id",owner));
        assertEquals(original,originalBank());
        assertEquals(terms,originalTerms());
        token=null;
        token=(String)postData("/auth/login","rolling-exec-relogin",Map.of("loginId",login,"password",raw),200).get("accessToken");
        assertEquals("DASHBOARD",getData("/entry").get("next"));
        assertEquals(result,getData("/executions/"+intake.get("executionId")));
        assertEquals(total,amount((Map<?,?>)((List<?>)getData("/plans").get("items")).getFirst(),"actualExecutedKrw"));
    }

    private Map<?,?> data(MockHttpServletRequestBuilder request,int code) throws Exception {
        if (token != null) request.header("Authorization","Bearer "+token);
        var result=mvc.perform(request).andReturn();
        var http=result.getResponse();
        String raw=http.getContentAsString(StandardCharsets.UTF_8);
        if(http.getStatus()!=code) {
            // 테스트 전용 진단: 실제 응답 본문/요청 헤더/고객 참조/예외 메시지는 기록하지 않는다.
            String handler=result.getHandler() instanceof HandlerMethod method
                    ? method.getBeanType().getSimpleName()+"."+method.getMethod().getName() : "UNMAPPED";
            Exception cause=result.getResolvedException();
            String location=cause==null ? "NONE" : Arrays.stream(cause.getStackTrace())
                    .filter(frame->frame.getClassName().startsWith("com.won.payday."))
                    .findFirst().map(frame->frame.getClassName()+":"+frame.getLineNumber()).orElse("NONE");
            fail("ROLLING_FINANCE_HTTP date="+dayUnderTest.date()+" persona="+personaUnderTest
                    +" method="+result.getRequest().getMethod()+" handler="+handler
                    +" expected="+code+" actual="+http.getStatus()+" error="+diagnosticCode(raw)
                    +" location="+location);
        }
        var response = JSON.readValue(raw, Map.class);
        assertEquals(true,response.get("success"));
        return (Map<?,?>)response.get("data");
    }

    private static String diagnosticCode(String raw) {
        try {
            String code=JSON.readTree(raw).path("error").path("code").asText();
            return Arrays.stream(ErrorCode.values()).map(ErrorCode::getCode)
                    .filter(code::equals).findFirst().orElse("UNAVAILABLE");
        } catch(Exception ignored) {
            return "UNAVAILABLE";
        }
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

    private void setTime(OffsetDateTime value) {
        // Keep test-only JPA audit times consistent with the simulated database observation clock.
        auditingHandler.setDateTimeProvider(()->java.util.Optional.of(value.withOffsetSameInstant(java.time.ZoneOffset.UTC)));
        doReturn(value).when(jdbc).queryForObject(eq("SELECT clock_timestamp()"),
                ArgumentMatchers.<RowMapper<OffsetDateTime>>any());
    }
}
