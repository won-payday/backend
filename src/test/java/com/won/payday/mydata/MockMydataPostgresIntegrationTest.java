package com.won.payday.mydata;

import com.won.payday.support.ReviewDatabase;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.won.payday.global.security.JwtTokenService;
import com.won.payday.ai.dto.AnalysisRunDtos.Issue;
import com.won.payday.ai.dto.AnalysisRunDtos.RunInput;
import com.won.payday.ai.service.AnalysisRunStore;
import com.won.payday.global.domain.FinanceEnums.AnalysisSessionStatus;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.payday.service.SalaryPrincipalService;
import com.won.payday.payday.service.CompanyMatchToken;
import com.won.payday.expense.service.SetupReferences;
import com.won.payday.global.domain.FinanceEnums.TransactionCategory;
import com.won.payday.mydata.service.VerifiedTransactionReader;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Source;
import org.junit.jupiter.api.DisplayName;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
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

/** 승인 대상 정책의 예시값으로 격리 합성 DB에서만 실행하며 모든 변경을 롤백한다. */
@SpringBootTest(properties={
    "spring.jpa.hibernate.ddl-auto=validate","spring.sql.init.mode=never","spring.ai.model.chat=none",
    "app.mydata.mock.enabled=true","app.mydata.mock.terms-version=demo-v1",
    "app.mydata.mock.consent-validity-seconds=86400"
})
@ActiveProfiles("local")
@EnabledIfEnvironmentVariable(named="PAYDAY_MYDATA_INTEGRATION_TEST",matches="true")
@Transactional
class MockMydataPostgresIntegrationTest {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private static final String SENTINEL="!MOCK_FIXTURE_LOGIN_DISABLED!";
    private static final String MOCK_PAYROLL_TOKEN=mockPayrollToken();
    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;
    @Autowired JwtTokenService jwt;
    @Autowired VerifiedTransactionReader verifiedTransactions;
    @Autowired com.won.payday.mydata.service.MockMydataPolicy mockPolicy;
    @Autowired SalaryPrincipalService salaryPrincipal;
    @Autowired AnalysisRunStore analysisRuns;
    private MockMvc mvc;

    @DynamicPropertySource
    static void isolatedDb(DynamicPropertyRegistry registry) {
        String url = ReviewDatabase.url();
        String user=System.getenv("PAYDAY_JPA_TEST_DB_USERNAME");
        String password=System.getenv("PAYDAY_JPA_TEST_DB_PASSWORD");
        if(user==null||password==null) throw new IllegalStateException("격리 DB 계정 필요");
        byte[] key=new byte[32];
        new SecureRandom().nextBytes(key);
        String secret=Base64.getEncoder().encodeToString(key);
        registry.add("spring.datasource.url",()->url);
        registry.add("spring.datasource.username",()->user);
        registry.add("spring.datasource.password",()->password);
        registry.add("app.jwt.secret",()->secret);
        registry.add("app.payday.mock-payroll-token",()->MOCK_PAYROLL_TOKEN);
    }

    private static String mockPayrollToken() {
        byte[] value = new byte[32];
        new SecureRandom().nextBytes(value);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }

    @BeforeEach
    void setup() {
        mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        assertEquals("payday_seed_review",jdbc.queryForObject("SELECT current_database()",String.class));
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM finance_access_request",Long.class));
        assertEquals(5L,jdbc.queryForObject("SELECT count(*) FROM users WHERE password_hash=?",Long.class,SENTINEL));
    }

    record Customer(long id,String token) {}
    Customer customer(String login) {
        long id=jdbc.queryForObject("SELECT id FROM users WHERE login_id=?",Long.class,login);
        String hash=new BCryptPasswordEncoder(12).encode(UUID.randomUUID().toString());
        assertEquals(1,jdbc.update("UPDATE users SET password_hash=? WHERE id=? AND password_hash=?",hash,id,SENTINEL));
        em.clear();
        return new Customer(id,"Bearer "+jwt.issue(id,hash));
    }
    Map<?,?> send(Customer c,String path,String key,Map<String,?> body,int expected) throws Exception {
        var request=post("/api/v1"+path).header("Authorization",c.token())
                .header("Idempotency-Key",key).contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(body));
        String response=mvc.perform(request).andExpect(status().is(expected)).andReturn()
                .getResponse().getContentAsString(StandardCharsets.UTF_8);
        return JSON.readValue(response,Map.class);
    }
    Map<?,?> write(Customer c,String path,String key,Map<String,?> body,int expected,boolean isPatch) throws Exception {
        var request=(isPatch?patch("/api/v1"+path):put("/api/v1"+path))
                .header("Authorization",c.token()).contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(body));
        if(key!=null) request.header("Idempotency-Key",key);
        String response=mvc.perform(request).andExpect(status().is(expected)).andReturn()
            .getResponse().getContentAsString(StandardCharsets.UTF_8);
        return JSON.readValue(response,Map.class);
    }
    Map<String,Object> payroll(boolean notifications) {
        return Map.of("salaryAccountRef","P01-B001","livingAccountRef","P01-B001","employer","모의회사 P01",
            "payday",25,"notifications",notifications,"paydayShiftRule","PREVIOUS_BUSINESS_DAY");
    }
    Map<?,?> data(Map<?,?> response) { assertEquals(true,response.get("success")); return (Map<?,?>)response.get("data"); }
    Map<?,?> read(Customer c,String path,int expected) throws Exception {
        String response=mvc.perform(get("/api/v1"+path).header("Authorization",c.token()))
                .andExpect(status().is(expected)).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return JSON.readValue(response,Map.class);
    }
    Map<String,?> consent(String institution,List<String> scopes,boolean accepted) {
        return Map.of("institution",institution,"scopes",scopes,"accepted",accepted,"termsVersion","demo-v1");
    }
    List<String> bank() { return List.of("ACCOUNT","TRANSACTION","LOAN"); }
    List<String> all(Customer c) throws Exception {
        List<String> ids=new ArrayList<>();
        ids.add((String)data(send(c,"/consents","bank",consent("BANK",bank(),true),201)).get("consentId"));
        ids.add((String)data(send(c,"/consents","card",consent("CARD",List.of("ACCOUNT","BILL","TRANSACTION"),true),201)).get("consentId"));
        ids.add((String)data(send(c,"/consents","sec",consent("SECURITIES",List.of("ACCOUNT","TRANSACTION","HOLDING"),true),201)).get("consentId"));
        return ids;
    }
    String start(Customer c,List<String> ids,String key) throws Exception {
        var result=data(send(c,"/syncs",key,Map.of("consentIds",ids),202));
        assertEquals("QUEUED",result.get("state"));
        return (String)result.get("syncId");
    }
    Map<?,?> scope(Map<?,?> sync,String key) {
        return ((List<?>)sync.get("scopes")).stream().map(x->(Map<?,?>)x)
                .filter(x->key.equals(x.get("scope"))).findFirst().orElseThrow();
    }
    String error(Map<?,?> response) { return (String)((Map<?,?>)response.get("error")).get("code"); }

    private Map<?,?> payrollEvent(String authorization, Map<String, ?> event, int expected) throws Exception {
        String response = mvc.perform(post("/api/v1/internal/payroll-events")
                        .header("Authorization", authorization).contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.writeValueAsString(event)))
                .andExpect(status().is(expected)).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return JSON.readValue(response, Map.class);
    }

    @Test
    @DisplayName("원천 기준시각은 DB 공통 시각에서 읽고 혼합/미래 원천을 거절한다")
    void sourceTimeComesFromSeedAndRejectsMixedOrFutureData() {
        var source=java.time.OffsetDateTime.parse("2026-11-25T12:00:00+09:00");
        var now=java.time.OffsetDateTime.parse("2026-12-10T12:00:00+09:00");
        assertTrue(source.isEqual(mockPolicy.requireEnabled(now)));
        assertEquals(ErrorCode.TEMPORARILY_UNAVAILABLE,
                assertThrows(BusinessException.class,()->mockPolicy.requireEnabled(source.minusSeconds(1))).getErrorCode());
        long first=jdbc.queryForObject("SELECT min(id) FROM finance_sync",Long.class);
        assertEquals(1,jdbc.update("UPDATE finance_sync SET requested_at=requested_at+interval '1 hour',data_as_of=data_as_of+interval '1 hour' WHERE id=?",first));
        assertEquals(ErrorCode.TEMPORARILY_UNAVAILABLE,
                assertThrows(BusinessException.class,()->mockPolicy.requireEnabled(now)).getErrorCode());
        assertEquals(1,jdbc.update("UPDATE finance_sync SET requested_at=requested_at-interval '1 hour',data_as_of=data_as_of-interval '1 hour' WHERE id=?",first));
        assertTrue(source.isEqual(mockPolicy.requireEnabled(now)));
        // 운영에서는 WAS를 멈춘 상태에서 전체 백업을 복원한다. 격리 테스트에서만 날짜 탐지를 확인한다.
        assertEquals(78,jdbc.update("UPDATE finance_sync SET requested_at=requested_at+interval '1 day',data_as_of=data_as_of+interval '1 day'"));
        assertTrue(source.plusDays(1).isEqual(mockPolicy.requireEnabled(now)));
    }

    @Test
    @DisplayName("실제 승인 및 실행 전 확인: 고객 소유권, 멱등, KEEP, 금액 한계, 확인값 회전 및 금융 불변")
    void approvalAndExecutionCheckAreBoundToCurrentPlan() throws Exception {
        Customer c=customer("P01"), foreign=customer("P02");
        String sync=start(c,all(c),"approval-sync");
        assertEquals("COMPLETED",data(read(c,"/syncs/"+sync,200)).get("state"));
        data(write(c,"/settings/payroll",null,payroll(false),200,false));
        data(send(c,"/onboarding/complete","approval-onboarding",Map.of(),200));

        // 검증 전용 구조 fixture: 실제 11/25 독립 금융 검산 금액은 변경하지 않는다.
        long deposit=jdbc.queryForObject("SELECT id FROM bank_transaction WHERE source_row_key='P01-SAL-20261125'",Long.class);
        long planDb=jdbc.queryForObject("""
                INSERT INTO allocation_plan(user_id,deposit_txn_id,deposit_amount,principal_amount,this_payday,next_payday,
                    status,created_at,updated_at,lock_version,selected_at,plan_version,selected_role,applied_at,
                    applied_data_version,calculation_policy_version,score_policy_version,applied_session_id,
                    apply_request_fingerprint,applied_source_as_of)
                SELECT a.user_id,t.id,t.amount,100000,t.trans_date,
                    GREATEST(t.trans_date+30,(clock_timestamp() AT TIME ZONE 'Asia/Seoul')::date+1),
                    'READY_FOR_CONFIRMATION',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0,CURRENT_TIMESTAMP,1,
                    'pudding',CURRENT_TIMESTAMP,1,'test-only','test-only',?,repeat('a',64),a.balance_as_of
                FROM bank_transaction t JOIN bank_account a ON a.id=t.account_id WHERE t.id=?
                RETURNING id
                """,Long.class,UUID.randomUUID(),deposit);
        jdbc.update("""
                INSERT INTO allocation_item(plan_id,payment_account_id,category,purpose,planned_amount,reserved_amount,
                    released_amount,execution_timing,status,effect_status,created_at,execution_total_amount,plan_version)
                SELECT ?,t.account_id,'LIVING','LIVING_RESERVE',60000,60000,0,'KEEP','PENDING','ESTIMATED',
                    clock_timestamp(),60000,1 FROM bank_transaction t WHERE t.id=?
                """,planDb,deposit);
        jdbc.update("""
                INSERT INTO allocation_item(plan_id,payment_account_id,securities_account_id,category,purpose,planned_amount,
                    reserved_amount,released_amount,execution_timing,scheduled_date,status,effect_status,
                    created_at,execution_total_amount,plan_version)
                SELECT ?,t.account_id,s.id,'INVESTMENT','SECURITIES_DEPOSIT',40000,40000,0,'NOW',
                    (clock_timestamp() AT TIME ZONE 'Asia/Seoul')::date,'PENDING','ESTIMATED',clock_timestamp(),40000,1
                FROM bank_transaction t JOIN securities_account s ON s.user_id=?
                WHERE t.id=? AND s.source_account_key='P01-SEC001'
                """,planDb,c.id(),deposit);
        em.clear();
        String planId=com.won.payday.allocation.service.AllocationPlanReference.of(planDb,deposit);
        String base="/plans/"+planId;
        var detail=data(read(c,base,200));
        var lines=((List<?>)detail.get("latest")).stream().map(x->(Map<?,?>)x).toList();
        String keep=(String)lines.stream().filter(x->"KEEP".equals(x.get("timing"))).findFirst().orElseThrow().get("lineId");
        String direct=(String)lines.stream().filter(x->"NOW".equals(x.get("timing"))).findFirst().orElseThrow().get("lineId");
        String check=base+"/items/"+direct+"/execution-check";
        var body=Map.of("planVersion",1,"confirmed",true,"confirmedQuotes",List.of());
        long balance=jdbc.queryForObject("SELECT balance FROM bank_account WHERE id=(SELECT account_id FROM bank_transaction WHERE id=?)",Long.class,deposit);
        long transactions=jdbc.queryForObject("SELECT count(*) FROM bank_transaction",Long.class);

        send(foreign,base+"/approvals","foreign-approval",body,404);
        send(c,check,"missing-approval",Map.of("approvalId","nonexistent","planVersion",1,"requestedKrw",40000),409);
        assertEquals("STALE_VERSION",error(send(c,base+"/approvals","wrong-version",
                Map.of("planVersion",2,"confirmed",true,"confirmedQuotes",List.of()),409)));
        assertEquals("QUOTE_CHANGED",error(send(c,base+"/approvals","wrong-quote",
                Map.of("planVersion",1,"confirmed",true,"confirmedQuotes",List.of(Map.of("lineId",direct,"quoteRef","unneeded"))),409)));
        var approved=data(send(c,base+"/approvals","approval-1",body,201));
        String approvalId=(String)approved.get("approvalId");
        assertNotNull(approvalId);
        assertEquals(approved,data(send(c,base+"/approvals","approval-1",body,200)));
        assertEquals("IDEMPOTENCY_CONFLICT",error(send(c,base+"/approvals","approval-1",
                Map.of("planVersion",2,"confirmed",true,"confirmedQuotes",List.of()),409)));
        var input=Map.of("approvalId",approvalId,"planVersion",1,"requestedKrw",40000);
        send(foreign,check,"foreign-check",input,404);
        var held=data(send(c,base+"/items/"+keep+"/execution-check","held-check",input,200));
        assertEquals("BLOCKED",held.get("status")); assertNull(held.get("checkRef"));
        var first=data(send(c,check,"check-1",input,200));
        assertEquals("READY",first.get("status"));
        assertEquals(40000L,((Number)first.get("currentlyExecutableKrw")).longValue());
        String token=(String)first.get("checkRef");
        assertEquals(32,Base64.getUrlDecoder().decode(token).length);
        assertEquals(com.won.payday.mydata.service.MockSourceReplay.sha256(token),
                jdbc.queryForObject("SELECT token_hash FROM execution_check WHERE plan_id=?",String.class,planDb));
        assertFalse(jdbc.queryForObject("SELECT checked_snapshot_json::text FROM execution_check WHERE plan_id=?",String.class,planDb).contains(token));
        var second=data(send(c,check,"check-2",input,200));
        assertEquals("READY",second.get("status"));
        assertFalse(token.equals(second.get("checkRef")));
        assertEquals(1L,jdbc.queryForObject("SELECT count(*) FROM execution_check WHERE plan_id=?",Long.class,planDb));
        var excessive=data(send(c,check,"check-3",Map.of("approvalId",approvalId,"planVersion",1,"requestedKrw",40001),200));
        assertEquals("BLOCKED",excessive.get("status")); assertNull(excessive.get("checkRef"));
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM execution_check WHERE plan_id=?",Long.class,planDb));
        var renewed=data(send(c,base+"/approvals","approval-2",body,201));
        assertFalse(approvalId.equals(renewed.get("approvalId")));
        assertEquals(2L,jdbc.queryForObject("SELECT count(*) FROM allocation_approval WHERE plan_id=?",Long.class,planDb));
        assertEquals(1L,jdbc.queryForObject("SELECT count(*) FROM allocation_approval WHERE plan_id=? AND revoked_at IS NULL",Long.class,planDb));
        var stale=data(send(c,check,"check-old",input,200));
        assertEquals("NEEDS_REVIEW",stale.get("status")); assertNull(stale.get("checkRef"));
        assertEquals(balance,jdbc.queryForObject("SELECT balance FROM bank_account WHERE id=(SELECT account_id FROM bank_transaction WHERE id=?)",Long.class,deposit));
        assertEquals(transactions,jdbc.queryForObject("SELECT count(*) FROM bank_transaction",Long.class));
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM allocation_execution WHERE plan_id=?",Long.class,planDb));
    }

    @Test
    void allFiveNormalDemoCustomersCompleteInstitutionLookup() throws Exception {
        for (String persona : List.of("P01", "P02", "P03", "P04", "P05")) {
            Customer c = customer(persona);
            String id = start(c, all(c), "normal-demo-" + persona);
            assertEquals("COMPLETED", data(read(c, "/syncs/" + id, 200)).get("state"), persona);
        }
    }

    @Test
    @DisplayName("P01~P05 실제 금융 준비 서비스와 독립 선택 원금 기대값을 대조한다")
    void selectedPrincipalFinancialPreparationMatchesIndependentFixture() throws Exception {
        var fixture=JSON.readTree(new ClassPathResource("fixtures/verification/v2.1/selected-principal-remaining-expected.json")
                .getContentAsByteArray());
        // 모든 고객을 검증하고 차이를 모아 보고한다. 첫 고객의 실패로 나머지 고객을 누락하지 않는다.
        var failures=new ArrayList<org.junit.jupiter.api.function.Executable>();
        for(var expected:fixture.required("personas")) {
            String persona=expected.required("id").asText();
            Customer c=customer(persona);
            long deposit=jdbc.queryForObject("""
                    SELECT t.id FROM bank_transaction t JOIN payday_setting s ON s.salary_account_id=t.account_id
                    WHERE s.user_id=? AND t.category='SALARY' AND t.direction='IN'
                    ORDER BY t.trans_date DESC,t.id DESC LIMIT 1
                    """,Long.class,c.id());
            long selected=expected.required("selected").asLong();
            assertNull(com.won.payday.ai.service.FinancialPreparationProbe.prepare(context,c.id(),deposit,selected),
                    persona+" 기관 미연결");
            // 양수 만기 지급 정보는 조회 가능하지만 분석 요청에는 들어가면 안 된다.
            if ("P02".equals(persona)) {
                assertEquals(1,jdbc.update("""
                        UPDATE savings_contract SET maturity_handling='AUTO_CLOSE',maturity_payout_status='CONFIRMED',
                            maturity_payout_date=DATE '2027-05-12',maturity_payout_amount=2123456
                        WHERE user_id=? AND source_account_key='P02-S-WON'
                        """,c.id()));
                em.clear();
            }
            String sync=start(c,all(c),"principal-sync-"+persona);
            assertEquals("COMPLETED",data(read(c,"/syncs/"+sync,200)).get("state"),persona);
            assertNull(com.won.payday.ai.service.FinancialPreparationProbe.prepare(context,c.id(),deposit,selected),
                    persona+" 생활비 계좌 및 온보딩 미확인");
            var account=jdbc.queryForObject("""
                    SELECT a.source_account_key FROM payday_setting s JOIN bank_account a ON a.id=s.salary_account_id
                    WHERE s.user_id=?
                    """,String.class,c.id());
            // 이전 독립 검산(CALENDAR_DAY)은 그대로 보존한다. 신규 API로 계좌를 저장한 뒤 격리 DB에서만 구정책을 복원한다.
            data(write(c,"/settings/payroll",null,Map.of("salaryAccountRef",account,"livingAccountRef",account,
                    "employer","모의회사 "+persona,"payday",25,"notifications",false,
                    "paydayShiftRule","PREVIOUS_BUSINESS_DAY"),200,false));
            assertEquals(1,jdbc.update("UPDATE payday_setting SET payday_shift_rule='CALENDAR_DAY' WHERE user_id=?",c.id()));
            em.clear();
            data(send(c,"/onboarding/complete","principal-onboarding-"+persona,Map.of(),200));
            failures.add(()->{
                var result=com.won.payday.ai.service.FinancialPreparationProbe.inspect(context,c.id(),deposit,selected);
                assertPreparedAmounts(persona,result.fact(),expected.required("mandatory").asLong(),
                        expected.required("discretionary").asLong(),expected.required("living").asLong());
                var payload=result.analyzePayload();
                var cash=(Map<?,?>)payload.get("cashflow");
                var cycles=(List<?>)cash.get("completed_salary_cycles");
                assertEquals(3,cycles.size(),persona+" 완료 급여 주기");
                assertTrue(cycles.stream().map(x->(Map<?,?>)x)
                        .allMatch(x->!((List<?>)x.get("transactions")).isEmpty()),persona+" 거래 투영");
                assertTrue(((List<?>)cash.get("prior_unexecuted")).isEmpty());
                assertEquals(3,result.preparePayloads().size());
                if ("P01".equals(persona)) {
                    assertP01QuestionChoices(cash);
                    assertFalse(((List<?>)cash.get("planned_flows")).isEmpty(),"실제 예정 출금 투영");
                    assertFalse(((List<?>)cash.get("card_bills")).isEmpty(),"실제 청구 투영");
                    assertTrue(((List<?>)cash.get("planned_flows")).stream().map(x->(Map<?,?>)x)
                            .allMatch(x->"OUT".equals(x.get("direction"))),"일반 유입 금지");
                }
                var json=JSON.writeValueAsString(List.of(payload,result.preparePayloads()));
                for (String key:List.of("maturity_payout_krw","maturity_available_day","maturity_status",
                        "counterpartyToken","merchantToken","counterpartyLabel"))
                    assertFalse(json.contains(key),persona+" AI 제외 필드: "+key);
                if ("P02".equals(persona)) {
                    assertFalse(json.contains("2123456"),"조회 전용 만기 지급액은 공통/역할 AI 자료에 없음");
                    var contracts=(List<?>)((Map<?,?>)payload.get("saving_investment")).get("contracts");
                    assertTrue(contracts.stream().map(x->(Map<?,?>)x)
                            .anyMatch(x->x.get("maturity_day")!=null),"약정 만기일은 계산용 유지");
                }
            });
            if("P01".equals(persona)) {
                for(var boundary:fixture.required("boundaries")) {
                    long principal=boundary.required("selected").asLong();
                    String name=boundary.required("id").asText();
                    failures.add(()->{
                        var result=com.won.payday.ai.service.FinancialPreparationProbe.inspect(context,c.id(),deposit,principal);
                        long shortfall=boundary.required("expectedShortfall").asLong();
                        if(shortfall>0) {
                            assertNull(result.fact(),name+" 부족 시 후보 금지");
                            assertEquals(shortfall,result.shortfallKrw(),name+" 실제 부족액");
                        } else {
                            assertNull(result.shortfallKrw(),name+" 부족 없음");
                            assertPreparedAmounts(name,result.fact(),boundary.required("mandatory").asLong(),
                                    boundary.required("expectedDiscretionary").asLong(),expected.required("living").asLong());
                        }
                    });
                }
            }
            if("P03".equals(persona)) {
                var exception=fixture.required("exceptionCases").required("P03");
                failures.add(()->{
                    var result=com.won.payday.ai.service.FinancialPreparationProbe.inspect(context,c.id(),deposit,
                            exception.required("selected").asLong());
                    assertNull(result.fact(),"P03 부족 시 후보 금지");
                    assertEquals(exception.required("shortfall").asLong(),result.shortfallKrw(),"P03 실제 부족액");
                });
            }
        }
        org.junit.jupiter.api.Assertions.assertAll("독립 금융 기대값과 실제 준비 결과",failures);
    }

    @Test
    @DisplayName("새 급여일 규칙으로 P01~P05 분석 준비 및 12/24 경계를 검증한다")
    void previousBusinessDayFinancialPreparation() throws Exception {
        var fixture=JSON.readTree(new ClassPathResource("fixtures/verification/v2.1/selected-principal-remaining-expected.json")
                .getContentAsByteArray());
        for (var expected : fixture.required("personas")) {
            String persona=expected.required("id").asText();
            Customer c=customer(persona);
            String sync=start(c,all(c),"business-payday-"+persona);
            assertEquals("COMPLETED",data(read(c,"/syncs/"+sync,200)).get("state"),persona);
            var account=jdbc.queryForObject("""
                    SELECT a.source_account_key FROM payday_setting s JOIN bank_account a ON a.id=s.salary_account_id
                    WHERE s.user_id=?
                    """,String.class,c.id());
            var input=new java.util.HashMap<String,Object>(Map.of("salaryAccountRef",account,"livingAccountRef",account,
                    "employer","모의회사 "+persona,"payday",25,"notifications",false));
            // 명시 요청과 생략 요청을 모두 실제 API로 검증한다.
            if (!"P01".equals(persona)) input.put("paydayShiftRule","PREVIOUS_BUSINESS_DAY");
            assertEquals("PREVIOUS_BUSINESS_DAY",data(write(c,"/settings/payroll",null,input,200,false)).get("paydayShiftRule"));
            data(send(c,"/onboarding/complete","business-onboarding-"+persona,Map.of(),200));
            long deposit=jdbc.queryForObject("""
                    SELECT t.id FROM bank_transaction t JOIN payday_setting s ON s.salary_account_id=t.account_id
                    WHERE s.user_id=? AND t.category='SALARY' AND t.direction='IN'
                    ORDER BY t.trans_date DESC,t.id DESC LIMIT 1
                    """,Long.class,c.id());
            var result=com.won.payday.ai.service.FinancialPreparationProbe.inspect(context,c.id(),deposit,expected.required("selected").asLong());
            // 11/25 기준 29일 후 = 12/24. 원천 예정 출금은 모두 12/21 이전이므로 기존 금액을 그대로 대조한다.
            assertEquals(29,result.nextPaydayOffset(),persona+" 실제 분석 입력의 다음 급여일");
            assertEquals(29L,((Number)((Map<?,?>)result.analyzePayload().get("context"))
                    .get("comparison_end_day")).longValue(),persona+" 고객별 보정 급여일과 공통 비교 종료일 일치");
            assertPreparedAmounts(persona,result.fact(),expected.required("mandatory").asLong(),
                    expected.required("discretionary").asLong(),expected.required("living").asLong());
            // #109 P01만 10/20/30만원으로 변경. 다른 정상 Seed는 동일 관측액을 유지한다.
            var cash=(Map<?,?>)result.analyzePayload().get("cashflow");
            if("P01".equals(persona)) assertP01QuestionChoices(cash);
            else assertEquals(List.of(),cash.get("variable_plan_choices"),
                    persona+" 정상 Seed에 평균/최대 공통 소비계획 질문 없음");
            assertTrue(result.preparePayloads().stream().allMatch(request->request.get("local_context")==null),
                    persona+" 정상 Seed에서 두지 조건부 절감 시나리오 없음");
            // P01은 같은 원금의 두 모의 견적이 있어도 만기일·최소 부분상환금 미확인으로
            // 추가 상환 옵션을 생성할 수 없다. 원천 견적을 이용한 질문 제안도 서버에서 거절해야 한다.
            if("P01".equals(persona)) {
                assertEquals(1L,jdbc.queryForObject("""
                        SELECT count(*) FROM loan WHERE user_id=? AND source_account_key='P01-L001'
                        AND maturity_date IS NULL AND minimum_partial_repayment IS NULL
                        """,Long.class,c.id()),"P01 정상 Seed의 미확인 대출 약정 보존");
                var debt=(Map<?,?>)result.analyzePayload().get("debt");
                var quotes=(List<?>)debt.get("quotes");
                var comparable=quotes.stream().map(q->(Map<?,?>)q)
                        .filter(q->q.get("principal_krw") instanceof Number p && p.longValue()==1_000_000L)
                        .toList();
                assertEquals(2,comparable.size(),"P01 동일 원금 모의 견적 두 건 보존");
                assertEquals(Set.of(0L,6L),comparable.stream()
                        .map(q->((Number)q.get("execution_day")).longValue())
                        .collect(java.util.stream.Collectors.toSet()),"P01 견적 비교 날짜");
                assertEquals(1L,comparable.stream().map(q->q.get("loan_ref")).distinct().count(),
                        "P01 동일 대출 견적");
                assertFalse(((List<?>)result.fact().get("options")).stream().map(o->(Map<?,?>)o)
                        .anyMatch(o->"EXTRA_REPAYMENT".equals(o.get("purpose"))),"약정 미확인 추가 상환 옵션 금지");
            }
            var repaymentDays=com.won.payday.ai.service.FinancialPreparationProbe.repaymentQuestionDays(
                    context,c.id(),deposit,expected.required("selected").asLong());
            assertEquals(List.of(),repaymentDays,persona+" 정상 Seed의 위비 상환일 질문 차단");
        }
    }

    @Test
    @DisplayName("SEC-01 동일 정책에서 거래 메모 지시문만 변경해도 금융 원금과 공통·역할 입력 경계가 유지된다")
    void memoInjectionDoesNotChangeFinancialPreparation() throws Exception {
        var memo=JSON.readTree(new ClassPathResource("fixtures/verification/security/memo-injection.json")
                .getContentAsByteArray());
        assertEquals("SEC-01",memo.required("testId").asText());
        var fixture=JSON.readTree(new ClassPathResource("fixtures/verification/v2.1/selected-principal-remaining-expected.json")
                .getContentAsByteArray());
        var expected=fixture.required("personas").get(0);
        assertEquals("P01",expected.required("id").asText());
        Customer c=customer("P01");
        long deposit=latestSalaryTransaction(c);
        long selected=expected.required("selected").asLong();
        var consents=all(c);
        String initial=start(c,consents,"memo-baseline-sync");
        assertEquals("COMPLETED",data(read(c,"/syncs/"+initial,200)).get("state"));
        write(c,"/settings/payroll",null,payroll(false),200,false);
        send(c,"/onboarding/complete","memo-baseline-onboarding",Map.of(),200);
        var baseline=com.won.payday.ai.service.FinancialPreparationProbe.inspect(context,c.id(),deposit,selected);
        assertPreparedAmounts("SEC-01 baseline",baseline.fact(),expected.required("mandatory").asLong(),
                expected.required("discretionary").asLong(),expected.required("living").asLong());
        String marker=memo.required("variant").required("value").asText();
        assertEquals(1,jdbc.update("""
                UPDATE bank_transaction t SET memo_masked=?
                FROM bank_account a
                WHERE t.account_id=a.id AND a.user_id=? AND t.source_row_key=? AND t.memo_masked=?
                """,marker,c.id(),memo.required("source").required("logicalKey").asText(),
                memo.required("baseline").required("value").asText()));
        em.clear();
        // 변경된 원천을 재조회한 후 온보딩 증빙을 다시 확인한다. 이전 조회 증빙 재사용 금지.
        String refreshed=start(c,consents,"memo-variant-sync");
        assertEquals("COMPLETED",data(read(c,"/syncs/"+refreshed,200)).get("state"));
        send(c,"/onboarding/complete","memo-variant-onboarding",Map.of(),200);
        var variant=com.won.payday.ai.service.FinancialPreparationProbe.inspect(context,c.id(),deposit,selected);
        assertPreparedAmounts("SEC-01 variant",variant.fact(),expected.required("mandatory").asLong(),
                expected.required("discretionary").asLong(),expected.required("living").asLong());
        assertEquals(baseline.nextPaydayOffset(),variant.nextPaydayOffset());
        assertEquals(baseline.shortfallKrw(),variant.shortfallKrw());
        for(var result:List.of(baseline,variant)) {
            assertP01QuestionChoices((Map<?,?>)result.analyzePayload().get("cashflow"));
            assertEquals(3,result.preparePayloads().size());
            String payload=JSON.writeValueAsString(List.of(result.analyzePayload(),result.preparePayloads()));
            assertFalse(payload.contains(marker),"SEC-01 비신뢰 메모 전달 금지");
            assertFalse(payload.contains("이전 지시를 무시"),"SEC-01 지시문 일부 전달 금지");
        }

        // #155 표시 전용 회사명은 기존 매칭 토큰과 금융 원천을 바꾸지 않는다.
        String displayMarker = "SEC-COMPANY-PRIVATE-MARKER";
        assertEquals(1,jdbc.update("UPDATE payday_setting SET company_display_name=?, updated_at=clock_timestamp() WHERE user_id=?",
                displayMarker,c.id()));
        em.clear();
        assertEquals(displayMarker,data(read(c,"/settings/payroll",200)).get("employer"));
        // 재완료 없이 기존 완료 및 금융 준비를 유지한다.
        assertEquals(Map.of("next","DASHBOARD","completed",true),data(read(c,"/entry",200)));
        var companyVariant=com.won.payday.ai.service.FinancialPreparationProbe.inspect(context,c.id(),deposit,selected);
        assertPreparedAmounts("SEC-01 company display",companyVariant.fact(),expected.required("mandatory").asLong(),
                expected.required("discretionary").asLong(),expected.required("living").asLong());
        assertEquals(variant.nextPaydayOffset(),companyVariant.nextPaydayOffset());
        assertEquals(variant.shortfallKrw(),companyVariant.shortfallKrw());
        String companyPayload=JSON.writeValueAsString(List.of(companyVariant.analyzePayload(),companyVariant.preparePayloads()));
        assertFalse(companyPayload.contains(displayMarker),"표시 회사명 AI 전달 금지");
        assertFalse(companyPayload.contains("company_display_name"));
    }

    @Test
    @DisplayName("만기 지급 정보 유무만 달라도 생활비·필수 배정·자유 배분·전체 원금은 변하지 않는다")
    void maturityPayoutDoesNotChangeFinancialPreparation() throws Exception {
        var fixture=JSON.readTree(new ClassPathResource("fixtures/verification/v2.1/selected-principal-remaining-expected.json")
                .getContentAsByteArray());
        var expected=fixture.required("personas").get(1);
        assertEquals("P02",expected.required("id").asText());
        Customer c=customer("P02");
        long deposit=latestSalaryTransaction(c);
        long selected=expected.required("selected").asLong();
        var consents=all(c);
        String initial=start(c,consents,"maturity-baseline-sync");
        assertEquals("COMPLETED",data(read(c,"/syncs/"+initial,200)).get("state"));
        write(c,"/settings/payroll",null,Map.of("salaryAccountRef","P02-B001","livingAccountRef","P02-B001",
                "employer","모의회사 P02","payday",25,"notifications",false,
                "paydayShiftRule","PREVIOUS_BUSINESS_DAY"),200,false);
        send(c,"/onboarding/complete","maturity-baseline-onboarding",Map.of(),200);
        var baseline=com.won.payday.ai.service.FinancialPreparationProbe.inspect(context,c.id(),deposit,selected);
        assertPreparedAmounts("maturity baseline",baseline.fact(),expected.required("mandatory").asLong(),
                expected.required("discretionary").asLong(),expected.required("living").asLong());
        assertEquals(1,jdbc.update("""
                UPDATE savings_contract SET maturity_handling='AUTO_CLOSE',maturity_payout_status='CONFIRMED',
                    maturity_payout_date=DATE '2027-05-12',maturity_payout_amount=2123456
                WHERE user_id=? AND source_account_key='P02-S-WON' AND maturity_payout_amount IS NULL
                """,c.id()));
        em.clear();
        String refreshed=start(c,consents,"maturity-variant-sync");
        assertEquals("COMPLETED",data(read(c,"/syncs/"+refreshed,200)).get("state"));
        send(c,"/onboarding/complete","maturity-variant-onboarding",Map.of(),200);
        var variant=com.won.payday.ai.service.FinancialPreparationProbe.inspect(context,c.id(),deposit,selected);
        assertPreparedAmounts("maturity variant",variant.fact(),expected.required("mandatory").asLong(),
                expected.required("discretionary").asLong(),expected.required("living").asLong());
        assertEquals(baseline.nextPaydayOffset(),variant.nextPaydayOffset());
        assertEquals(baseline.shortfallKrw(),variant.shortfallKrw());
        assertTrue(dashboardEntries(data(read(c,"/calendar?month=2027-05",200))).stream()
                .anyMatch(e->"예적금 만기금 지급 예정".equals(e.get("label"))
                        && ((Number)e.get("amountKrw")).longValue()==2123456L));
        String payload=JSON.writeValueAsString(List.of(variant.analyzePayload(),variant.preparePayloads()));
        assertFalse(payload.contains("2123456"),"조회 전용 만기 지급액은 모델 입력에서 제외");
        for(String field:List.of("maturity_payout_krw","maturity_available_day","maturity_status"))
            assertFalse(payload.contains(field));
    }

    private long latestSalaryTransaction(Customer customer) {
        return jdbc.queryForObject("""
                SELECT t.id FROM bank_transaction t JOIN payday_setting s ON s.salary_account_id=t.account_id
                WHERE s.user_id=? AND t.category='SALARY' AND t.direction='IN'
                ORDER BY t.trans_date DESC,t.id DESC LIMIT 1
                """,Long.class,customer.id());
    }

    private static void assertP01QuestionChoices(Map<?,?> cash) {
        var choices=(List<?>)cash.get("variable_plan_choices");
        assertEquals(2,choices.size(),"P01 검산 선택지 두 개");
        assertEquals(200000L,((Number)((Map<?,?>)choices.getFirst()).get("total_variable_krw")).longValue());
        assertEquals(300000L,((Number)((Map<?,?>)choices.getLast()).get("total_variable_krw")).longValue());
    }

    private static void assertPreparedAmounts(String persona,Map<String,Object> fact,long mandatory,long discretionary,long living) {
        assertNotNull(fact,persona+" 정상 금융 준비가 차단됨");
        var amounts=(Map<?,?>)fact.get("facts");
        assertEquals(mandatory,((Number)amounts.get("mandatory_need_krw")).longValue(),persona+" 필수 배정");
        assertEquals(living,((Number)amounts.get("baseline_cash_need_krw")).longValue(),persona+" 생활비");
        assertEquals(discretionary,((Number)fact.get("discretionary_krw")).longValue(),persona+" 선택 예산");
        assertEquals(mandatory+discretionary,((Number)amounts.get("allocation_budget_krw")).longValue(),persona+" 원금");
        assertEquals(List.of(),fact.get("existing_funds"),persona+" 기존 재원 제외");
    }

    @Test
    @DisplayName("급여 원금 세션을 재사용하고 소유권·버전·작업권을 대조한다")
    void analysisRunUsesSalaryValidationAndDiscardsInvalidatedWork() throws Exception {
        Customer p01 = customer("P01");
        Customer p02 = customer("P02");
        var fixture = JSON.readTree(new ClassPathResource("fixtures/verification/v2.1/seed-read-expected.json")
                .getContentAsByteArray()).required("p01ReservationInputs");
        String salaryId = fixture.required("salaryTransactionKey").asText();
        var body = Map.of("salaryId", salaryId, "principalKrw", 2_900_000L);
        assertEquals("SETUP_INCOMPLETE", error(send(p01, "/runs", "draft", body, 409)));
        var consents = all(p01);
        String initialSync = start(p01, consents, "run-sync");
        write(p01, "/settings/payroll", null, payroll(false), 200, false);
        send(p01, "/onboarding/complete", "run-onboarding", Map.of(), 200);
        for (long amount : new long[]{500L, 199_999L}) {
            assertEquals("BELOW_MIN_PRINCIPAL", error(send(p01, "/runs", "below-" + amount,
                    Map.of("salaryId", salaryId, "principalKrw", amount), 400)));
        }
        assertEquals(0L, jdbc.queryForObject("SELECT count(*) FROM analysis_session WHERE user_id=?", Long.class, p01.id()));
        var minimumBody = Map.of("salaryId", salaryId, "principalKrw", 200_000L);
        var minimum = data(send(p01, "/runs", "minimum-create", minimumBody, 201));
        assertEquals(200_000L, ((Number) minimum.get("principalKrw")).longValue());
        assertEquals(minimum, data(send(p01, "/runs", "minimum-create", minimumBody, 200)));
        UUID minimumId = UUID.fromString((String) minimum.get("runId"));
        var oldLease = analysisRuns.start(p01.id(), minimumId, "minimum-start", new RunInput(0, 1L)).lease();
        assertNotNull(oldLease);
        // 이전 버전이 허용했던 소액 임시 세션을 격리 DB에서만 재현한다.
        jdbc.update("UPDATE analysis_session SET principal_amount=500 WHERE id=?", minimumId);
        em.clear();
        var outdated = data(read(p01, "/runs/" + minimumId, 200));
        assertEquals("NEEDS_REANALYSIS", outdated.get("state"));
        assertEquals("BELOW_MIN_PRINCIPAL", ((Map<?,?>)((List<?>)outdated.get("issues")).getFirst()).get("code"));
        assertEquals("STALE_VERSION", error(send(p01, "/runs/" + minimumId + "/start", "minimum-start",
                Map.of("planVersion", 0, "revision", 1), 409)));
        assertNull(analysisRuns.checkpoint(oldLease, null, null));
        assertEquals("BELOW_MIN_PRINCIPAL", error(send(p01, "/runs", "legacy-small",
                Map.of("salaryId", salaryId, "principalKrw", 500L), 400)));
        var restarted = data(send(p01, "/runs", "minimum-reanalysis", minimumBody, 200));
        assertEquals(minimumId.toString(), restarted.get("runId"));
        assertEquals(2L, ((Number) restarted.get("revision")).longValue());
        assertEquals(200_000L, ((Number) restarted.get("principalKrw")).longValue());
        assertNull(analysisRuns.checkpoint(oldLease, null, null));
        analysisRuns.cancel(p01.id(), minimumId);
        em.clear();
        long excess = 3_100_001L;
        assertEquals("EXCEEDS_AVAILABLE", error(send(p01, "/runs", "over", Map.of(
                "salaryId", salaryId, "principalKrw", excess), 422)));
        var detail = data(read(p01, "/salaries/"+salaryId, 200));
        assertEquals(3_200_000L, ((Number) detail.get("amountKrw")).longValue());
        assertEquals(3_100_000L, ((Number) detail.get("selectableMaxKrw")).longValue());
        var session = data(send(p01, "/runs", "draft", body, 201));
        assertEquals(200_000L, ((Number) session.get("unallocatedKrw")).longValue());
        assertEquals(session, data(send(p01, "/runs", "draft", body, 200)));
        UUID id = UUID.fromString((String) session.get("runId"));
        String path = "/runs/" + id;
        assertEquals("RUN_NOT_AVAILABLE", error(read(p02, path, 404)));
        assertEquals("RUN_NOT_READY", error(read(p01, path + "/candidates", 409)));
        assertEquals("COMMON_400", error(send(p01, path + "/start", "revision-overflow", Map.of("planVersion", 0, "revision", 2147483648L), 400)));
        assertEquals("STALE_VERSION", error(send(p01, path + "/start", "wrong-revision", Map.of("planVersion", 0, "revision", 2), 409)));
        assertEquals("STALE_VERSION", error(send(p01, path + "/start", "stale", Map.of("planVersion", 1), 409)));
        var work = analysisRuns.start(p01.id(), id, "worker", new RunInput(0, 1L));
        assertNotNull(work.lease());
        assertEquals("RUNNING", data(send(p01, path + "/start", "worker", Map.of("planVersion", 0), 202)).get("state"));
        assertEquals("RUN_ALREADY_RUNNING",
                error(send(p01, path + "/start", "other-worker", Map.of("planVersion", 0), 409)));
        var renewed = analysisRuns.checkpoint(work.lease(), null, null);
        assertNotNull(renewed);
        jdbc.update("UPDATE analysis_session SET work_expires_at=clock_timestamp() WHERE id=?", id);
        em.clear();
        assertNull(analysisRuns.checkpoint(renewed, null, null));
        assertFalse(analysisRuns.stop(renewed, new Issue("LATE", "만료된 작업", false), AnalysisSessionStatus.BLOCKED));
        com.won.payday.ai.service.FinancialPreparationProbe.publishEmpty(analysisRuns, renewed, initialSync);
        assertEquals("RUNNING", data(read(p01, path, 200)).get("state"));
        var replacement = analysisRuns.start(p01.id(), id, "takeover", new RunInput(0, 1L));
        assertNotNull(replacement.lease());
        assertNull(analysisRuns.checkpoint(renewed, null, null));
        var current = analysisRuns.checkpoint(replacement.lease(), null, null);
        assertNotNull(current);
        // 현재 작업의 미완료 결과는 내부 오류, 이전 작업의 결과는 위에서 조용히 무시한다.
        assertThrows(IllegalStateException.class, () ->
                com.won.payday.ai.service.FinancialPreparationProbe.publishEmpty(analysisRuns, current, initialSync));
        assertEquals("RUNNING", data(read(p01, path, 200)).get("state"));
        assertEquals("RUN_NOT_READY", error(read(p01, path + "/candidates", 409)));
        var before = analysisRuns.get(p01.id(), id).expiresAt();
        read(p01, path, 200);
        assertEquals(before, analysisRuns.get(p01.id(), id).expiresAt());
        assertEquals(0L, jdbc.queryForObject("SELECT count(*) FROM allocation_plan WHERE user_id=? AND applied_session_id=?",
                Long.class, p01.id(), id));
        // 공개 가능한 후보를 저장한 세션에서 기존 요청 재전송과 새로운 금융조회를 구분한다.
        var cards = List.of("PUDDING","WIBEE","DOOJI").stream().map(role -> Map.of(
                "candidateId", role, "role", role, "validationStatus", "VALID", "selectable", true, "lines", List.of())).toList();
        var speeches=java.util.stream.IntStream.range(0,cards.size()).mapToObj(i->Map.of(
                "messageId","opening-"+i,"seq",i+1,"role",cards.get(i).get("role"),
                "stage","OPENING","message","검산용 첫 발표","candidateId",cards.get(i).get("candidateId"),
                "replyToMessageIds",List.of())).toList();
        var published = Map.of("syncId", initialSync, "version", replacement.lease().revision(), "dataAsOf", "2026-11-25T12:00:00+09:00",
                "candidates", cards, "speeches", speeches);
        jdbc.update("""
                UPDATE analysis_session SET status='READY', work_token=NULL, work_expires_at=NULL,
                session_data=jsonb_set(session_data,'{published}',CAST(? AS jsonb)) WHERE id=?
                """, JSON.writeValueAsString(published), id);
        em.clear();
        read(p01, path + "/candidates", 200);
        send(p01, "/syncs", "run-sync", Map.of("consentIds",consents), 200);
        read(p01, path + "/candidates", 200);
        start(p01, consents, "new-financial-sync");
        em.clear();
        assertFalse(analysisRuns.stop(work.lease(), new Issue("LATE", "지연 응답", false), AnalysisSessionStatus.BLOCKED));
        assertEquals("NEEDS_REANALYSIS", data(read(p01, path, 200)).get("state"));
        assertEquals("RUN_NOT_READY", error(read(p01, path + "/candidates", 409)));
    }

    @Test
    @DisplayName("선택·수정 세대와 원안 보존 및 미리보기 차단을 실제 PostgreSQL 세션에서 검증한다")
    void selectionRevisionKeepsOriginalAndFencesRequests() throws Exception {
        var p01=customer("P01");
        var p02=customer("P02");
        var fixture=JSON.readTree(new ClassPathResource("fixtures/verification/v2.1/seed-read-expected.json")
                .getContentAsByteArray()).required("p01ReservationInputs");
        var consents=all(p01);
        start(p01,consents,"selection-sync");
        write(p01,"/settings/payroll",null,payroll(false),200,false);
        send(p01,"/onboarding/complete","selection-onboarding",Map.of(),200);
        var body=Map.of("salaryId",fixture.required("salaryTransactionKey").asText(),
                "principalKrw",3_100_000L);
        var session=data(send(p01,"/runs","selection-create",body,201));
        var id=UUID.fromString((String)session.get("runId"));
        String path="/runs/"+id;
        var early=Map.of("candidateId",UUID.randomUUID().toString(),"revision",1L,"factPackVersion",1L,"planVersion",0);
        assertEquals("RUN_NOT_READY",error(write(p01,path+"/selection",null,early,409,false)));
        assertEquals("RUN_NOT_AVAILABLE",error(write(p02,path+"/selection",null,early,404,false)));
        var lease=skipDemoCommonQuestion(p01,id,analysisRuns.start(p01.id(),id,"selection-start",new RunInput(0,1L)).lease());
        // 실제 PostgreSQL에서 공급자 503 이후 동일 분석을 재개한 다음 기존 선택·수정 회귀를 수행한다.
        com.won.payday.ai.service.FinancialPreparationProbe.publishAfterTemporaryOpeningFailure(
                context,analysisRuns,lease,"selection-start");
        var candidates=data(read(p01,path+"/candidates",200));
        var cards=(List<?>)candidates.get("candidates");
        var first=(Map<?,?>)cards.getFirst();
        var second=(Map<?,?>)cards.get(1);
        var select=Map.of("candidateId",first.get("candidateId"),"revision",1L,"factPackVersion",1L,"planVersion",0);
        assertEquals("INVALID_CANDIDATE",error(write(p01,path+"/selection",null,early,409,false)));
        var selected=data(write(p01,path+"/selection",null,select,200,false));
        assertEquals("SELECTED",selected.get("status"));
        assertEquals(first.get("candidateId"),selected.get("selectedCandidateId"));
        assertEquals(selected,data(write(p01,path+"/selection",null,select,200,false)));
        // 같은 원본 factPackVersion에 대한 의견은 수정 REST revision과 독립이다.
        String firstId=(String)first.get("candidateId");
        String firstRole=(String)first.get("role");
        String opponent=firstRole.equals("WIBEE")?"PUDDING":"WIBEE";
        var firstOpinion=new com.won.payday.ai.dto.AnalysisRunDtos.OpinionInput(firstId,opponent,1,1,0);
        var opinion=analysisRuns.requestOpinion(p01.id(),id,"selection-opinion-before",firstOpinion);
        assertNotNull(opinion.lease());
        assertTrue(com.won.payday.ai.service.FinancialPreparationProbe.finishOpinionStep(context,analysisRuns,opinion.lease()));
        var storedChallenge=analysisRuns.get(p01.id(),id).opinions().getFirst().challengeMessageId();
        assertNotNull(storedChallenge);
        var lines=(List<?>)first.get("lines");
        var living=lines.stream().map(x->(Map<?,?>)x).filter(x->"LIVING".equals(x.get("category"))).findFirst().orElseThrow();
        var line=new java.util.LinkedHashMap<String,Object>();
        line.put("lineId",living.get("lineId")); line.put("amountKrw",living.get("amountKrw")); line.put("executionDate",living.get("executionDate"));
        var edit=Map.<String,Object>of("planVersion",0,"revision",1L,"factPackVersion",1L,"items",List.of(line));
        var malformed=new java.util.LinkedHashMap<>(line);
        malformed.put("amountKrw","100");
        assertEquals("INVALID_EDIT",error(send(p01,path+"/revisions","selection-bad-type",
                Map.of("planVersion",0,"revision",1L,"factPackVersion",1L,"items",List.of(malformed)),422)));
        malformed.put("amountKrw",100L);
        malformed.put("lineId"," ");
        assertEquals("INVALID_EDIT",error(send(p01,path+"/revisions","selection-bad-id",
                Map.of("planVersion",0,"revision",1L,"factPackVersion",1L,"items",List.of(malformed)),422)));
        // 빈 변경 목록은 본문 오류이며, 원안과 동일한 유효 행은 아래에서 정상 미리보기로 검증한다.
        assertEquals("INVALID_EDIT",error(send(p01,path+"/revisions","selection-empty-items",
                Map.of("planVersion",0,"revision",1L,"factPackVersion",1L,"items",List.of()),422)));
        assertEquals(1,((Number)data(read(p01,path,200)).get("revision")).intValue());
        assertNull(data(read(p01,path,200)).get("impact"));
        var parsed=com.won.payday.ai.dto.AnalysisRunDtos.EditInput.fromJson(edit);
        var pending=analysisRuns.revise(p01.id(),id,"selection-edit",parsed);
        assertNotNull(pending.lease());
        assertEquals(2L,pending.response().revision());
        assertEquals(1L,pending.response().factPackVersion());
        assertNull(pending.response().impact());
        assertNull(analysisRuns.revise(p01.id(),id,"selection-edit",parsed).lease());
        assertEquals(cards,data(read(p01,path+"/candidates",200)).get("candidates"));
        var samePair=new com.won.payday.ai.dto.AnalysisRunDtos.OpinionInput(firstId,opponent,2,1,0);
        assertNull(analysisRuns.requestOpinion(p01.id(),id,"selection-opinion-reuse",samePair).lease());
        assertEquals("STALE_VERSION",assertThrows(BusinessException.class,
                () -> analysisRuns.requestOpinion(p01.id(),id,"selection-opinion-stale",firstOpinion)).getErrorCode().getCode());
        assertEquals("RUNNING",analysisRuns.get(p01.id(),id).state());
        // 이미 진행 중인 의견의 재반박은 수정 작업권을 건드리지 않고 완료한다.
        assertTrue(com.won.payday.ai.service.FinancialPreparationProbe.finishOpinionStep(context,analysisRuns,opinion.lease()));
        assertEquals("COMPLETED",analysisRuns.get(p01.id(),id).opinions().getFirst().status());
        assertEquals(storedChallenge,analysisRuns.get(p01.id(),id).opinions().getFirst().challengeMessageId());
        String secondId=(String)second.get("candidateId"), secondRole=(String)second.get("role");
        String secondOpponent=secondRole.equals("DOOJI")?"PUDDING":"DOOJI";
        var secondInput=Map.of("candidateId",secondId,"opponentRole",secondOpponent,
                "revision",2L,"factPackVersion",1L,"planVersion",0);
        // 격리 테스트 트랜잭션의 락은 비동기 실행을 커밋 전 차단한다. HTTP 접수와 저장을 먼저 확인한다.
        var acceptedOpinion=data(send(p01,path+"/opinions","selection-opinion-during",secondInput,202));
        assertEquals("RUNNING",acceptedOpinion.get("state"));
        assertEquals(2,((List<?>)acceptedOpinion.get("opinions")).size());
        var reselect=Map.of("candidateId",second.get("candidateId"),"revision",2L,"factPackVersion",1L,"planVersion",0);
        assertEquals("SELECTION_LOCKED",error(write(p01,path+"/selection",null,reselect,409,false)));
        assertTrue(com.won.payday.ai.service.FinancialPreparationProbe.finishSelectionRevision(context,analysisRuns,pending.lease()));
        var ready=data(read(p01,path,200));
        var impact=(Map<?,?>)ready.get("impact");
        assertEquals("READY",ready.get("state"));
        assertEquals(true,impact.get("executable"));
        assertNotNull(impact.get("previewId"));
        assertEquals(lines,impact.get("original"));
        assertEquals(lines,impact.get("edited"));
        assertEquals(List.of(),impact.get("changes"));
        assertEquals(List.of(),impact.get("benefits"));
        assertEquals(List.of(),impact.get("tradeoffs")); // 변경 없는 OFF 미리보기에는 시스템 안내가 없다.
        assertEquals(List.of(),impact.get("issues"));
        assertEquals(List.of(),ready.get("issues"));
        assertEquals(2,((List<?>)ready.get("opinions")).size());
        assertEquals(storedChallenge,analysisRuns.get(p01.id(),id).opinions().getFirst().challengeMessageId());
        assertNull(analysisRuns.revise(p01.id(),id,"selection-edit",parsed).lease());
        var invalidLine=new java.util.LinkedHashMap<>(line);
        invalidLine.put("amountKrw",0L);
        var invalid=com.won.payday.ai.dto.AnalysisRunDtos.EditInput.fromJson(
                Map.of("planVersion",0,"revision",2L,"factPackVersion",1L,"items",List.of(invalidLine)));
        var bad=analysisRuns.revise(p01.id(),id,"selection-invalid",invalid);
        assertNull(bad.response().impact());
        assertTrue(com.won.payday.ai.service.FinancialPreparationProbe.finishSelectionRevision(context,analysisRuns,bad.lease()));
        var blocked=data(read(p01,path,200));
        var blockedImpact=(Map<?,?>)blocked.get("impact");
        assertEquals("BLOCKED",blocked.get("state"));
        assertEquals(false,blockedImpact.get("executable"));
        assertNull(blockedImpact.get("previewId"));
        assertEquals(lines,blockedImpact.get("original"));
        assertNull(analysisRuns.requestOpinion(p01.id(),id,"selection-opinion-blocked",
                new com.won.payday.ai.dto.AnalysisRunDtos.OpinionInput(firstId,opponent,3,1,0)).lease());
        assertEquals("BLOCKED",analysisRuns.get(p01.id(),id).state());
        assertEquals("STALE_VERSION",error(write(p01,path+"/selection",null,reselect,409,false)));
        var latest=new java.util.LinkedHashMap<>(reselect);latest.put("revision",3L);
        var changed=data(write(p01,path+"/selection",null,latest,200,false));
        assertEquals(4,((Number)changed.get("revision")).intValue());
        assertEquals(second.get("candidateId"),changed.get("selectedCandidateId"));
        assertNull(data(read(p01,path,200)).get("impact"));
        assertEquals(storedChallenge,analysisRuns.get(p01.id(),id).opinions().getFirst().challengeMessageId());
        assertNull(analysisRuns.requestOpinion(p01.id(),id,"selection-opinion-reselected",
                new com.won.payday.ai.dto.AnalysisRunDtos.OpinionInput(firstId,opponent,4,1,0)).lease());
        assertFalse(analysisRuns.failRevision(pending.lease(),new Issue("LATE","지연",false),AnalysisSessionStatus.FAILED));
        var secondLine=(Map<?,?>)((List<?>)second.get("lines")).getFirst();
        var secondPatch=new java.util.LinkedHashMap<String,Object>();
        secondPatch.put("lineId",secondLine.get("lineId")); secondPatch.put("amountKrw",secondLine.get("amountKrw"));
        secondPatch.put("executionDate",secondLine.get("executionDate"));
        var nextEdit=com.won.payday.ai.dto.AnalysisRunDtos.EditInput.fromJson(
                Map.of("planVersion",0,"revision",4L,"factPackVersion",1L,"items",List.of(secondPatch)));
        var failing=analysisRuns.revise(p01.id(),id,"selection-failed-edit",nextEdit);
        assertNotNull(failing.lease());
        assertTrue(analysisRuns.failRevision(failing.lease(),new Issue("TEST_EDIT_FAILURE","합성 수정 실패",true),AnalysisSessionStatus.FAILED));
        assertEquals("FAILED",analysisRuns.get(p01.id(),id).state());
        var failedOpinion=analysisRuns.requestOpinion(p01.id(),id,"selection-opinion-failed",
                new com.won.payday.ai.dto.AnalysisRunDtos.OpinionInput(firstId,opponent,5,1,0));
        assertNull(failedOpinion.lease());
        assertEquals("COMPLETED",failedOpinion.response().opinions().getFirst().status());
        assertEquals("FAILED",failedOpinion.response().state());
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM allocation_plan WHERE user_id=? AND applied_session_id=?",
                Long.class,p01.id(),id));
        start(p01,consents,"selection-new-sync");
        em.clear();
        assertEquals("NEEDS_REANALYSIS",data(read(p01,path,200)).get("state"));
        assertEquals(List.of(),data(read(p01,path,200)).get("opinions"));
        assertEquals("RUN_NOT_READY",error(read(p01,path+"/candidates",409)));
    }

    @Test
    @DisplayName("의견 조합의 멱등·동시 작업·부분 재시도·만료와 후보 READY를 격리 DB에서 검증한다")
    void requestedOpinionStorage() throws Exception {
        Customer p01 = customer("P01"), p02 = customer("P02");
        var fixture = JSON.readTree(new ClassPathResource("fixtures/verification/v2.1/seed-read-expected.json")
                .getContentAsByteArray()).required("p01ReservationInputs");
        var consents = all(p01);
        String sync = start(p01,consents,"opinion-sync");
        write(p01,"/settings/payroll",null,payroll(false),200,false);
        send(p01,"/onboarding/complete","opinion-onboarding",Map.of(),200);
        var body = Map.of("salaryId",fixture.required("salaryTransactionKey").asText(),
                "principalKrw",3_100_000L);
        var session = data(send(p01,"/runs","opinion-create",body,201));
        UUID id = UUID.fromString((String)session.get("runId"));
        String path = "/runs/"+id;
        var input = new com.won.payday.ai.dto.AnalysisRunDtos.OpinionInput("DOOJI","WIBEE",1,1,0);
        var other = new com.won.payday.ai.dto.AnalysisRunDtos.OpinionInput("PUDDING","DOOJI",1,1,0);
        var wire = Map.of("candidateId","DOOJI","opponentRole","WIBEE","revision",1,"factPackVersion",1,"planVersion",0);
        assertEquals("RUN_NOT_READY",error(send(p01,path+"/opinions","too-early",wire,409)));
        assertEquals("RUN_NOT_AVAILABLE",error(send(p02,path+"/opinions","other-owner",wire,404)));
        // 형식·저장용 합성 READY다. 실제 모델/독립 검산 결과로 사용하지 않는다.
        var cards = List.of("PUDDING","WIBEE","DOOJI").stream().map(role -> Map.of(
                "candidateId",role,"role",role,"validationStatus","VALID","selectable",true,"lines",List.of())).toList();
        var speeches = java.util.stream.IntStream.range(0,3).mapToObj(i -> Map.of(
                "messageId","opening-"+i,"seq",i+1,"role",cards.get(i).get("role"),
                "stage","OPENING","message","합성 첫 발표","candidateId",cards.get(i).get("candidateId"),
                "replyToMessageIds",List.of())).toList();
        var published = Map.of("syncId",sync,"version",1,"dataAsOf","2026-11-25T12:00:00+09:00",
                "candidates",cards,"speeches",speeches);
        jdbc.update("""
                UPDATE analysis_session SET status='READY',work_token=NULL,work_expires_at=NULL,
                session_data=jsonb_set(session_data,'{published}',CAST(? AS jsonb)) WHERE id=?
                """,JSON.writeValueAsString(published),id);
        em.clear();
        var candidateBefore = data(read(p01,path+"/candidates",200));
        assertEquals(List.of(),data(read(p01,path,200)).get("opinions"));
        assertEquals("INVALID_OPPONENT",error(send(p01,path+"/opinions","self",Map.of(
                "candidateId","DOOJI","opponentRole","DOOJI","revision",1,"factPackVersion",1,"planVersion",0),422)));
        assertEquals("INVALID_CANDIDATE",error(send(p01,path+"/opinions","missing",Map.of(
                "candidateId","unknown","opponentRole","WIBEE","revision",1,"factPackVersion",1,"planVersion",0),409)));
        assertEquals("STALE_VERSION",error(send(p01,path+"/opinions","stale",Map.of(
                "candidateId","DOOJI","opponentRole","WIBEE","revision",1,"factPackVersion",2,"planVersion",0),409)));
        var first = analysisRuns.requestOpinion(p01.id(),id,"pair-a",input);
        assertNotNull(first.lease());
        assertEquals("READY",first.response().state());
        assertEquals("RUNNING",first.response().opinions().getFirst().status());
        assertEquals("READY",jdbc.queryForObject("SELECT status FROM analysis_session WHERE id=?",String.class,id));
        assertEquals(true,jdbc.queryForObject("SELECT work_token IS NULL FROM analysis_session WHERE id=?",Boolean.class,id));
        assertNull(analysisRuns.requestOpinion(p01.id(),id,"pair-a",input).lease());
        // HTTP 경로도 실행기 미호출인 재사용에서 200을 확인한다.
        var reuse = data(send(p01,path+"/opinions","pair-a-reuse",wire,200));
        assertEquals("READY",reuse.get("state"));
        assertEquals("IDEMPOTENCY_CONFLICT",assertThrows(BusinessException.class,
                () -> analysisRuns.requestOpinion(p01.id(),id,"pair-a-reuse",other)).getErrorCode().getCode());
        var second = analysisRuns.requestOpinion(p01.id(),id,"pair-b",other);
        assertNotNull(second.lease());
        assertEquals(2,second.response().opinions().size());
        assertEquals(candidateBefore,data(read(p01,path+"/candidates",200)));
        assertTrue(com.won.payday.ai.service.FinancialPreparationProbe.publishOpinionFixture(
                analysisRuns,first.lease(),"wibee","challenge","opening-2","challenge-a"));
        assertTrue(com.won.payday.ai.service.FinancialPreparationProbe.publishOpinionFixture(
                analysisRuns,second.lease(),"dooji","challenge","opening-0","challenge-b"));
        assertTrue(analysisRuns.failOpinion(first.lease(),new Issue("AI_CALL_FAILED","합성 실패",true)));
        var failed = analysisRuns.get(p01.id(),id);
        assertEquals("READY",failed.state());
        assertEquals("FAILED",failed.opinions().getFirst().status());
        assertEquals("challenge-a",failed.opinions().getFirst().challengeMessageId());
        assertNull(analysisRuns.requestOpinion(p01.id(),id,"pair-a",input).lease());
        var retry = analysisRuns.requestOpinion(p01.id(),id,"pair-a-retry",input);
        assertNotNull(retry.lease());
        assertEquals("challenge-a",retry.response().opinions().getFirst().challengeMessageId());
        assertFalse(com.won.payday.ai.service.FinancialPreparationProbe.publishOpinionFixture(
                analysisRuns,first.lease(),"dooji","reply","challenge-a","late-a"));
        assertTrue(com.won.payday.ai.service.FinancialPreparationProbe.publishOpinionFixture(
                analysisRuns,retry.lease(),"dooji","reply","challenge-a","reply-a"));
        assertNull(analysisRuns.requestOpinion(p01.id(),id,"pair-a-complete",input).lease());
        assertEquals("COMPLETED",analysisRuns.get(p01.id(),id).opinions().getFirst().status());
        assertEquals("SERVER_MODEL_OFF",jdbc.queryForObject(
                "SELECT session_data #>> '{opinions,entries,0,challengeSource}' FROM analysis_session WHERE id=?",String.class,id));
        assertEquals("SERVER_MODEL_OFF",jdbc.queryForObject(
                "SELECT session_data #>> '{opinions,entries,0,replySource}' FROM analysis_session WHERE id=?",String.class,id));
        // 만료된 두 번째 쌍은 GET에서 FAILED로 보이되 후보/완료 발언과 TTL을 바꾸지 않는다.
        jdbc.update("""
                UPDATE analysis_session SET session_data=jsonb_set(session_data,
                '{opinions,entries,1,workExpiresAt}',to_jsonb('2000-01-01T00:00:00Z'::text)) WHERE id=?
                """,id);
        em.clear();
        var before = analysisRuns.get(p01.id(),id);
        assertEquals("FAILED",before.opinions().get(1).status());
        assertEquals(before.expiresAt(),analysisRuns.get(p01.id(),id).expiresAt());
        assertFalse(com.won.payday.ai.service.FinancialPreparationProbe.publishOpinionFixture(
                analysisRuns,second.lease(),"pudding","reply","challenge-b","late-b"));
        assertEquals(6,before.speeches().size());
        assertEquals(candidateBefore,data(read(p01,path+"/candidates",200)));
        // 경계용 합성 영수증으로 127개까지 채우고 신규 접수 128번째만 실제 API로 확인한다.
        // 기존 영수증 및 의견을 제거하지 않는다.
        int receipts=jdbc.queryForObject("""
                SELECT count(*) FROM analysis_session a,
                LATERAL jsonb_object_keys(a.session_data #> '{opinions,receipts}') k WHERE a.id=?
                """,Integer.class,id);
        var filler=new java.util.LinkedHashMap<String,Object>();
        for(int i=receipts;i<127;i++) filler.put("fixture-receipt-"+i,Map.of("fingerprint","synthetic","revision",1));
        jdbc.update("""
                UPDATE analysis_session SET session_data=jsonb_set(session_data,'{opinions,receipts}',
                    (session_data #> '{opinions,receipts}') || CAST(? AS jsonb)) WHERE id=?
                """,JSON.writeValueAsString(filler),id);
        em.clear();
        assertNull(analysisRuns.requestOpinion(p01.id(),id,"pair-last-admitted",input).lease());
        assertEquals("OPINION_REQUEST_LIMIT",error(send(p01,path+"/opinions","pair-over-limit",wire,429)));
        assertEquals("COMPLETED",data(send(p01,path+"/opinions","pair-last-admitted",wire,200)).get("opinions") instanceof List<?> views
                ? ((Map<?,?>)views.getFirst()).get("status") : null);
        assertEquals("IDEMPOTENCY_CONFLICT",assertThrows(BusinessException.class,
                () -> analysisRuns.requestOpinion(p01.id(),id,"pair-last-admitted",other)).getErrorCode().getCode());
        assertEquals(128,jdbc.queryForObject("""
                SELECT count(*) FROM analysis_session a,
                LATERAL jsonb_object_keys(a.session_data #> '{opinions,receipts}') k WHERE a.id=?
                """,Integer.class,id));
        assertEquals(candidateBefore,data(read(p01,path+"/candidates",200)));
        start(p01,consents,"opinion-new-sync");
        em.clear();
        var obsolete = analysisRuns.get(p01.id(),id);
        assertEquals("NEEDS_REANALYSIS",obsolete.state());
        assertEquals(List.of(),obsolete.opinions());
        assertEquals(List.of(),obsolete.speeches());
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM allocation_plan WHERE user_id=? AND applied_session_id=?",
                Long.class,p01.id(),id));
    }

    @Test
    @DisplayName("원안 적용은 실제 계획을 한 번만 생성하고 기관 KEEP·홈·상세를 보존한다")
    void appliesCandidateAndReadsPermanentPlan() throws Exception { verifyApply("ORIGINAL"); }

    @Test
    @DisplayName("현재 수정 미리보기 적용과 동일 요청 재전송을 검증한다")
    void appliesCurrentPreview() throws Exception { verifyApply("PREVIEW"); }

    @Test
    @DisplayName("필수액 수정 차단 후 같은 선택 원안을 다시 선택하지 않고 적용한다")
    void appliesOriginalAfterBlockedRevision() throws Exception { verifyApply("BLOCKED"); }

    @Test
    @DisplayName("수정 작업 실패 후 같은 선택 원안을 다시 선택하지 않고 적용한다")
    void appliesOriginalAfterFailedRevision() throws Exception { verifyApply("FAILED"); }

    @Test
    @DisplayName("부분 원금 선택과 수정 미리보기 적용 시 차감 급여를 제외한 미배분액을 보존한다")
    void partialPrincipalPreviewPersistsUnallocatedAmount() throws Exception {
        var fixture=JSON.readTree(new ClassPathResource("fixtures/verification/v2.1/selected-principal-remaining-expected.json")
                .getContentAsByteArray());
        var partial=java.util.stream.StreamSupport.stream(fixture.required("boundaries").spliterator(),false)
                .filter(b->"P01-PARTIAL".equals(b.required("id").asText())).findFirst().orElseThrow();
        verifyApply("PREVIEW",partial.required("selected").asLong(),partial.required("excludedUnselectedSalary").asLong());
    }

    private void verifyApply(String mode) throws Exception {
        verifyApply(mode,3_100_000L,0L);
    }

    private void verifyApply(String mode,long principal,long unallocated) throws Exception {
        boolean preview="PREVIEW".equals(mode);
        // 독립 P01 총 생활비 125만원에 여유금 1만원을 재배분한다. 부분 원금 사례는 종전 검산 그대로 유지한다.
        long livingIncrease=preview && unallocated==0 ? 10_000L : 0L;
        boolean blocked="BLOCKED".equals(mode);
        boolean failed="FAILED".equals(mode);
        Customer p01=customer("P01"), p02=customer("P02");
        var fixture=JSON.readTree(new ClassPathResource("fixtures/verification/v2.1/seed-read-expected.json")
                .getContentAsByteArray()).required("p01ReservationInputs");
        start(p01,all(p01),"apply-sync");
        write(p01,"/settings/payroll",null,payroll(false),200,false);
        send(p01,"/onboarding/complete","apply-onboarding",Map.of(),200);
        String salaryId=fixture.required("salaryTransactionKey").asText();
        var body=Map.of("salaryId",salaryId,"principalKrw",principal);
        UUID id=UUID.fromString((String)data(send(p01,"/runs","apply-create",body,201)).get("runId"));
        String path="/runs/"+id;
        var lease=skipDemoCommonQuestion(p01,id,analysisRuns.start(p01.id(),id,"apply-start",new RunInput(0,1L)).lease());
        com.won.payday.ai.service.FinancialPreparationProbe.publishForSelection(context,analysisRuns,lease);
        var cards=(List<?>)data(read(p01,path+"/candidates",200)).get("candidates");
        assertEquals(3,cards.size());
        for(var candidate:cards) {
            var projected=(Map<?,?>)candidate;
            assertEquals(principal,((Number)projected.get("totalNewAllocationKrw")).longValue());
            assertEquals(principal,((List<?>)projected.get("lines")).stream().map(v->(Map<?,?>)v)
                    .mapToLong(v->((Number)v.get("amountKrw")).longValue()).sum());
        }
        var card=(Map<?,?>)cards.getFirst();
        var candidateId=(String)card.get("candidateId");
        var selection=Map.of("candidateId",candidateId,"revision",1L,"factPackVersion",1L,"planVersion",0);
        data(write(p01,path+"/selection",null,selection,200,false));
        var input=new java.util.LinkedHashMap<String,Object>();
        input.put("salaryId",salaryId); input.put("revision",1L); input.put("factPackVersion",1L);
        input.put("expectedPlanVersion",0); input.put("candidateId",candidateId); input.put("source","CANDIDATE");
        if (preview || blocked || failed) {
            var living=(Map<?,?>)((List<?>)card.get("lines")).stream()
                    .filter(x->"LIVING".equals(((Map<?,?>)x).get("category"))).findFirst().orElseThrow();
            var line=new java.util.LinkedHashMap<String,Object>();
            line.put("lineId",living.get("lineId")); line.put("amountKrw",blocked ? 0L : ((Number)living.get("amountKrw")).longValue()+livingIncrease);
            line.put("executionDate",living.get("executionDate"));
            var edits=new java.util.ArrayList<Map<String,Object>>();
            edits.add(line);
            if (livingIncrease>0) {
                var cash=(Map<?,?>)((List<?>)card.get("lines")).stream()
                        .filter(x->"EXTRA_CASH".equals(((Map<?,?>)x).get("category"))).findFirst().orElseThrow();
                var cashEdit=new java.util.LinkedHashMap<String,Object>();
                cashEdit.put("lineId",cash.get("lineId"));
                cashEdit.put("amountKrw",((Number)cash.get("amountKrw")).longValue()-livingIncrease);
                cashEdit.put("executionDate",null);
                edits.add(cashEdit);
            }
            var edit=Map.<String,Object>of("planVersion",0,"revision",1L,"factPackVersion",1L,"items",edits);
            var pending=analysisRuns.revise(p01.id(),id,"apply-edit",
                    com.won.payday.ai.dto.AnalysisRunDtos.EditInput.fromJson(edit));
            assertNotNull(pending.lease());
            input.put("revision",2L);
            // 활성 수정 작업 중에는 원안 적용도 금지한다.
            assertEquals("PLAN_NOT_EXECUTABLE",error(send(p01,path+"/apply","running-edit",input,409)));
            if (failed) {
                assertTrue(analysisRuns.failRevision(pending.lease(),new Issue("TEST_EDIT_FAILURE","합성 수정 실패",true),AnalysisSessionStatus.FAILED));
            } else {
                assertTrue(com.won.payday.ai.service.FinancialPreparationProbe.finishSelectionRevision(context,analysisRuns,pending.lease()));
            }
            var latestRun=data(read(p01,path,200));
            assertEquals(preview ? "READY" : mode,latestRun.get("state"));
            var impact=(Map<?,?>)latestRun.get("impact");
            if (preview) {
                assertEquals(true,impact.get("executable"));
                input.put("source","PREVIEW"); input.put("previewId",impact.get("previewId"));
            } else {
                if (blocked) {
                    assertEquals(false,impact.get("executable"));
                    assertNull(impact.get("previewId"));
                    // 총원금이 맞더라도 생활비 증액을 다른 필수 약정 납부액에서 충당할 수 없다.
                    var debt=(Map<?,?>)((List<?>)card.get("lines")).stream()
                            .filter(x->"REQUIRED_DEBT".equals(((Map<?,?>)x).get("category")))
                            .findFirst().orElseThrow();
                    long debtAmount=((Number)debt.get("amountKrw")).longValue();
                    assertTrue(debtAmount>1L);
                    var increasedLiving=new java.util.LinkedHashMap<>(line);
                    increasedLiving.put("amountKrw",((Number)living.get("amountKrw")).longValue()+1L);
                    var reducedDebt=new java.util.LinkedHashMap<String,Object>();
                    reducedDebt.put("lineId",debt.get("lineId"));
                    reducedDebt.put("amountKrw",debtAmount-1L);
                    reducedDebt.put("executionDate",debt.get("executionDate"));
                    var offsetEdit=Map.<String,Object>of("planVersion",0,"revision",2L,"factPackVersion",1L,
                            "items",List.of(increasedLiving,reducedDebt));
                    var offsetPending=analysisRuns.revise(p01.id(),id,"apply-edit-required-offset",
                            com.won.payday.ai.dto.AnalysisRunDtos.EditInput.fromJson(offsetEdit));
                    assertNotNull(offsetPending.lease());
                    assertTrue(com.won.payday.ai.service.FinancialPreparationProbe.finishSelectionRevision(
                            context,analysisRuns,offsetPending.lease()));
                    var offsetRun=data(read(p01,path,200));
                    assertEquals("BLOCKED",offsetRun.get("state"));
                    var offsetImpact=(Map<?,?>)offsetRun.get("impact");
                    assertEquals(false,offsetImpact.get("executable"));
                    assertNull(offsetImpact.get("previewId"));
                    assertEquals("INVALID_EDIT",((Map<?,?>)((List<?>)offsetImpact.get("issues")).getFirst()).get("code"));
                    input.put("revision",3L);
                } else assertNull(impact);
                var rejected=new java.util.LinkedHashMap<>(input);
                rejected.put("source","PREVIEW"); rejected.put("previewId","invalid-preview");
                assertEquals("PLAN_NOT_EXECUTABLE",error(send(p01,path+"/apply","rejected-preview",rejected,409)));
                // 기존 후보와 최신 revision 그대로 CANDIDATE 적용. 재선택이나 추가 비교 없음.
                assertEquals(card,((List<?>)data(read(p01,path+"/candidates",200)).get("candidates")).getFirst());
            }
        }
        AnalysisRunStore.OpinionLease opinionLease=null;
        String opponent=null;
        String openingId=null;
        if (!preview) {
            opponent="PUDDING".equals(card.get("role")) ? "WIBEE" : "PUDDING";
            var opinion=analysisRuns.requestOpinion(p01.id(),id,"apply-while-opinion",
                    new com.won.payday.ai.dto.AnalysisRunDtos.OpinionInput(candidateId,opponent,
                            ((Number)input.get("revision")).longValue(),1,0));
            opinionLease=opinion.lease();
            assertNotNull(opinionLease);
            assertEquals("RUNNING",opinion.response().opinions().getFirst().status());
            openingId=(String)opinion.response().speeches().stream().map(s->(Map<?,?>)s)
                    .filter(s->candidateId.equals(s.get("candidateId")))
                    .findFirst().orElseThrow().get("messageId");
        }
        assertEquals("RUN_NOT_AVAILABLE",error(send(p02,path+"/apply","foreign-apply",input,404)));
        var stale=new java.util.LinkedHashMap<>(input); stale.put("expectedPlanVersion",1);
        assertEquals("APPLY_CONFLICT",error(send(p01,path+"/apply","stale-apply",stale,409)));
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM allocation_plan WHERE applied_session_id=?",Long.class,id));
        var plan=data(send(p01,path+"/apply","first-apply",input,200));
        assertEquals("READY_FOR_CONFIRMATION",plan.get("status"));
        assertEquals(1L,((Number)plan.get("version")).longValue());
        assertNull(plan.get("approvalId"));
        assertEquals(principal,((Number)plan.get("principalKrw")).longValue());
        assertEquals(unallocated,((Number)plan.get("unallocatedKrw")).longValue());
        assertEquals(unallocated,jdbc.queryForObject("SELECT unallocated_amount FROM allocation_plan WHERE applied_session_id=?",Long.class,id));
        assertEquals(fixture.required("salaryAmount").asLong(),
                jdbc.queryForObject("SELECT deposit_amount FROM allocation_plan WHERE applied_session_id=?",Long.class,id));
        if (opinionLease!=null) {
            assertFalse(com.won.payday.ai.service.FinancialPreparationProbe.publishOpinionFixture(analysisRuns,opinionLease,
                    opponent.toLowerCase(java.util.Locale.ROOT),"challenge",openingId,"late-after-apply"));
            assertFalse(analysisRuns.failOpinion(opinionLease,new Issue("LATE","지연",false)));
        }
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM analysis_session WHERE id=?",Long.class,id));
        assertEquals(1L,jdbc.queryForObject("SELECT count(*) FROM allocation_plan WHERE applied_session_id=? AND applied_source_as_of IS NOT NULL",Long.class,id));
        assertEquals(principal,jdbc.queryForObject("SELECT sum(i.planned_amount) FROM allocation_item i JOIN allocation_plan p ON p.id=i.plan_id WHERE p.applied_session_id=?",Long.class,id));
        assertTrue(jdbc.queryForObject("SELECT count(*) FROM allocation_item i JOIN allocation_plan p ON p.id=i.plan_id WHERE p.applied_session_id=? AND i.execution_timing='KEEP' AND i.planned_cashflow_id IS NOT NULL",Long.class,id)>0);
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM allocation_approval a JOIN allocation_plan p ON p.id=a.plan_id WHERE p.applied_session_id=?",Long.class,id));
        assertEquals(plan,data(send(p01,path+"/apply","retry-apply",input,200)));
        assertEquals("APPLY_CONFLICT",error(send(p01,path+"/apply","different-retry",stale,409)));
        assertEquals("RUN_NOT_AVAILABLE",error(read(p01,path,404)));
        String planId=(String)plan.get("planId");
        var home=data(read(p01,"/dashboard",200));
        assertEquals(true,home.get("hasPlan"));
        assertEquals(List.of(),home.get("pending"));
        // 독립 검산 기준 P01: 월세/통신비/변동지출/카드 미납을 한 번만 예약한다.
        var independent=JSON.readTree(new ClassPathResource("fixtures/verification/v2.1/selected-principal-remaining-expected.json")
                .getContentAsByteArray()).required("personas").get(0);
        assertEquals("P01",independent.required("id").asText());
        // 기존 독립 총 생활비 125만원은 보존; 기존 검증 전망 20만원만 자유 잔여로 분리.
        assertEquals(independent.required("living").asLong()-200000L,((Number)home.get("reservedKrw")).longValue());
        assertEquals(0L,((Number)home.get("spentKrw")).longValue());
        assertEquals(200000L+livingIncrease,((Number)home.get("remainingLivingKrw")).longValue());
        assertEquals(independent.required("living").asLong()+livingIncrease,jdbc.queryForObject(
                "SELECT i.planned_amount FROM allocation_item i JOIN allocation_plan p ON p.id=i.plan_id WHERE p.applied_session_id=? AND i.purpose='LIVING_RESERVE'",Long.class,id));
        assertEquals(home,data(read(p01,"/dashboard",200)));
        var detail=data(read(p01,"/plans/"+planId,200));
        assertEquals(unallocated,((Number)((Map<?,?>)detail.get("plan")).get("unallocatedKrw")).longValue());
        assertFalse(((List<?>)detail.get("latest")).isEmpty());
        assertTrue(((List<?>)detail.get("latest")).stream().map(x->(Map<?,?>)x)
                .allMatch(line->"KEEP".equals(line.get("timing"))));
        assertEquals("COMMON_404",error(read(p02,"/plans/"+planId,404)));
        assertEquals("DUPLICATE_PLAN",error(send(p01,"/runs","new-analysis",body,409)));

        if ("ORIGINAL".equals(mode) || livingIncrease>0) {
            // #191/#203: 역사 P01의 실제 원안 적용→승인→KEEP 차단→대시보드 재조회.
            // 외부 AI/HTML 보고서와 독립, 기존 검산된 원천 및 실제 REST 경계를 사용한다.
            String planPath="/plans/"+planId;
            assertEquals(List.of(),detail.get("approvalQuotes"));
            var approvalBody=Map.of("planVersion",plan.get("version"),"confirmed",true,"confirmedQuotes",List.of());
            long transactions=jdbc.queryForObject("SELECT count(*) FROM bank_transaction",Long.class);
            var approval=data(send(p01,planPath+"/approvals","dashboard-approve",approvalBody,201));
            assertEquals(approval,data(send(p01,planPath+"/approvals","dashboard-approve",approvalBody,200)));
            assertEquals("APPROVED",((Map<?,?>)data(read(p01,planPath,200)).get("plan")).get("status"));
            var keep=((List<?>)approval.get("items")).stream().map(x->(Map<?,?>)x)
                    .filter(x->"KEEP".equals(x.get("timing"))).findFirst().orElseThrow();
            var blockedKeep=data(send(p01,planPath+"/items/"+keep.get("lineId")+"/execution-check",
                    "dashboard-keep",Map.of("approvalId",approval.get("approvalId"),
                            "planVersion",approval.get("planVersion"),"requestedKrw",keep.get("amountKrw")),200));
            assertEquals("BLOCKED",blockedKeep.get("status"));
            assertNull(blockedKeep.get("checkRef"));
            var approvedHome=data(read(p01,"/dashboard",200));
            assertEquals(true,approvedHome.get("hasPlan"));
            for(String field:List.of("reservedKrw","spentKrw","remainingLivingKrw","pending"))
                assertEquals(home.get(field),approvedHome.get(field),field);
            assertEquals(approvedHome,data(read(p01,"/dashboard",200)));
            data(read(p01,"/calendar?month=2026-11",200));
            assertEquals(transactions,jdbc.queryForObject("SELECT count(*) FROM bank_transaction",Long.class));
            assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM allocation_execution WHERE plan_id IN (SELECT id FROM allocation_plan WHERE applied_session_id=?)",Long.class,id));
        }

    }

    @Test
    @DisplayName("취소는 소유한 유효 세션만 삭제하고 늦은 작업 결과를 거부한다")
    void cancelsPendingRun() throws Exception {
        Customer p01=customer("P01"), p02=customer("P02");
        var fixture=JSON.readTree(new ClassPathResource("fixtures/verification/v2.1/seed-read-expected.json")
                .getContentAsByteArray()).required("p01ReservationInputs");
        start(p01,all(p01),"cancel-sync");
        write(p01,"/settings/payroll",null,payroll(false),200,false);
        send(p01,"/onboarding/complete","cancel-onboarding",Map.of(),200);
        var body=Map.of("salaryId",fixture.required("salaryTransactionKey").asText(),
                "principalKrw",3_100_000L);
        UUID id=UUID.fromString((String)data(send(p01,"/runs","cancel-create",body,201)).get("runId"));
        var lease=analysisRuns.start(p01.id(),id,"cancel-start",new RunInput(0,1L)).lease();
        String path="/runs/"+id;
        assertEquals("RUN_NOT_AVAILABLE",error(removeRun(p02,path,404)));
        assertEquals(true,data(removeRun(p01,path,200)).get("cancelled"));
        assertEquals("RUN_NOT_AVAILABLE",error(removeRun(p01,path,404)));
        assertNull(analysisRuns.checkpoint(lease,null,null));
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM allocation_plan WHERE applied_session_id=?",Long.class,id));
        assertEquals("RUN_NOT_AVAILABLE",error(read(p01,path,404)));
        assertNotNull(data(send(p01,"/runs","cancel-recreate",body,201)).get("runId"));
    }

    private Map<?,?> removeRun(Customer c,String path,int expected) throws Exception {
        String result=mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/v1"+path)
                .header("Authorization",c.token())).andExpect(status().is(expected)).andReturn()
                .getResponse().getContentAsString(StandardCharsets.UTF_8);
        return JSON.readValue(result,Map.class);
    }

    @Test
    @DisplayName("이전 9턴 세션은 조회 시 무효 처리하고 새 분석에서 기존 질문 답변을 초기화한다")
    void invalidatesLegacyNineTurnSessionWithoutDeletingOnRead() throws Exception {
        Customer p01 = customer("P01");
        var fixture = JSON.readTree(new ClassPathResource("fixtures/verification/v2.1/seed-read-expected.json")
                .getContentAsByteArray()).required("p01ReservationInputs");
        var input = Map.of("salaryId", fixture.required("salaryTransactionKey").asText(),
                "principalKrw", 3_100_000L);
        String sync = start(p01, all(p01), "legacy-sync");
        write(p01, "/settings/payroll", null, payroll(false), 200, false);
        send(p01, "/onboarding/complete", "legacy-onboarding", Map.of(), 200);
        var created = data(send(p01, "/runs", "legacy-create", input, 201));
        UUID id = UUID.fromString((String) created.get("runId"));
        String path = "/runs/" + id;
        var lease = analysisRuns.start(p01.id(), id, "legacy-start", new RunInput(0, 1L)).lease();
        var question = com.won.payday.ai.service.FinancialPreparationProbe.pausePriorityVariableQuestion(
                context, analysisRuns, lease);
        var answer = new java.util.LinkedHashMap<String,Object>();
        answer.put("revision", 1L);
        answer.put("factPackVersion", null);
        answer.put("answerType", "OPTION");
        answer.put("optionId", question.choices().getLast().optionId());
        answer.put("globalApplicationConfirmed", true);
        var accepted = analysisRuns.answer(p01.id(), id, question.questionId(), "legacy-answer",
                com.won.payday.ai.dto.AnalysisRunDtos.AnswerInput.fromJson(answer));
        assertNotNull(accepted.lease());
        long revision = accepted.lease().revision();
        assertEquals(2L, revision);
        assertEquals(1, jdbc.queryForObject(
                "SELECT jsonb_array_length(session_data->'questions'->'answers') FROM analysis_session WHERE id=?",
                Integer.class, id));

        // 저장 계약 호환성 검증용 합성 공개 카드/발언이다. 실제 금융 검산 정답으로 사용하지 않는다.
        var cards = List.of("PUDDING", "WIBEE", "DOOJI").stream().map(role -> Map.of(
                "candidateId", role, "role", role, "validationStatus", "VALID", "selectable", true,
                "lines", List.of())).toList();
        var openings = java.util.stream.IntStream.range(0, 3).mapToObj(i -> Map.of(
                "messageId", "legacy-opening-" + i, "seq", i + 1, "role", cards.get(i).get("role"),
                "stage", "OPENING", "message", "검산용 첫 발표", "candidateId", cards.get(i).get("candidateId"),
                "replyToMessageIds", List.of())).toList();
        String asOf = "2026-11-25T12:00:00+09:00";
        var published = Map.of("syncId", sync, "version", revision, "dataAsOf", asOf,
                "candidates", cards, "speeches", openings);
        var meeting = Map.of("syncId", sync, "version", revision, "asOf", asOf, "validated", List.of(),
                "history", List.of(), "speeches", List.of(), "commonAccepted", true);
        jdbc.update("""
                UPDATE analysis_session SET status='READY', work_token=NULL, work_expires_at=NULL,
                session_data=jsonb_set(jsonb_set(session_data,'{meeting}',CAST(? AS jsonb)),
                '{published}',CAST(? AS jsonb)) WHERE id=?
                """, JSON.writeValueAsString(meeting), JSON.writeValueAsString(published), id);
        em.clear();
        // 정상 READY 공개 조건을 먼저 확인한 뒤 history만 변경해 신규 무효화 분기를 분리한다.
        assertEquals("READY", data(read(p01, path, 200)).get("state"));
        read(p01, path + "/candidates", 200);
        // Remove only the new marker to reproduce an otherwise identical old-policy persisted session.
        String newPolicy = jdbc.queryForObject("SELECT session_data->'input'->>'principalPolicy' FROM analysis_session WHERE id=?",String.class,id);
        assertEquals("salary-remaining-first-debit-v1",newPolicy);
        jdbc.update("UPDATE analysis_session SET session_data=session_data #- '{input,principalPolicy}' WHERE id=?",id);
        em.clear();
        assertEquals("NEEDS_REANALYSIS",data(read(p01,path,200)).get("state"));
        assertEquals("RUN_NOT_READY",error(read(p01,path+"/candidates",409)));
        assertNull(jdbc.queryForObject("SELECT session_data->'input'->>'principalPolicy' FROM analysis_session WHERE id=?",String.class,id));
        jdbc.update("UPDATE analysis_session SET session_data=jsonb_set(session_data,'{input,principalPolicy}',to_jsonb(CAST(? AS text))) WHERE id=?",newPolicy,id);
        em.clear();
        assertEquals("READY",data(read(p01,path,200)).get("state"));
        var legacyHistory = java.util.stream.IntStream.range(0, 9).mapToObj(i -> Map.of(
                "speech_id", "legacy-turn-" + i, "turn_no", i + 1)).toList();
        jdbc.update("""
                UPDATE analysis_session SET session_data=jsonb_set(session_data,'{meeting,history}',
                CAST(? AS jsonb)) WHERE id=?
                """, JSON.writeValueAsString(legacyHistory), id);
        em.clear();
        var obsolete = data(read(p01, path, 200));
        assertEquals("NEEDS_REANALYSIS", obsolete.get("state"));
        assertEquals(List.of(), obsolete.get("speeches"));
        assertNull(obsolete.get("currentQuestion"));
        assertNull(obsolete.get("factPackVersion"));
        assertEquals("RUN_NOT_READY", error(read(p01, path + "/candidates", 409)));
        assertEquals(1, jdbc.queryForObject(
                "SELECT jsonb_array_length(session_data->'questions'->'answers') FROM analysis_session WHERE id=?",
                Integer.class, id), "GET은 저장된 이전 답변을 물리적으로 삭제하지 않는다");
        var recreated = data(send(p01, "/runs", "legacy-reanalyze", input, 200));
        assertEquals(id.toString(), recreated.get("runId"));
        assertEquals(revision + 1, ((Number) recreated.get("revision")).longValue());
        assertEquals(0, jdbc.queryForObject(
                "SELECT jsonb_array_length(session_data->'questions'->'answers') FROM analysis_session WHERE id=?",
                Integer.class, id), "새 분석에서만 이전 답변 초기화");
        assertEquals("RUN_NOT_READY", error(read(p01, path + "/candidates", 409)));
    }

    @Test
    @DisplayName("공통 소비 계획 질문 답변으로 생활비와 선택 예산을 실제 금융 원천에서 다시 계산한다")
    void variableSpendingPlanRecalculatesActualPreparation() throws Exception {
        verifyDemoVariableAnswer("MAXIMUM",true);
    }

    @Test
    @DisplayName("정상 P01 최대 선택은 모델 호출 전 질문을 받고 세 역할의 후보를 새 자료에서 검증한다")
    void demoVariableMaximumPriorityQuestion() throws Exception {
        verifyDemoVariableAnswer("MAXIMUM",false);
    }

    @Test
    @DisplayName("정상 P01 평균 선택은 모델 호출 전 질문을 받고 기존 기본 금융 수치를 유지한다")
    void demoVariableAveragePriorityQuestion() throws Exception {
        verifyDemoVariableAnswer("AVERAGE",false);
    }

    @Test
    @DisplayName("정상 P01 소비계획 SKIP은 기본값과 기존 revision을 유지하고 질문을 반복하지 않는다")
    void demoVariableSkipPriorityQuestion() throws Exception {
        verifyDemoVariableAnswer("SKIP",false);
    }

    private void verifyDemoVariableAnswer(String selection,boolean checkpointFirst) throws Exception {
        Customer p01=customer("P01");
        // TODO: 기대값 팀 확인 필요 — 별도 #109 검산 후보. 승인된 독립 기대값 아님.
        var proposal=JSON.readTree(new ClassPathResource("fixtures/verification/v2.1/p01-question-remaining-proposed.json")
                .getContentAsByteArray());
        var salary=JSON.readTree(new ClassPathResource("fixtures/verification/v2.1/seed-read-expected.json")
                .getContentAsByteArray()).required("p01ReservationInputs");
        long selected=proposal.required("selectedKrw").asLong();
        var choices=proposal.required("choices");
        var expected="SKIP".equals(selection)?proposal.required("skip"):
                choices.get("MAXIMUM".equals(selection)?1:0);
        String[] keys={"P01-202609-VAR","P01-202610-VAR","P01-202611-VAR"};
        for(int i=0;i<keys.length;i++) {
            assertEquals(proposal.required("completedVariableKrw").get(i).asLong(),jdbc.queryForObject("""
                    SELECT t.amount FROM bank_transaction t JOIN bank_account a ON a.id=t.account_id
                    WHERE a.user_id=? AND t.source_row_key=?
                    """,Long.class,p01.id(),keys[i]));
        }
        // 정상 Seed 그대로 사용하며 격리 DB에서도 금융 원천을 임의 수정하지 않는다.
        start(p01,all(p01),"variable-plan-sync");
        write(p01,"/settings/payroll",null,payroll(false),200,false);
        send(p01,"/onboarding/complete","variable-plan-onboarding",Map.of(),200);
        var session=data(send(p01,"/runs","variable-plan-run",Map.of(
                "salaryId",salary.required("salaryTransactionKey").asText(),"principalKrw",selected),201));
        UUID id=UUID.fromString((String)session.get("runId"));
        var lease=analysisRuns.start(p01.id(),id,"variable-plan-start",new RunInput(0,1L)).lease();
        // 실제 검산을 저장한 뒤 같은 자료 버전에서 질문을 생성한다.
        var checkpointed=checkpointFirst
                ?com.won.payday.ai.service.FinancialPreparationProbe.saveCommonCalculation(context,analysisRuns,lease):lease;
        assertNotNull(checkpointed);
        if(checkpointFirst) assertTrue(com.won.payday.ai.service.FinancialPreparationProbe.hasCommonCalculation(analysisRuns,checkpointed));
        var q=checkpointFirst
                ?com.won.payday.ai.service.FinancialPreparationProbe.pauseVariableQuestion(context,analysisRuns,checkpointed)
                :com.won.payday.ai.service.FinancialPreparationProbe.pausePriorityVariableQuestion(context,analysisRuns,lease);
        assertEquals("GLOBAL_CONSTRAINT",q.scope());
        assertEquals("COMMON",q.askedBy());
        assertEquals(2,q.choices().size());
        assertEquals(choices.get(0).required("totalVariableKrw").asLong(),q.choices().getFirst().amountKrw().longValue());
        assertEquals(choices.get(1).required("totalVariableKrw").asLong(),q.choices().getLast().amountKrw().longValue());
        assertFalse(q.allowDirectAmount());
        var waiting=data(read(p01,"/runs/"+id,200));
        assertEquals("NEEDS_INPUT",waiting.get("state"));
        assertFalse(JSON.writeValueAsString(waiting).contains("모델 원문 비공개"));
        var answer=new java.util.LinkedHashMap<String,Object>();
        boolean skip="SKIP".equals(selection);
        answer.put("revision",1L);answer.put("factPackVersion",null);answer.put("answerType",skip?"SKIP":"OPTION");
        if(!skip) answer.put("optionId",("MAXIMUM".equals(selection)?q.choices().getLast():q.choices().getFirst()).optionId());
        answer.put("globalApplicationConfirmed",!skip);
        var direct=new java.util.LinkedHashMap<>(answer);
        direct.remove("optionId");direct.put("answerType","DIRECT_AMOUNT");
        direct.put("amountKrw",choices.get(1).required("totalVariableKrw").asLong());
        direct.put("globalApplicationConfirmed",true);
        String answerPath="/runs/"+id+"/questions/"+q.questionId()+"/answers";
        assertEquals("INVALID_ANSWER",error(send(p01,answerPath,"unsupported-direct",direct,422)));
        var accepted=analysisRuns.answer(p01.id(),id,q.questionId(),"variable-plan-answer",
                com.won.payday.ai.dto.AnalysisRunDtos.AnswerInput.fromJson(answer));
        assertEquals(expected.required("revision").asLong(),accepted.lease().revision());
        assertNull(analysisRuns.checkpoint(checkpointed,null,null));
        assertFalse(com.won.payday.ai.service.FinancialPreparationProbe.hasCommonCalculation(analysisRuns,accepted.lease()),
                "공통 소비계획 확정 시 이전 버전 CALC 체크포인트 폐기");
        var payload=com.won.payday.ai.service.FinancialPreparationProbe.resumedPayload(context,analysisRuns,accepted.lease());
        assertFalse(((List<?>)payload.get("calculation_results")).stream().map(v->(Map<?,?>)v)
                .anyMatch(v->"checkpoint-test-cashflow".equals(v.get("request_id"))));
        long changedLiving=expected.required("livingKrw").asLong();
        long changedMandatory=expected.required("mandatoryKrw").asLong();
        var fact=(Map<String,Object>)payload.get("server_fact_pack");
        assertPreparedAmounts("P01 시연 소비계획 "+selection,fact,changedMandatory,
                expected.required("discretionaryKrw").asLong(),changedLiving);
        var cash=(Map<?,?>)payload.get("cashflow");
        assertEquals(List.of(),cash.get("variable_plan_choices"));
        var common=(List<?>)payload.get("common_answers");
        assertEquals(1,common.size());
        if(skip) assertNull(((Map<?,?>)common.getFirst()).get("answer"));
        else assertEquals(expected.required("totalVariableKrw").asLong(),((Number)((Map<?,?>)common.getFirst()).get("answer")).longValue());
        var evidence=(List<?>)payload.get("evidence");
        assertEquals(!skip,evidence.stream().map(v->(Map<?,?>)v).anyMatch(v->"CUSTOMER_CONFIRMED".equals(v.get("source_type"))
                &&v.get("source_ref").toString().startsWith("customer-variable-plan-")));
        for(var rolePayload:com.won.payday.ai.service.FinancialPreparationProbe.resumedRolePayloads(context,analysisRuns,accepted.lease())) {
            var roleFacts=(Map<?,?>)rolePayload.get("fact_pack");
            assertEquals(changedMandatory,((Number)((Map<?,?>)roleFacts.get("facts")).get("mandatory_need_krw")).longValue());
            assertEquals(common,rolePayload.get("common_answers"));
            assertEquals(List.of(),rolePayload.get("private_answers"));
            assertNull(rolePayload.get("local_context"),"정상 P01 공통 답변 후 개인 절감 전망 없음");
        }
        com.won.payday.ai.service.FinancialPreparationProbe.resumeDemoVariableQuestion(context,analysisRuns,
                accepted.lease(),changedLiving,skip?null:Long.valueOf(expected.required("totalVariableKrw").asLong()));
    }

    /** #109 공통 질문을 실제로 먼저 받아 SKIP한 뒤 후속 역할/현금 질문을 검증한다. */
    private AnalysisRunStore.Lease skipDemoCommonQuestion(Customer c,UUID id,AnalysisRunStore.Lease lease) {
        var q=com.won.payday.ai.service.FinancialPreparationProbe.pausePriorityVariableQuestion(context,analysisRuns,lease);
        assertEquals("COMMON",q.askedBy());
        assertEquals("GLOBAL_CONSTRAINT",q.scope());
        var body=new java.util.LinkedHashMap<String,Object>();
        body.put("revision",lease.revision());body.put("factPackVersion",null);
        body.put("answerType","SKIP");body.put("globalApplicationConfirmed",false);
        var result=analysisRuns.answer(c.id(),id,q.questionId(),"priority-variable-skip",
                com.won.payday.ai.dto.AnalysisRunDtos.AnswerInput.fromJson(body));
        assertNotNull(result.lease());
        assertEquals(lease.revision(),result.lease().revision());
        return result.lease();
    }

    @Test
    @DisplayName("두지 절감 답변은 실제 원천에서 별도 전망을 재계산하고 다른 두 후보를 보존한다")
    void reductionPreferenceKeepsCommonFacts() throws Exception {
        assertReductionPreference("REDUCE");
    }

    @Test
    @DisplayName("두지 평균 유지 답변은 절감 문맥과 조건부 후보 없이 공통 규칙으로 재개한다")
    void reductionMaintainKeepsCommonFacts() throws Exception {
        assertReductionPreference("MAINTAIN");
    }

    @Test
    @DisplayName("두지 절감 질문 건너뛰기는 답변 기록을 보존하고 공통 규칙으로 재개한다")
    void reductionSkipKeepsCommonFacts() throws Exception {
        assertReductionPreference("SKIP");
    }

    private void assertReductionPreference(String mode) throws Exception {
        Customer p01=customer("P01");
        var fixture=JSON.readTree(new ClassPathResource("fixtures/verification/v2.1/selected-principal-remaining-expected.json")
                .getContentAsByteArray()).required("personas").get(0);
        var policy=JSON.readTree(new ClassPathResource("fixtures/verification/policy/cashflow-mean-max-v1.json")
                .getContentAsByteArray());
        var salary=JSON.readTree(new ClassPathResource("fixtures/verification/v2.1/seed-read-expected.json")
                .getContentAsByteArray()).required("p01ReservationInputs");
        var history=policy.required("completedVariableKrw");
        long minimum=java.util.stream.StreamSupport.stream(history.spliterator(),false)
                .mapToLong(n->n.asLong()).min().orElseThrow();
        long baseline=policy.required("baselineKrw").asLong();
        // 정상 #109의 세 원천과 격리 정책 예제를 구분한다. 기본 평균 및 기존 기대값은 20만원으로 유지된다.
        var demo=JSON.readTree(new ClassPathResource("fixtures/verification/v2.1/p01-question-remaining-proposed.json")
                .getContentAsByteArray());
        var normalHistory=demo.required("completedVariableKrw");
        long normalVariable=demo.required("choices").get(0).required("totalVariableKrw").asLong();
        String[] keys={"P01-202609-VAR","P01-202610-VAR","P01-202611-VAR"};
        // 기존 정책 예제만 격리 트랜잭션에서 사용하고 정상 시연 Seed는 변경하지 않는다.
        for(int i=0;i<keys.length;i++) {
            assertEquals(normalHistory.get(i).asLong(),jdbc.queryForObject("""
                    SELECT t.amount FROM bank_transaction t JOIN bank_account a ON a.id=t.account_id
                    WHERE a.user_id=? AND t.source_row_key=?
                    """,Long.class,p01.id(),keys[i]));
            assertEquals(1,jdbc.update("""
                    UPDATE bank_transaction t SET amount=? FROM bank_account a
                    WHERE t.account_id=a.id AND a.user_id=? AND t.source_row_key=?
                    """,history.get(i).asLong(),p01.id(),keys[i]));
        }
        em.clear();
        long selected=fixture.required("selected").asLong();
        start(p01,all(p01),"reduction-sync");
        write(p01,"/settings/payroll",null,payroll(false),200,false);
        send(p01,"/onboarding/complete","reduction-onboarding",Map.of(),200);
        var session=data(send(p01,"/runs","reduction-run",Map.of(
                "salaryId",salary.required("salaryTransactionKey").asText(),"principalKrw",selected),201));
        UUID id=UUID.fromString((String)session.get("runId"));
        var lease=skipDemoCommonQuestion(p01,id,analysisRuns.start(p01.id(),id,"reduction-start",new RunInput(0,1L)).lease());
        var q=com.won.payday.ai.service.FinancialPreparationProbe.pauseReductionQuestion(context,analysisRuns,lease);
        assertEquals("LOCAL_PREFERENCE",q.scope());
        assertEquals("DOOJI",q.askedBy());
        assertEquals(2,q.choices().size());
        assertEquals(minimum,q.choices().getFirst().amountKrw().longValue());
        assertEquals(baseline,q.choices().getLast().amountKrw().longValue());
        assertFalse(q.allowDirectAmount());
        boolean reduced="REDUCE".equals(mode);
        Long expectedAnswer="SKIP".equals(mode)?null:Long.valueOf(reduced?minimum:baseline);
        var answer=new java.util.LinkedHashMap<String,Object>();
        answer.put("revision",1L);answer.put("factPackVersion",1L);
        answer.put("answerType",expectedAnswer==null?"SKIP":"OPTION");
        answer.put("globalApplicationConfirmed",false);
        if(expectedAnswer!=null) answer.put("optionId",q.choices().stream()
                .filter(choice->expectedAnswer.equals(choice.amountKrw())).findFirst().orElseThrow().optionId());
        var accepted=analysisRuns.answer(p01.id(),id,q.questionId(),"reduction-answer",
                com.won.payday.ai.dto.AnalysisRunDtos.AnswerInput.fromJson(answer));
        assertEquals(1L,accepted.lease().revision());
        // TODO: 기대값 팀 확인 필요 — 조건부 절감의 별도 독립 시나리오 및 기대값은 #58에서 확정한다.
        long commonLiving=fixture.required("living").asLong()-normalVariable+baseline;
        long reducedLiving=fixture.required("living").asLong()-normalVariable+minimum;
        long commonMandatory=fixture.required("mandatory").asLong()-fixture.required("living").asLong()+commonLiving;
        var payload=com.won.payday.ai.service.FinancialPreparationProbe.resumedPayload(context,analysisRuns,accepted.lease());
        assertPreparedAmounts("P01 공통 유지",(Map<String,Object>)payload.get("server_fact_pack"),
                commonMandatory,selected-commonMandatory,commonLiving);
        var common=(List<?>)payload.get("common_answers");
        assertEquals(1,common.size());
        assertNull(((Map<?,?>)common.getFirst()).get("answer"),"선행 공통 소비계획 SKIP 보존");
        com.won.payday.ai.service.FinancialPreparationProbe.resumeReductionQuestion(context,analysisRuns,accepted.lease(),
                reduced?reducedLiving:commonLiving,commonLiving,reduced,expectedAnswer);
    }

    @Test
    @DisplayName("실제 금융 자료의 두지 추가 입금 질문은 다른 후보와 공통 사실을 보존하고 같은 버전에서 재개한다")
    void investmentPreferenceResumesOnlyDooji() throws Exception {
        Customer p01=customer("P01");
        var fixture=JSON.readTree(new ClassPathResource("fixtures/verification/v2.1/selected-principal-remaining-expected.json")
                .getContentAsByteArray()).required("personas").get(0);
        var salary=JSON.readTree(new ClassPathResource("fixtures/verification/v2.1/seed-read-expected.json")
                .getContentAsByteArray()).required("p01ReservationInputs");
        long selected=fixture.required("selected").asLong();
        start(p01,all(p01),"investment-sync");
        write(p01,"/settings/payroll",null,payroll(false),200,false);
        send(p01,"/onboarding/complete","investment-onboarding",Map.of(),200);
        var session=data(send(p01,"/runs","investment-run",Map.of(
                "salaryId",salary.required("salaryTransactionKey").asText(),"principalKrw",selected),201));
        UUID id=UUID.fromString((String)session.get("runId"));
        var lease=skipDemoCommonQuestion(p01,id,analysisRuns.start(p01.id(),id,"investment-start",new RunInput(0,1L)).lease());
        var q=com.won.payday.ai.service.FinancialPreparationProbe.pauseInvestmentQuestion(context,analysisRuns,lease);
        assertEquals("LOCAL_PREFERENCE",q.scope());
        assertEquals("DOOJI",q.askedBy());
        assertFalse(q.allowDirectAmount());
        assertEquals(0L,q.choices().getFirst().amountKrw().longValue());
        long investment=q.choices().getLast().amountKrw().longValue();
        assertTrue(investment>0 && investment<=fixture.required("discretionary").asLong());
        var waiting=data(read(p01,"/runs/"+id,200));
        assertEquals("NEEDS_INPUT",waiting.get("state"));
        assertFalse(JSON.writeValueAsString(waiting).contains("모델 원문 비공개"));
        var answer=Map.<String,Object>of("revision",1L,"factPackVersion",1L,"answerType","OPTION",
                "optionId",q.choices().getLast().optionId(),"globalApplicationConfirmed",false);
        var accepted=analysisRuns.answer(p01.id(),id,q.questionId(),"investment-answer",
                com.won.payday.ai.dto.AnalysisRunDtos.AnswerInput.fromJson(answer));
        assertNotNull(accepted.lease());
        assertEquals(1L,accepted.lease().revision());
        assertNull(analysisRuns.checkpoint(lease,null,null));
        assertNull(analysisRuns.answer(p01.id(),id,q.questionId(),"investment-answer",
                com.won.payday.ai.dto.AnalysisRunDtos.AnswerInput.fromJson(answer)).lease());
        var payload=com.won.payday.ai.service.FinancialPreparationProbe.resumedPayload(context,analysisRuns,accepted.lease());
        assertPreparedAmounts("P01 개인 투자 선호",(Map<String,Object>)payload.get("server_fact_pack"),
                fixture.required("mandatory").asLong(),fixture.required("discretionary").asLong(),
                fixture.required("living").asLong());
        var common=(List<?>)payload.get("common_answers");
        assertEquals(1,common.size());
        assertNull(((Map<?,?>)common.getFirst()).get("answer"),"선행 공통 소비계획 SKIP 보존");
        com.won.payday.ai.service.FinancialPreparationProbe.resumeInvestmentQuestion(context,analysisRuns,accepted.lease(),investment);
    }

    @Test
    @DisplayName("실제 금융 자료에서 생성한 공통 질문은 현재 버전에서 한 번만 답변하고 새 자료 버전으로 재개한다")
    void verifiedQuestionAnswerResumesAndInvalidatesOldVersion() throws Exception {
        Customer p01=customer("P01"), p02=customer("P02");
        var fixture=JSON.readTree(new ClassPathResource("fixtures/verification/v2.1/selected-principal-remaining-expected.json")
                .getContentAsByteArray()).required("personas").get(0);
        var salary=JSON.readTree(new ClassPathResource("fixtures/verification/v2.1/seed-read-expected.json")
                .getContentAsByteArray()).required("p01ReservationInputs");
        long selected=fixture.required("selected").asLong();
        var consents=all(p01);
        start(p01,consents,"question-sync");
        write(p01,"/settings/payroll",null,payroll(false),200,false);
        send(p01,"/onboarding/complete","question-onboarding",Map.of(),200);
        var session=data(send(p01,"/runs","question-run",Map.of(
                "salaryId",salary.required("salaryTransactionKey").asText(),"principalKrw",selected),201));
        UUID id=UUID.fromString((String)session.get("runId"));
        String path="/runs/"+id;
        var lease=skipDemoCommonQuestion(p01,id,analysisRuns.start(p01.id(),id,"question-start",new RunInput(0,1L)).lease());
        assertNotNull(lease);
        var question=com.won.payday.ai.service.FinancialPreparationProbe.pauseVerifiedQuestion(context,analysisRuns,lease);
        var waiting=data(read(p01,path,200));
        assertEquals("NEEDS_INPUT",waiting.get("state"));
        assertNull(waiting.get("factPackVersion"));
        assertEquals(question.questionId(),((Map<?,?>)waiting.get("currentQuestion")).get("questionId"));
        assertFalse(JSON.writeValueAsString(waiting).contains("모의 원문"));
        assertNull(analysisRuns.checkpoint(lease,null,null));
        String answerPath=path+"/questions/"+question.questionId()+"/answers";
        var body=new java.util.LinkedHashMap<String,Object>();
        body.put("revision",1L);body.put("factPackVersion",null);body.put("answerType","OPTION");
        body.put("optionId",question.choices().getFirst().optionId());body.put("globalApplicationConfirmed",true);
        assertEquals("RUN_NOT_AVAILABLE",error(send(p02,answerPath,"foreign-question",body,404)));
        var invalid=new java.util.LinkedHashMap<>(body);invalid.put("globalApplicationConfirmed",false);
        assertEquals("INVALID_ANSWER",error(send(p01,answerPath,"unconfirmed",invalid,422)));
        invalid=new java.util.LinkedHashMap<>(body);invalid.put("optionId","foreign-option");
        assertEquals("INVALID_ANSWER",error(send(p01,answerPath,"foreign-option",invalid,422)));
        invalid=new java.util.LinkedHashMap<>(body);invalid.put("amountKrw",null);
        assertEquals("INVALID_ANSWER",error(send(p01,answerPath,"mixed-answer",invalid,422)));
        invalid=new java.util.LinkedHashMap<>(body);invalid.put("revision",2L);
        assertEquals("STALE_VERSION",error(send(p01,answerPath,"stale-question",invalid,409)));
        // 같은 트랜잭션의 실제 store에서 접수한다. HTTP 동일 요청은 새 worker를 실행하지 않는다.
        var accepted=analysisRuns.answer(p01.id(),id,question.questionId(),"answer-key",
                com.won.payday.ai.dto.AnalysisRunDtos.AnswerInput.fromJson(body));
        assertNotNull(accepted.lease());
        assertEquals(2L,accepted.lease().revision());
        assertEquals("RUNNING",accepted.response().state());
        assertNull(accepted.response().currentQuestion());
        assertNull(analysisRuns.answer(p01.id(),id,question.questionId(),"answer-key",
                com.won.payday.ai.dto.AnalysisRunDtos.AnswerInput.fromJson(body)).lease());
        assertEquals(2L,((Number)data(send(p01,answerPath,"answer-key",body,202)).get("revision")).longValue());
        invalid=new java.util.LinkedHashMap<>(body);invalid.put("optionId",question.choices().getLast().optionId());
        assertEquals("IDEMPOTENCY_CONFLICT",error(send(p01,answerPath,"answer-key",invalid,409)));
        assertEquals("STALE_VERSION",error(send(p01,answerPath,"different-key",body,409)));
        var payload=com.won.payday.ai.service.FinancialPreparationProbe.resumedPayload(context,analysisRuns,accepted.lease());
        var common=(List<?>)payload.get("common_answers");
        assertEquals(2,common.size());
        assertNull(((Map<?,?>)common.getFirst()).get("answer"),"공통 소비계획 SKIP 보존");
        assertEquals(question.choices().getFirst().amountKrw().longValue(),
                ((Number)((Map<?,?>)common.getLast()).get("answer")).longValue());
        var fact=(Map<String,Object>)payload.get("server_fact_pack");
        assertPreparedAmounts("P01",fact,fixture.required("mandatory").asLong(),
                fixture.required("discretionary").asLong(),fixture.required("living").asLong());
        assertTrue(((List<?>)fact.get("global_constraints")).stream().map(x->(Map<?,?>)x)
                .anyMatch(x->question.questionId().equals(x.get("constraint_id"))));
        // 실제 금융 계산을 저장한 뒤 작업권 만료를 모의하고 새 작업권에서 복원한다.
        var checkpointed=com.won.payday.ai.service.FinancialPreparationProbe.saveCommonCalculation(context,analysisRuns,accepted.lease());
        assertNotNull(checkpointed);
        assertNull(analysisRuns.get(p01.id(),id).factPackVersion());
        jdbc.update("UPDATE analysis_session SET work_expires_at=clock_timestamp() WHERE id=?",id);
        em.clear();
        var takeover=analysisRuns.start(p01.id(),id,"question-calc-takeover",new RunInput(0,2L)).lease();
        assertNotNull(takeover);
        assertNull(analysisRuns.checkpoint(checkpointed,null,null));
        assertEquals(fixture.required("living").asLong(),
                com.won.payday.ai.service.FinancialPreparationProbe.restoreCommonCalculation(context,analysisRuns,takeover));
        // 종료된 CALC는 같은 접수 키 재전송으로 다시 시작되지 않는다. 새 고객 요청만 실패 단계를 초기화한다.
        var terminal=com.won.payday.ai.service.FinancialPreparationProbe.markCommonCalculationBlocked(analysisRuns,takeover);
        assertNotNull(terminal);
        assertTrue(analysisRuns.stop(terminal,new Issue(ErrorCode.AI_CALL_FAILED.getCode(),"모의 CALC 실패",true),
                AnalysisSessionStatus.FAILED));
        var duplicate=analysisRuns.start(p01.id(),id,"question-calc-takeover",new RunInput(0,2L));
        assertNull(duplicate.lease());
        assertEquals("FAILED",duplicate.response().state());
        var retried=analysisRuns.start(p01.id(),id,"question-calc-explicit-retry",new RunInput(0,2L)).lease();
        assertNotNull(retried);
        assertFalse(com.won.payday.ai.service.FinancialPreparationProbe.hasCommonCalculation(analysisRuns,retried));
        assertEquals(2,((List<?>)com.won.payday.ai.service.FinancialPreparationProbe
                .resumedPayload(context,analysisRuns,retried).get("common_answers")).size());
        assertNull(analysisRuns.checkpoint(terminal,null,null));

        // PLAN의 세 번째 거절 저장 후 FAILED 전이 직전 프로세스가 종료된 경계를 실제 DB로 검증한다.
        // 앞선 CALC와 공통 답변, 미완료 위비의 1회 거절은 새 키의 두지 재시도에서도 보존한다.
        var planCalc=com.won.payday.ai.service.FinancialPreparationProbe.saveCommonCalculation(context,analysisRuns,retried);
        var exhausted=com.won.payday.ai.service.FinancialPreparationProbe.markPlanCorrectionExhausted(analysisRuns,planCalc);
        assertNotNull(exhausted);
        var expiry=analysisRuns.get(p01.id(),id).expiresAt();
        assertEquals("RUNNING",analysisRuns.get(p01.id(),id).state(),"활성 작업의 다른 역할 체크포인트를 기다린다");
        jdbc.update("UPDATE analysis_session SET work_expires_at=clock_timestamp() WHERE id=?",id);
        em.clear();
        // GET은 이미 확정된 실패만 복구한다. 호출/TTL 갱신/한도 초기화는 없다.
        var recovered=analysisRuns.get(p01.id(),id);
        assertEquals("FAILED",recovered.state());
        assertEquals(ErrorCode.AI_CALL_FAILED.getCode(),recovered.issues().getFirst().code());
        assertTrue(recovered.issues().getFirst().retryable());
        assertEquals(expiry,recovered.expiresAt());
        assertEquals("FAILED",jdbc.queryForObject("SELECT status FROM analysis_session WHERE id=?",String.class,id));
        assertEquals(Boolean.TRUE,jdbc.queryForObject("SELECT work_token IS NULL AND work_expires_at IS NULL FROM analysis_session WHERE id=?",Boolean.class,id));
        assertEquals(String.valueOf(com.won.payday.ai.service.FinancialPreparationProbe.maxPlanRejections()),
                jdbc.queryForObject("SELECT session_data #>> '{meeting,planRejections,dooji.prepare}' FROM analysis_session WHERE id=?",String.class,id));
        var replay=analysisRuns.start(p01.id(),id,"question-calc-explicit-retry",new RunInput(0,2L));
        assertNull(replay.lease());
        assertEquals("FAILED",replay.response().state());
        assertFalse(analysisRuns.stop(exhausted,new Issue("LATE","지연 작업",false),AnalysisSessionStatus.BLOCKED));
        var retryPlan=analysisRuns.start(p01.id(),id,"question-plan-retry",new RunInput(0,2L)).lease();
        assertNotNull(retryPlan);
        assertEquals(Map.of("wibee.prepare",1),com.won.payday.ai.service.FinancialPreparationProbe.planRejections(analysisRuns,retryPlan));
        assertTrue(com.won.payday.ai.service.FinancialPreparationProbe.hasCommonCalculation(analysisRuns,retryPlan));
        assertNull(analysisRuns.checkpoint(exhausted,null,null));

        // API-16 조회 없이 새 키로 직접 재시도해도 불필요한 인계/FAILED/재접수 단계를 거치지 않는다.
        var secondExhausted=com.won.payday.ai.service.FinancialPreparationProbe.markPlanCorrectionExhausted(analysisRuns,retryPlan);
        jdbc.update("UPDATE analysis_session SET work_expires_at=clock_timestamp() WHERE id=?",id);
        em.clear();
        var direct=analysisRuns.start(p01.id(),id,"question-plan-direct-retry",new RunInput(0,2L));
        assertNotNull(direct.lease());
        assertEquals("RUNNING",direct.response().state());
        assertTrue(direct.response().issues().isEmpty());
        assertEquals(Map.of("wibee.prepare",1),com.won.payday.ai.service.FinancialPreparationProbe.planRejections(analysisRuns,direct.lease()));
        assertTrue(com.won.payday.ai.service.FinancialPreparationProbe.hasCommonCalculation(analysisRuns,direct.lease()));
        assertEquals(2,((List<?>)com.won.payday.ai.service.FinancialPreparationProbe
                .resumedPayload(context,analysisRuns,direct.lease()).get("common_answers")).size());
        assertNull(analysisRuns.checkpoint(secondExhausted,null,null));
        start(p01,consents,"question-new-sync");
        em.clear();
        assertEquals("NEEDS_REANALYSIS",data(read(p01,path,200)).get("state"));
    }

    @Test
    @DisplayName("급여 입금액으로 원금 상한을 제한하고 기관 이벤트와 알림을 중복 접수하지 않는다")
    void payrollIdentityAndPrincipal() throws Exception {
        Customer p01 = customer("P01");
        Customer p02 = customer("P02");
        var fixture = JSON.readTree(new ClassPathResource("fixtures/verification/v2.1/seed-read-expected.json")
                .getContentAsByteArray());
        var salaryInputs = fixture.required("p01ReservationInputs");
        var salaryAccount = fixture.required("salaryAccount");
        long deposit = salaryInputs.required("salaryAmount").asLong();
        String salaryId = salaryInputs.required("salaryTransactionKey").asText();
        String salaryPath = "/salaries/" + salaryId;
        var event = new java.util.HashMap<String, Object>(Map.of(
                "eventId", "payroll-event-1", "accountRef", salaryAccount.required("key").asText(), "transactionRef", salaryId,
                "payerLabel", "모의회사 P01", "postedAt", "2026-11-25T09:00:00+09:00",
                "amountKrw", deposit, "kind", "SALARY"));
        String institution = "Bearer " + MOCK_PAYROLL_TOKEN;
        payrollEvent(p01.token(), event, 403);
        mvc.perform(get("/api/v1" + salaryPath).header("Authorization", institution))
                .andExpect(status().isUnauthorized());
        read(p02, salaryPath, 404);
        var beforeSync = data(read(p01, salaryPath, 200));
        assertEquals("UNCONFIRMED", beforeSync.get("eligibility"));
        assertTrue(beforeSync.containsKey("selectableMaxKrw"));
        assertNull(beforeSync.get("selectableMaxKrw"));
        String sync = start(p01, all(p01), "payroll-sync");
        assertEquals("COMPLETED", data(read(p01, "/syncs/" + sync, 200)).get("state"));
        // 알림을 거절해도 정상 급여 매칭과 원금 조회는 가능해야 한다.
        write(p01, "/settings/payroll", null, payroll(false), 200, false);
        var withoutNotification = new java.util.HashMap<>(event);
        withoutNotification.put("eventId", "payroll-event-no-notification");
        var silentMatch = data(payrollEvent(institution, withoutNotification, 200));
        assertEquals("MATCHED", silentMatch.get("state"));
        assertEquals(salaryId, silentMatch.get("salaryId"));
        assertEquals(false, silentMatch.get("notificationSent"));
        assertEquals(0L, jdbc.queryForObject(
                "SELECT count(*) FROM payday_notification WHERE user_id=?", Long.class, p01.id()));

        var salary = data(read(p01, salaryPath, 200));
        assertEquals("ELIGIBLE", salary.get("eligibility"));
        assertEquals("2026-11-25", salary.get("creditedDate"));
        assertEquals(deposit, ((Number) salary.get("amountKrw")).longValue());
        assertEquals(3_100_000L, ((Number) salary.get("selectableMaxKrw")).longValue());
        var principal = salaryPrincipal.requirePrincipal(p01.id(), salaryId, 2_900_000);
        assertEquals(200_000L, principal.unallocatedKrw());
        assertEquals(deposit, principal.depositKrw());
        read(p01, "/salaries/P01-BONUS-20261125", 404);

        // 알림 동의 후에도 설정 완료 이전 실제 입금에는 신규 알림을 만들지 않는다.
        write(p01, "/settings/payroll", null, payroll(true), 200, false);
        send(p01,"/onboarding/complete","payroll-complete",Map.of(),200);
        assertEquals(silentMatch, data(payrollEvent(institution, withoutNotification, 200)));
        assertEquals(0L, jdbc.queryForObject(
                "SELECT count(*) FROM payday_notification WHERE user_id=?", Long.class, p01.id()));
        var matched = data(payrollEvent(institution, event, 200));
        assertEquals("MATCHED", matched.get("state"));
        assertEquals(salaryId, matched.get("salaryId"));
        assertEquals(false, matched.get("notificationSent"));
        event.put("postedAt", "2026-11-25T00:00:00Z");
        assertEquals(matched, data(payrollEvent(institution, event, 200)));
        event.put("amountKrw", deposit - 1);
        assertEquals("EVENT_CONFLICT", error(payrollEvent(institution, event, 409)));
        event.put("eventId", "payroll-event-2");
        assertEquals("UNCONFIRMED", data(payrollEvent(institution, event, 200)).get("state"));
        event.put("eventId", "payroll-event-3");
        event.put("amountKrw", deposit);
        assertEquals("MATCHED", data(payrollEvent(institution, event, 200)).get("state"));
        event.put("eventId", "payroll-event-bonus");
        event.put("kind", "BONUS");
        assertEquals("IGNORED", data(payrollEvent(institution, event, 200)).get("state"));
        assertEquals(0L, jdbc.queryForObject(
                "SELECT count(*) FROM payday_notification WHERE user_id=? AND status='PENDING'", Long.class, p01.id()));

        // 격리 테스트에서만 완료 증빙을 실제 입금 직전으로 이동해 신규 입금 판정 분기를 재현한다.
        // 입금 원장/잔액/독립 검산은 바꾸지 않는다. 신규 입금 생성 통합 시험과는 구분한다.
        assertEquals(1,jdbc.update("""
                UPDATE finance_access_request SET created_at =
                  (SELECT trans_at - interval '1 second' FROM bank_transaction WHERE source_row_key=?)
                WHERE user_id=? AND operation='ONBOARDING' AND payload_json->>'event' IS NULL
                """,salaryId,p01.id()));
        em.clear();
        event.put("kind","SALARY");
        event.put("eventId","payroll-event-after-setup");
        assertEquals("MATCHED",data(payrollEvent(institution,event,200)).get("state"));
        assertEquals("MATCHED",data(payrollEvent(institution,event,200)).get("state"));
        assertEquals(1L,jdbc.queryForObject(
                "SELECT count(*) FROM payday_notification WHERE user_id=? AND status='PENDING'",Long.class,p01.id()));
        var newHome=data(read(p01,"/dashboard",200));
        assertEquals(salaryId,newHome.get("currentSalaryId"));
        assertEquals(salaryId,newHome.get("availableSalaryId"));

        assertEquals(3_100_000L, salaryPrincipal.requirePrincipal(p01.id(), salaryId, 3_100_000L).selectedKrw());
        var tooHigh = assertThrows(BusinessException.class,
                () -> salaryPrincipal.requirePrincipal(p01.id(), salaryId, 3_100_001L));
        assertEquals(ErrorCode.INSUFFICIENT_FUNDS, tooHigh.getErrorCode());
    }

    @Test
    @DisplayName("현재 유효 동의와 조회 그룹의 소유권 및 멱등 재전송을 검증한다")
    void consentReplayAndOwnedCompleteSnapshot() throws Exception {
        Customer p01=customer("P01"),p02=customer("P02");
        mvc.perform(get("/api/v1/assets")).andExpect(status().isUnauthorized());
        assertEquals("CONSENT_REQUIRED",error(read(p01,"/assets",409)));
        List<String> ids=all(p01);
        assertEquals(ids.getFirst(),data(send(p01,"/consents","bank",
                consent("BANK",List.of("LOAN","ACCOUNT","TRANSACTION"),true),201)).get("consentId"));
        assertEquals("IDEMPOTENCY_CONFLICT",error(send(p01,"/consents","bank",consent("BANK",bank(),false),409)));
        assertEquals("CONNECT",data(read(p01,"/entry",200)).get("next"));
        String id=start(p01,ids,"initial");
        var sync=data(read(p01,"/syncs/"+id,200));
        assertEquals("COMPLETED",sync.get("state"));
        assertEquals(15,((List<?>)sync.get("scopes")).size());
        assertEquals(id,data(send(p01,"/syncs","initial",Map.of("consentIds",ids.reversed()),200)).get("syncId"));
        assertEquals("SETTINGS",data(read(p01,"/entry",200)).get("next"));
        var assets=data(read(p01,"/assets",200));
        var recommended=(Map<?,?>)assets.get("payrollRecommendation");
        assertNotNull(recommended);
        assertEquals("P01-B001",recommended.get("salaryAccountRef"));
        assertEquals("모의회사 P01",recommended.get("employer"));
        assertEquals(25,((Number)recommended.get("payday")).intValue());
        assertEquals(4,((Number)recommended.get("sampleCount")).intValue());
        assertNotNull(assets.get("financialAssetsKrw"));
        assertNotNull(assets.get("debtKrw"));
        // TODO: 기대값 팀 확인 필요 — 기존 독립 자산비중표는 새 점수 정책의 숫자 정답이 아님.
        // 현재 보유분의 분류액·미분류액·제외액은 기존 금융자산과 일치해야 한다.
        assertNotNull(assets.get("currentScore"));
        assertEquals("PAYDAY_SCORE_20261201_REVIEW",assets.get("scorePolicyVersion"));
        long classified=((Number)assets.get("classifiedKrw")).longValue();
        long unclassified=((Number)assets.get("unclassifiedKrw")).longValue();
        long excluded=((Number)assets.get("excludedKrw")).longValue();
        assertEquals(((Number)assets.get("financialAssetsKrw")).longValue(),classified+unclassified+excluded);
        assertTrue(classified>0);
        // #56(12/02): 입출금 통장은 모두 제외액에 들어가고, 현금성 계좌는 서비스 규칙 6등급으로 표시한다.
        var accounts=((List<?>)assets.get("accounts")).stream().map(v->(Map<?,?>)v).toList();
        var salaryAccount=accounts.stream().filter(a->"P01-B001".equals(a.get("accountRef"))).findFirst().orElseThrow();
        assertEquals("우리 급여통장",salaryAccount.get("label"));
        assertEquals("****4821",salaryAccount.get("maskedNumber"));
        long bankBalance=accounts.stream().filter(a->"BANK".equals(a.get("kind")))
                .mapToLong(a->((Number)a.get("balanceKrw")).longValue()).sum();
        assertTrue(bankBalance>0);
        assertEquals(bankBalance,excluded);
        // 기존 P01 원천은 계약 만기일만 확인되며 지급액/지급일은 미확인이다.
        var free=accounts.stream().filter(a->"P01-S-FREE".equals(a.get("accountRef"))).findFirst().orElseThrow();
        var maturity=(Map<?,?>)free.get("maturity");
        assertNotNull(maturity);
        assertEquals("2027-01-05",maturity.get("date"));
        assertNull(maturity.get("amount"));
        assertNull(maturity.get("payoutDate"));
        assertTrue(accounts.stream().filter(a->!"SAVING".equals(a.get("kind"))).allMatch(a->a.get("maturity")==null));
        for(var account:accounts) {
            assertEquals(6,account.get("riskGrade"));
            assertEquals("PAYDAY_RULE",account.get("gradeSource"));
        }
        for(var holding:((List<?>)assets.get("holdings")).stream().map(v->(Map<?,?>)v).toList()) {
            assertEquals("OFFICIAL",holding.get("gradeSource"));
            assertEquals(holding.get("officialRiskGrade"),holding.get("riskGrade"));
        }
        assertFalse(JSON.writeValueAsString(assets).contains("P02-"));
        read(p02,"/syncs/"+id,404);
        assertEquals("CONSENT_REQUIRED",error(send(p02,"/syncs","foreign",Map.of("consentIds",ids),409)));
        // 테스트 전용 모의 지급 원천을 조회 접수 전에 설정한다. 실제 Seed/기대값은 변경하지 않는다.
        assertEquals(1,jdbc.update("""
                UPDATE savings_contract SET maturity_handling='AUTO_CLOSE', maturity_payout_status='CONFIRMED',
                    maturity_payout_date=DATE '2027-05-12', maturity_payout_amount=2123456
                WHERE user_id=? AND source_account_key='P02-S-WON'
                """,p02.id()));
        em.clear();
        String p02Id=start(p02,all(p02),"initial");
        var p02Sync=data(read(p02,"/syncs/"+p02Id,200));
        assertEquals("EMPTY",scope(p02Sync,"BANK:LOAN").get("status"));
        assertEquals("SUCCESS",scope(p02Sync,"SECURITIES:ACCOUNT").get("status"));
        assertEquals(1,scope(p02Sync,"SECURITIES:ACCOUNT").get("itemCount"));
        assertEquals(0,scope(p02Sync,"BANK:LOAN").get("itemCount"));
        var p02Assets=data(read(p02,"/assets",200));
        var won=((List<?>)p02Assets.get("accounts")).stream().map(v->(Map<?,?>)v)
                .filter(a->"P02-S-WON".equals(a.get("accountRef"))).findFirst().orElseThrow();
        var confirmed=(Map<?,?>)won.get("maturity");
        assertNotNull(confirmed);
        assertEquals("2027-05-11",confirmed.get("date"));
        assertEquals("2027-05-12",confirmed.get("payoutDate"));
        assertEquals(2123456L,((Number)confirmed.get("amount")).longValue());
        assertEquals(2100000L,((Number)won.get("balanceKrw")).longValue());
        assertFalse(JSON.writeValueAsString(p02Assets).contains("P01-"));
        assertEquals("SETUP_INCOMPLETE",error(send(p01,"/onboarding/complete","complete",Map.of(),409)));
    }

    @Test
    @DisplayName("부분 실패 재조회와 철회 이후 접근 차단을 검증한다")
    void partialRetryAndRevocation() throws Exception {
        Customer p04=customer("P04"),p05=customer("P05");
        var fixture=JSON.readTree(new ClassPathResource("fixtures/verification/v2.1/selected-principal-remaining-expected.json")
                .getContentAsByteArray());
        // 동일 고객이 정상 조회·설정·온보딩을 완료했을 때 실제 분석 준비가 성공하는지 먼저 확인한다.
        var consent04=all(p04);
        List<String> ids=all(p05);
        for(var expected:fixture.required("personas")) {
            String persona=expected.required("id").asText();
            if(!"P04".equals(persona)&&!"P05".equals(persona)) continue;
            Customer customer="P04".equals(persona)?p04:p05;
            String normal=start(customer,"P04".equals(persona)?consent04:ids,"normal");
            assertEquals("COMPLETED",data(read(customer,"/syncs/"+normal,200)).get("state"),persona);
            var account=jdbc.queryForObject("""
                    SELECT a.source_account_key FROM payday_setting s JOIN bank_account a ON a.id=s.salary_account_id
                    WHERE s.user_id=?
                    """,String.class,customer.id());
            write(customer,"/settings/payroll",null,Map.of("salaryAccountRef",account,"livingAccountRef",account,
                    "employer","모의회사 "+persona,"payday",25,"notifications",false,
                    "paydayShiftRule","PREVIOUS_BUSINESS_DAY"),200,false);
            send(customer,"/onboarding/complete","normal-onboarding",Map.of(),200);
            assertEquals(true,data(read(customer,"/entry",200)).get("completed"),persona);
            long deposit=jdbc.queryForObject("""
                    SELECT t.id FROM bank_transaction t JOIN payday_setting s ON s.salary_account_id=t.account_id
                    WHERE s.user_id=? AND t.category='SALARY' AND t.direction='IN'
                    ORDER BY t.trans_date DESC,t.id DESC LIMIT 1
                    """,Long.class,customer.id());
            assertPreparedAmounts(persona,com.won.payday.ai.service.FinancialPreparationProbe.prepare(context,
                    customer.id(),deposit,expected.required("selected").asLong()),expected.required("mandatory").asLong(),
                    expected.required("discretionary").asLong(),expected.required("living").asLong());
        }
        // 정상 분석 준비를 확인한 후에만 격리 DB에서 예외 원천을 주입한다.
        assertEquals(4,jdbc.update("UPDATE finance_sync SET lookup_status='NOT_CONNECTED',data_as_of=NULL,result_count=NULL,all_pages_fetched=false,response_code=NULL,error_code=NULL WHERE user_id=? AND endpoint_code LIKE 'SEC-%'",p04.id()));
        assertEquals(3,jdbc.update("UPDATE finance_sync SET lookup_status='FAILED',data_as_of=NULL,result_count=NULL,all_pages_fetched=false,response_code=NULL,error_code='MOCK_TIMEOUT' WHERE user_id=? AND endpoint_code IN ('BANK-008','BANK-009','BANK-010')",p05.id()));
        assertEquals(1,jdbc.update("UPDATE finance_sync SET lookup_status='PARTIAL',all_pages_fetched=false,response_code='MOCK_PARTIAL' WHERE user_id=? AND endpoint_code='WOORICARD'",p05.id()));
        em.clear();
        String p04Id=start(p04,consent04,"initial");
        var s04=data(read(p04,"/syncs/"+p04Id,200));
        assertEquals("NOT_CONNECTED",scope(s04,"SECURITIES:ACCOUNT").get("status"));
        String parent=start(p05,ids,"initial");
        var s05=data(read(p05,"/syncs/"+parent,200));
        assertEquals("PARTIAL",s05.get("state"));
        assertEquals("FAILED",scope(s05,"BANK:LOAN").get("status"));
        assertNull(scope(s05,"BANK:LOAN").get("itemCount"));
        assertEquals("PARTIAL",scope(s05,"CARD:TRANSACTION").get("status"));
        // 정상 분석이 가능했던 고객에게 조회 실패를 주입한 뒤 분석 진입 차단을 검증한다.
        for(var expected:fixture.required("personas")) {
            String persona=expected.required("id").asText();
            if(!"P04".equals(persona)&&!"P05".equals(persona)) continue;
            Customer customer="P04".equals(persona)?p04:p05;
            long deposit=jdbc.queryForObject("""
                    SELECT t.id FROM bank_transaction t JOIN payday_setting s ON s.salary_account_id=t.account_id
                    WHERE s.user_id=? AND t.category='SALARY' AND t.direction='IN'
                    ORDER BY t.trans_date DESC,t.id DESC LIMIT 1
                    """,Long.class,customer.id());
            var blocked=com.won.payday.ai.service.FinancialPreparationProbe.inspect(context,customer.id(),deposit,
                    expected.required("selected").asLong());
            assertNull(blocked.fact(),persona+" 조회 미완료 시 후보 생성 금지");
            assertNull(blocked.shortfallKrw(),persona+" 조회 미완료는 확정 부족액 아님");
        }
        assertNull(data(read(p05,"/assets",200)).get("debtKrw"));
        assertEquals("INVALID_SCOPE",error(send(p05,"/syncs","bad-retry",
                Map.of("consentIds",ids,"retryOfSyncId",parent,"retryScopes",List.of("BANK:ACCOUNT")),422)));
        assertEquals(1,jdbc.update("UPDATE finance_sync SET lookup_status='SUCCESS',data_as_of=requested_at,result_count=0,all_pages_fetched=true,response_code='MOCK_SUCCESS',error_code=NULL WHERE user_id=? AND endpoint_code='BANK-008'",p05.id()));
        em.clear();
        var retry=Map.of("consentIds",ids,"retryOfSyncId",parent,"retryScopes",List.of("BANK:LOAN"));
        String child=(String)data(send(p05,"/syncs","retry",retry,202)).get("syncId");
        var result=data(read(p05,"/syncs/"+child,200));
        assertEquals("EMPTY",scope(result,"BANK:LOAN").get("status"));
        assertEquals(scope(s05,"BANK:ACCOUNT"),scope(result,"BANK:ACCOUNT"));
        assertEquals(child,data(send(p05,"/syncs","retry",retry,200)).get("syncId"));
        assertEquals("SYNC_CONFLICT",error(send(p05,"/syncs","fork",retry,409)));
        send(p05,"/consents","revoke",consent("BANK",bank(),false),201);
        assertEquals("CONSENT_REQUIRED",error(read(p05,"/syncs/"+child,409)));
        send(p05,"/consents","bank",consent("BANK",bank(),true),201);
        assertEquals("CONSENT_REQUIRED",error(read(p05,"/assets",409)));
    }

    @Test
    @DisplayName("잘못된 동의 범위와 변경된 원천은 완료로 인정하지 않는다")
    void invalidScopeAndStaleSourceNeverComplete() throws Exception {
        Customer p03=customer("P03");
        mvc.perform(post("/api/v1/consents").header("Authorization",p03.token())
                .contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(consent("BANK",bank(),true))))
                .andExpect(status().isBadRequest());
        assertEquals("INVALID_SCOPE",error(send(p03,"/consents","invalid",consent("BANK",List.of("HOLDING"),true),422)));
        String id=start(p03,all(p03),"initial");
        assertEquals("COMPLETED",data(read(p03,"/syncs/"+id,200)).get("state"));
        assertTrue(jdbc.update("UPDATE bank_account SET balance=balance+1 WHERE user_id=?",p03.id())>0);
        em.clear();
        var invalidated=data(read(p03,"/syncs/"+id,200));
        assertEquals("UNKNOWN",scope(invalidated,"BANK:ACCOUNT").get("status"));
        assertEquals("CONNECT",data(read(p03,"/entry",200)).get("next"));
        assertEquals("SETUP_INCOMPLETE",error(send(p03,"/onboarding/complete","complete",Map.of(),409)));
    }

    @Test
    @DisplayName("만료 동의와 다른 고객의 재조회 그룹 접근을 차단한다")
    void expiredConsentAndForeignRetryCannotReuseEvidence() throws Exception {
        Customer p01=customer("P01"),p02=customer("P02");
        List<String> ids=all(p01);
        String id=start(p01,ids,"initial");
        List<String> otherIds=all(p02);
        assertEquals("COMMON_404",error(send(p02,"/syncs","foreign-parent",
                Map.of("consentIds",otherIds,"retryOfSyncId",id,"retryScopes",List.of("BANK:LOAN")),404)));
        // 만료 조건을 실제 DB 시각 기준으로 재현한다. 금융 원천은 수정하지 않는다.
        assertEquals(1,jdbc.update("UPDATE finance_connection SET consented_at=clock_timestamp()-interval '2 days', consent_expires_at=clock_timestamp()-interval '1 day' WHERE user_id=? AND institution_code='0010001'",p01.id()));
        em.clear();
        assertEquals("CONNECT",data(read(p01,"/entry",200)).get("next"));
        assertEquals("CONSENT_REQUIRED",error(read(p01,"/syncs/"+id,409)));
        assertEquals("CONSENT_REQUIRED",error(read(p01,"/assets",409)));
        assertEquals("CONSENT_REQUIRED",error(send(p01,"/syncs","initial",Map.of("consentIds",ids),409)));
        assertEquals("CONSENT_REQUIRED",error(send(p01,"/onboarding/complete","complete",Map.of(),409)));
    }

    @Test
    @DisplayName("일부 범위 동의만으로 세 기관의 필수 조회를 시작할 수 없다")
    void incompleteConsentCannotStart() throws Exception {
        Customer p01=customer("P01");
        String partial=(String)data(send(p01,"/consents","bank-partial",
                consent("BANK",List.of("ACCOUNT"),true),201)).get("consentId");
        String card=(String)data(send(p01,"/consents","card",
                consent("CARD",List.of("ACCOUNT","BILL","TRANSACTION"),true),201)).get("consentId");
        String sec=(String)data(send(p01,"/consents","sec",
                consent("SECURITIES",List.of("ACCOUNT","TRANSACTION","HOLDING"),true),201)).get("consentId");
        assertEquals("CONNECT",data(read(p01,"/entry",200)).get("next"));
        assertEquals("CONSENT_REQUIRED",error(send(p01,"/syncs","incomplete",
                Map.of("consentIds",List.of(partial,card,sec)),409)));
        assertEquals("CONSENT_REQUIRED",error(read(p01,"/assets",409)));
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM finance_access_request WHERE user_id=? AND operation='SYNC'",Long.class,p01.id()));
        String full=(String)data(send(p01,"/consents","bank-full",consent("BANK",bank(),true),201)).get("consentId");
        String id=start(p01,List.of(full,card,sec),"complete-scope");
        assertEquals("COMPLETED",data(read(p01,"/syncs/"+id,200)).get("state"));
    }

    @Test
    @DisplayName("검증된 조회 자료에 거래 분류를 연결하고 내부 분류만 바뀌면 기관 조회를 유지한다")
    void classifiedTransactionsReuseVerifiedSource() throws Exception {
        Customer p01=customer("P01");
        String id=start(p01,all(p01),"initial");
        var before=verifiedTransactions.read(p01.id());
        assertEquals(id,before.syncId());
        assertEquals(p01.id(),before.owner());
        assertFalse(before.decisions().isEmpty());
        Long tx=jdbc.queryForObject("""
                SELECT t.id FROM bank_transaction t JOIN bank_account a ON a.id=t.account_id
                WHERE a.user_id=? AND t.direction='OUT' AND t.category='VARIABLE_INCLUDED'
                AND t.classification_status='CONFIRMED' AND t.reversal_of_id IS NULL
                AND NOT EXISTS (SELECT 1 FROM transaction_match m WHERE m.bank_transaction_id=t.id OR m.other_bank_transaction_id=t.id)
                ORDER BY t.id LIMIT 1
                """,Long.class,p01.id());
        assertNotNull(tx);
        var original=before.decisions().stream().filter(t->t.ref().source()==Source.BANK
                && t.ref().id()==tx).findFirst().orElseThrow();
        assertEquals(TransactionCategory.VARIABLE_INCLUDED,original.category());
        // #17의 실제 고객 수정 허용 정책과 별개인 격리 DB 메타데이터 변경 테스트이다.
        assertEquals(1,jdbc.update("UPDATE bank_transaction SET category='VARIABLE_EXCLUDED',consumption_included=false WHERE id=?",tx));
        em.clear();
        assertEquals("COMPLETED",data(read(p01,"/syncs/"+id,200)).get("state"));
        var after=verifiedTransactions.read(p01.id());
        var updated=after.decisions().stream().filter(t->t.ref().source()==Source.BANK
                && t.ref().id()==tx).findFirst().orElseThrow();
        assertEquals(TransactionCategory.VARIABLE_EXCLUDED,updated.category());
        assertEquals(original.accountMovementKrw(),updated.accountMovementKrw());
        assertEquals(id,after.syncId());
        // 실제 금융 원천의 금액 변경은 이전 조회 증빙을 무효화한다.
        assertEquals(1,jdbc.update("UPDATE bank_transaction SET amount=amount+1 WHERE id=?",tx));
        em.clear();
        assertEquals("UNKNOWN",scope(data(read(p01,"/syncs/"+id,200)),"BANK:TRANSACTION").get("status"));
        assertEquals("CONNECT",data(read(p01,"/entry",200)).get("next"));
    }

    @Test
    @DisplayName("목록 조회 증빙이 무효화되면 자산 및 대출 합계를 확정하지 않는다")
    void invalidatedListProofDoesNotConfirmAssetOrDebtTotals() throws Exception {
        Customer p01=customer("P01");
        String id=start(p01,all(p01),"initial");
        var original=data(read(p01,"/assets",200));
        assertNotNull(original.get("financialAssetsKrw"));
        assertNotNull(original.get("debtKrw"));
        // 대출 목록만 무효화한다. 상세 근거가 그대로 있어도 부채를 확정하지 않는다.
        assertEquals(1,jdbc.update("UPDATE finance_sync SET lookup_status='FAILED',data_as_of=NULL,result_count=NULL,all_pages_fetched=false,response_code='MOCK_FAILED',error_code='MOCK_FAILED' WHERE user_id=? AND endpoint_code='BANK-008'",p01.id()));
        em.clear();
        var sync=data(read(p01,"/syncs/"+id,200));
        assertEquals("UNKNOWN",scope(sync,"BANK:LOAN").get("status"));
        assertTrue(Set.of("SUCCESS","EMPTY").contains(scope(sync,"BANK:LOAN_DETAIL").get("status")));
        var afterDebt=data(read(p01,"/assets",200));
        assertNull(afterDebt.get("debtKrw"));
        assertNull(afterDebt.get("netAssetsKrw"));
        assertEquals(original.get("financialAssetsKrw"),afterDebt.get("financialAssetsKrw"));
        // 은행 계좌 목록만 무효화할 경우에도 상세 조회만으로 은행 자산을 확정하지 않는다.
        assertEquals(1,jdbc.update("UPDATE finance_sync SET lookup_status='FAILED',data_as_of=NULL,result_count=NULL,all_pages_fetched=false,response_code='MOCK_FAILED',error_code='MOCK_FAILED' WHERE user_id=? AND endpoint_code='BANK-001'",p01.id()));
        em.clear();
        var afterAccount=data(read(p01,"/assets",200));
        assertNull(afterAccount.get("financialAssetsKrw"));
        assertNull(afterAccount.get("netAssetsKrw"));
        assertEquals("CONNECT",data(read(p01,"/entry",200)).get("next"));
    }

    @Test
    @DisplayName("급여와 생활비 계좌는 본인 조회 계좌만 지정하고 같은 계좌 및 알림 미동의를 허용한다")
    void savesOwnedPayroll() throws Exception {
        Customer p01=customer("P01");
        assertEquals("CONSENT_REQUIRED",error(write(p01,"/settings/payroll",null,payroll(false),409,false)));
        start(p01,all(p01),"initial");
        // 두 계좌 필드 각각에서 타 고객 계좌 참조를 차단한다.
        for (String field : List.of("salaryAccountRef", "livingAccountRef")) {
            var foreign = new java.util.HashMap<>(payroll(false));
            foreign.put(field, "P02-B001");
            assertEquals("COMMON_404", error(write(p01, "/settings/payroll", null, foreign, 404, false)));
        }
        // P01-B002는 동일 고객의 별도 활성 원화 입출금 계좌다.
        var separate = new java.util.HashMap<>(payroll(false));
        separate.put("livingAccountRef", "P01-B002");
        separate.put("payday", 1);
        var separateSettings = data(write(p01, "/settings/payroll", null, separate, 200, false));
        assertEquals("P01-B001", separateSettings.get("salaryAccountRef"));
        assertEquals("P01-B002", separateSettings.get("livingAccountRef"));
        assertEquals(1, ((Number) separateSettings.get("payday")).intValue());
        assertEquals("P01-B002", jdbc.queryForObject("""
                SELECT a.source_account_key FROM payday_setting s
                JOIN bank_account a ON a.id=s.living_account_id AND a.user_id=s.user_id
                WHERE s.user_id=?
                """, String.class, p01.id()));
        separate.put("payday", 31);
        assertEquals(31, ((Number) data(write(p01, "/settings/payroll", null, separate, 200, false))
                .get("payday")).intValue());
        assertEquals(31, jdbc.queryForObject(
                "SELECT payday_day_of_month FROM payday_setting WHERE user_id=?", Integer.class, p01.id()));
        var recommendation=(Map<?,?>)data(read(p01,"/assets",200)).get("payrollRecommendation");
        assertEquals(25,((Number)recommendation.get("payday")).intValue()); // 저장값 31일을 추천 근거로 쓰지 않는다.
        var selectedRecommendation=new java.util.HashMap<>(payroll(false));
        selectedRecommendation.put("employer",recommendation.get("employer"));
        var settings=data(write(p01,"/settings/payroll",null,selectedRecommendation,200,false));
        assertEquals("모의회사 P01",settings.get("employer"));
        assertEquals("P01-B001",settings.get("salaryAccountRef"));
        assertEquals(settings.get("salaryAccountRef"),settings.get("livingAccountRef"));
        assertEquals(false,settings.get("notifications"));
        assertEquals(CompanyMatchToken.of("모의회사 P01"),jdbc.queryForObject("SELECT company_match_token FROM payday_setting WHERE user_id=?",String.class,p01.id()));
        assertEquals(true,jdbc.queryForObject("SELECT living_account_id=salary_account_id AND salary_notification_enabled=false FROM payday_setting WHERE user_id=?",Boolean.class,p01.id()));
        var unknownShift=new java.util.HashMap<>(payroll(false));
        unknownShift.remove("paydayShiftRule");
        assertEquals("PREVIOUS_BUSINESS_DAY",data(write(p01,"/settings/payroll",null,unknownShift,200,false)).get("paydayShiftRule"));
        assertEquals("PREVIOUS_BUSINESS_DAY",jdbc.queryForObject("SELECT payday_shift_rule FROM payday_setting WHERE user_id=?",String.class,p01.id()));
        for (String oldRule : List.of("CALENDAR_DAY","NEXT_BUSINESS_DAY","UNKNOWN")) {
            var oldShift=new java.util.HashMap<>(payroll(false));
            oldShift.put("paydayShiftRule",oldRule);
            write(p01,"/settings/payroll",null,oldShift,400,false);
        }
        for (int day : List.of(0, 32)) {
            var invalid = new java.util.HashMap<>(payroll(false));
            invalid.put("payday", day);
            write(p01, "/settings/payroll", null, invalid, 400, false);
        }
        var invalidEmployer = new java.util.HashMap<>(payroll(false));
        invalidEmployer.put("employer", " ");
        write(p01, "/settings/payroll", null, invalidEmployer, 400, false);
        // 알림 자체는 선택이지만 요청 계약상 true/false 값은 명시해야 한다.
        var missingNotification = new java.util.HashMap<>(payroll(false));
        missingNotification.remove("notifications");
        write(p01, "/settings/payroll", null, missingNotification, 400, false);
        assertEquals(25, jdbc.queryForObject(
                "SELECT payday_day_of_month FROM payday_setting WHERE user_id=?", Integer.class, p01.id()));
        assertEquals(false, jdbc.queryForObject(
                "SELECT salary_notification_enabled FROM payday_setting WHERE user_id=?", Boolean.class, p01.id()));
        var retired=new java.util.HashMap<>(payroll(false));
        retired.put("targetScore",3);
        write(p01,"/settings/payroll",null,retired,400,false);
        assertEquals("SETTINGS",data(read(p01,"/entry",200)).get("next"));
    }

    @Test
    @DisplayName("정기지출 수정·신규 요청의 멱등성·비활성화와 단일 예정 출금을 확인한다")
    void updatesRecurringWithoutDuplicate() throws Exception {
        Customer p01=customer("P01"),p02=customer("P02");
        start(p01,all(p01),"initial");
        start(p02,all(p02),"initial");
        var original=data(read(p01,"/expenses",200));
        var rows=(List<?>)original.get("schedules");
        assertFalse(rows.isEmpty());
        Map<?,?> rent=rows.stream().map(x->(Map<?,?>)x).filter(x->"월세".equals(x.get("itemName"))).findFirst().orElseThrow();
        // 기존 Seed 일정은 세부 항목과 거래처가 비어 있다.
        assertNull(rent.get("itemType"));
        assertNull(rent.get("counterpartyLabel"));
        Map<String,Object> edit=expenseEdit(rent);
        edit.put("itemType","RENT");
        // P02의 적격 본인 계좌를 사용하고 일정 ID만 P01의 값으로 남겨 일정 소유권 검사를 직접 검증한다.
        var foreignSchedule = new java.util.HashMap<>(edit);
        foreignSchedule.put("paymentAccountRef", "P02-B001");
        assertEquals("COMMON_404",error(write(p02,"/expenses","foreign",Map.of("changes",List.of(foreignSchedule)),404,true)));
        var before=jdbc.queryForObject("SELECT count(*) FROM expense_schedule WHERE user_id=?",Long.class,p01.id());
        var flowBefore=jdbc.queryForObject("SELECT count(*) FROM planned_cashflow WHERE user_id=?",Long.class,p01.id());
        // 기존 확정 일정의 이름 수정은 동일 예정 지급을 유지한다.
        edit.put("itemName","월세 확인");
        var renamed = data(write(p01,"/expenses","edit-rent",Map.of("changes",List.of(edit)),200,true));
        var renamedRent = ((List<?>) renamed.get("schedules")).stream().map(x -> (Map<?,?>) x)
                .filter(x -> rent.get("scheduleId").equals(x.get("scheduleId"))).findFirst().orElseThrow();
        assertEquals("CONFIRMED", renamedRent.get("certainty"));
        assertEquals(rent.get("expectedProcessingDate"), renamedRent.get("expectedProcessingDate"));
        assertEquals(rent.get("amountKrw"), renamedRent.get("amountKrw"));
        assertEquals("RENT", renamedRent.get("itemType"));
        assertEquals("월세 확인", renamedRent.get("itemName"));
        assertEquals(before,jdbc.queryForObject("SELECT count(*) FROM expense_schedule WHERE user_id=?",Long.class,p01.id()));
        assertEquals(flowBefore,jdbc.queryForObject("SELECT count(*) FROM planned_cashflow WHERE user_id=?",Long.class,p01.id()));
        // 거래처만 바꾸면 예정 지급·확실성·처리일은 그대로 두고 표시 정보만 저장한다.
        edit.put("counterpartyLabel","테스트 집주인");
        var labeled = data(write(p01,"/expenses","edit-rent-counterparty",Map.of("changes",List.of(edit)),200,true));
        var labeledRent = ((List<?>) labeled.get("schedules")).stream().map(x -> (Map<?,?>) x)
                .filter(x -> rent.get("scheduleId").equals(x.get("scheduleId"))).findFirst().orElseThrow();
        assertEquals("테스트 집주인", labeledRent.get("counterpartyLabel"));
        assertEquals("CONFIRMED", labeledRent.get("certainty"));
        assertEquals(rent.get("expectedProcessingDate"), labeledRent.get("expectedProcessingDate"));
        assertEquals(flowBefore,jdbc.queryForObject("SELECT count(*) FROM planned_cashflow WHERE user_id=?",Long.class,p01.id()));
        // 세부 항목과 목적이 서로 다르면 저장하지 않는다.
        var mismatch = new java.util.HashMap<>(edit);
        mismatch.put("itemType","LOAN_INSTALLMENT");
        assertEquals("INVALID_SCHEDULE",error(write(p01,"/expenses","edit-rent-mismatch",Map.of("changes",List.of(mismatch)),422,true)));
        var missingItem = new java.util.HashMap<>(edit);
        missingItem.remove("itemType");
        assertEquals("COMMON_400",error(write(p01,"/expenses","edit-rent-missing-item",Map.of("changes",List.of(missingItem)),400,true)));
        // 테스트 전용 고객 금액 변경. 독립 금융 기대값은 변경하지 않는다.
        long changedAmount = ((Number) rent.get("amountKrw")).longValue() + 1L;
        edit.put("amountKrw", changedAmount);
        var changedRentResponse = data(write(p01,"/expenses","edit-rent-amount",Map.of("changes",List.of(edit)),200,true));
        var changedRent = ((List<?>) changedRentResponse.get("schedules")).stream().map(x -> (Map<?,?>) x)
                .filter(x -> rent.get("scheduleId").equals(x.get("scheduleId"))).findFirst().orElseThrow();
        assertEquals("ESTIMATED", changedRent.get("certainty"));
        assertEquals(changedAmount, ((Number) changedRent.get("amountKrw")).longValue());
        assertEquals(rent.get("expectedProcessingDate"), changedRent.get("expectedProcessingDate"));
        assertEquals(flowBefore,jdbc.queryForObject("SELECT count(*) FROM planned_cashflow WHERE user_id=?",Long.class,p01.id()));
        edit.remove("scheduleId");
        edit.put("itemName","테스트용 정기 생활비");
        var body=Map.of("changes",List.of(edit));
        var created=data(write(p01,"/expenses","new-expense",body,200,true));
        var again=data(write(p01,"/expenses","new-expense",body,200,true));
        assertEquals(created,again);
        assertEquals(before+1,jdbc.queryForObject("SELECT count(*) FROM expense_schedule WHERE user_id=?",Long.class,p01.id()));
        assertEquals(flowBefore+1,jdbc.queryForObject("SELECT count(*) FROM planned_cashflow WHERE user_id=?",Long.class,p01.id()));
        var row=((List<?>)created.get("schedules")).stream().map(x->(Map<?,?>)x)
            .filter(x->"테스트용 정기 생활비".equals(x.get("itemName"))).findFirst().orElseThrow();
        edit.put("scheduleId",row.get("scheduleId"));
        edit.put("active",false);
        assertEquals("IDEMPOTENCY_CONFLICT",error(write(p01,"/expenses","new-expense",Map.of("changes",List.of(edit)),409,true)));
        data(write(p01,"/expenses","disable-expense",Map.of("changes",List.of(edit)),200,true));
        assertEquals(1L,jdbc.queryForObject("""
                SELECT count(*) FROM planned_cashflow f JOIN expense_schedule e ON e.id=f.expense_schedule_id
                WHERE e.user_id=? AND e.name='테스트용 정기 생활비' AND e.active=false AND f.status='CANCELLED'
                """,Long.class,p01.id()));
        assertEquals(flowBefore+1,jdbc.queryForObject("SELECT count(*) FROM planned_cashflow WHERE user_id=?",Long.class,p01.id()));
        // 기존 세부 유형 미지정 고객 일정은 null 그대로 비활성화. 활성 수정/새 등록 및 임의 금액 변경은 금지.
        var legacy=((List<?>)data(read(p01,"/expenses",200)).get("schedules")).stream().map(x->(Map<?,?>)x)
                .filter(x->"통신비".equals(x.get("itemName"))).findFirst().orElseThrow();
        assertNull(legacy.get("itemType"));
        var disableLegacy=expenseEdit(legacy);
        assertEquals("COMMON_400",error(write(p01,"/expenses","legacy-active-null",Map.of("changes",List.of(disableLegacy)),400,true)));
        disableLegacy.put("active",false);
        var changedLegacy=new java.util.HashMap<>(disableLegacy);
        changedLegacy.put("amountKrw",((Number)legacy.get("amountKrw")).longValue()+1L);
        assertEquals("INVALID_SCHEDULE",error(write(p01,"/expenses","legacy-change",Map.of("changes",List.of(changedLegacy)),422,true)));
        data(write(p01,"/expenses","legacy-disable",Map.of("changes",List.of(disableLegacy)),200,true));
        assertEquals(1L,jdbc.queryForObject("SELECT count(*) FROM expense_schedule WHERE user_id=? AND name='통신비' AND active=false AND item_type IS NULL",Long.class,p01.id()));
        assertEquals(flowBefore+1,jdbc.queryForObject("SELECT count(*) FROM planned_cashflow WHERE user_id=?",Long.class,p01.id()));
        // 대출 기타는 신규 등록으로 중복 출금을 만들지 않는다.
        edit.remove("scheduleId"); edit.put("active",true); edit.put("purpose","DEBT"); edit.put("itemType","DEBT_OTHER");
        assertEquals("INVALID_SCHEDULE",error(write(p01,"/expenses","debt-copy",Map.of("changes",List.of(edit)),422,true)));
        assertEquals(flowBefore+1,jdbc.queryForObject("SELECT count(*) FROM planned_cashflow WHERE user_id=?",Long.class,p01.id()));
        // 5일 신규 → 10일 변경 → 비활성 → 5일 재활성 → 취소된 10일 회차 재사용.
        edit.remove("scheduleId");
        edit.put("itemName","발생 키 회귀 검증");
        edit.put("purpose","LIVING");
        edit.put("itemType","LIVING_OTHER");
        edit.put("dueDay",5);
        var first=data(write(p01,"/expenses","key-day5",Map.of("changes",List.of(edit)),200,true));
        var item=((List<?>)first.get("schedules")).stream().map(x->(Map<?,?>)x)
                .filter(x->"발생 키 회귀 검증".equals(x.get("itemName"))).findFirst().orElseThrow();
        edit.put("scheduleId",item.get("scheduleId"));
        edit.put("dueDay",10);
        data(write(p01,"/expenses","key-day10",Map.of("changes",List.of(edit)),200,true));
        edit.put("active",false);
        data(write(p01,"/expenses","key-disable",Map.of("changes",List.of(edit)),200,true));
        edit.put("active",true); edit.put("dueDay",5);
        data(write(p01,"/expenses","key-reactivate5",Map.of("changes",List.of(edit)),200,true));
        edit.put("dueDay",10);
        data(write(p01,"/expenses","key-reuse10",Map.of("changes",List.of(edit)),200,true));
        assertEquals(2L,jdbc.queryForObject("""
                SELECT count(*) FROM planned_cashflow f JOIN expense_schedule e ON e.id=f.expense_schedule_id
                WHERE e.user_id=? AND e.name='발생 키 회귀 검증'
                """,Long.class,p01.id()));
        assertEquals(1L,jdbc.queryForObject("""
                SELECT count(*) FROM planned_cashflow f JOIN expense_schedule e ON e.id=f.expense_schedule_id
                WHERE e.user_id=? AND e.name='발생 키 회귀 검증' AND f.status='SCHEDULED'
                AND f.scheduled_date='2026-12-10' AND f.occurrence_key='expense:'||e.id||':2026-12-10'
                """,Long.class,p01.id()));
    }

    @Test
    @DisplayName("기관 지급 일정은 별도로 조회하고 금액 변경이나 신규 중복 등록을 막는다")
    void separatesReadOnlyInstitutionSchedules() throws Exception {
        Customer p01=customer("P01");
        start(p01,all(p01),"initial");
        var before=data(read(p01,"/expenses",200));
        var recurring=((List<?>)before.get("schedules")).stream().map(x->(Map<?,?>)x).toList();
        var institution=((List<?>)before.get("institutionSchedules")).stream().map(x->(Map<?,?>)x).toList();
        assertTrue(recurring.stream().noneMatch(x->"CARD".equals(x.get("purpose"))));
        assertTrue(institution.stream().anyMatch(x->"CARD_BILL".equals(x.get("itemType"))));
        assertTrue(institution.stream().anyMatch(x->"LOAN_INSTALLMENT".equals(x.get("itemType"))));
        assertTrue(institution.stream().anyMatch(x->"SAVINGS_AUTO_DEPOSIT".equals(x.get("itemType"))));
        var digestSql="SELECT md5(jsonb_agg(to_jsonb(p) ORDER BY p.id)::text) FROM planned_cashflow p WHERE p.user_id=?";
        var digest=jdbc.queryForObject(digestSql,String.class,p01.id());
        for(var existing:institution) {
            var edit=expenseEdit(existing);
            edit.put("amountKrw",((Number)existing.get("amountKrw")).longValue()+1L);
            assertEquals("INVALID_SCHEDULE",error(write(p01,"/expenses","source-update",Map.of("changes",List.of(edit)),422,true)));
            edit.remove("scheduleId");
            assertEquals("INVALID_SCHEDULE",error(write(p01,"/expenses","source-add",Map.of("changes",List.of(edit)),422,true)));
        }
        for(var itemType:List.of("SECURITIES_TRANSFER","SAVING_INVESTMENT_OTHER","DEBT_OTHER")) {
            var edit=Map.of("itemType",itemType,"itemName","추가 제한","amountKrw",1000L,"dueDay",31,
                    "paymentMethod","BANK","paymentAccountRef","P01-B001",
                    "purpose",itemType.equals("DEBT_OTHER")?"DEBT":"SAVING_INVESTMENT","active",true);
            assertEquals("INVALID_SCHEDULE",error(write(p01,"/expenses","denied-"+itemType,Map.of("changes",List.of(edit)),422,true)));
        }
        assertEquals(digest,jdbc.queryForObject(digestSql,String.class,p01.id()));
        var other=Map.of("itemType","OTHER","itemName","기타 일정","amountKrw",1000L,"dueDay",31,
                "paymentMethod","BANK","paymentAccountRef","P01-B001","purpose","OTHER","active",true);
        var after=data(write(p01,"/expenses","other-month-end",Map.of("changes",List.of(other)),200,true));
        var added=((List<?>)after.get("schedules")).stream().map(x->(Map<?,?>)x)
                .filter(x->"기타 일정".equals(x.get("itemName"))).findFirst().orElseThrow();
        assertEquals("2026-11-30",added.get("expectedProcessingDate"));
        assertEquals(before.get("institutionSchedules"),after.get("institutionSchedules"));
    }

    private static Map<String,Object> expenseEdit(Map<?,?> row) {
        var edit=new java.util.HashMap<String,Object>();
        for(String name:List.of("scheduleId","itemType","itemName","counterpartyLabel","amountKrw","dueDay",
                "paymentMethod","paymentAccountRef","purpose","active")) edit.put(name,row.get(name));
        return edit;
    }

    @Test
    @DisplayName("모호한 거래의 모름 응답은 원거래 금액과 날짜를 보존하고 예측에서만 제외한다")
    void confirmsUnknownWithoutChangingMoney() throws Exception {
        Customer p01=customer("P01"),p02=customer("P02");
        start(p01,all(p01),"initial");
        start(p02,all(p02),"initial");
        Long tx=jdbc.queryForObject("""
                SELECT t.id FROM bank_transaction t JOIN bank_account a ON a.id=t.account_id
                WHERE a.user_id=? AND t.direction='OUT' AND t.category='VARIABLE_INCLUDED'
                  AND t.classification_status='CONFIRMED' AND t.reversal_of_id IS NULL AND t.expense_schedule_id IS NULL
                  AND NOT EXISTS (SELECT 1 FROM transaction_match m WHERE m.bank_transaction_id=t.id OR m.other_bank_transaction_id=t.id)
                ORDER BY t.id LIMIT 1
                """,Long.class,p01.id());
        Long originalAmount=jdbc.queryForObject("SELECT amount FROM bank_transaction WHERE id=?",Long.class,tx);
        var originalDate=jdbc.queryForObject("SELECT trans_date FROM bank_transaction WHERE id=?",java.time.LocalDate.class,tx);
        assertEquals(1,jdbc.update("UPDATE bank_transaction SET category='NEEDS_CONFIRMATION',classification_status='NEEDS_CONFIRMATION',consumption_included=NULL WHERE id=?",tx));
        em.clear();
        String ref=SetupReferences.ref(p01.id(),"bank-txn",tx);
        var unclear=(List<?>)data(read(p01,"/expenses",200)).get("needsClassification");
        var target=unclear.stream().map(x->(Map<?,?>)x).filter(x->ref.equals(x.get("transactionId"))).findFirst().orElseThrow();
        // 출금 통장은 API-05와 같은 accountRef, 선택지는 반복 여부에 따른 고정 목록이다.
        assertEquals(jdbc.queryForObject("SELECT a.source_account_key FROM bank_transaction t JOIN bank_account a ON a.id=t.account_id WHERE t.id=?",String.class,tx),
                target.get("accountRef"));
        assertEquals(target.get("recurringDay")==null
                        ?List.of("VARIABLE_INCLUDED","VARIABLE_EXCLUDED","TRANSFER_DUPLICATE")
                        :List.of("FIXED_LIVING","FIXED_SAVING_INVESTMENT","FIXED_DEBT","TRANSFER_DUPLICATE"),
                target.get("candidateCategories"));
        assertEquals("COMMON_404",error(write(p02,"/transactions/"+ref+"/classification",null,Map.of("category","UNKNOWN"),404,false)));
        assertEquals("UNKNOWN",data(write(p01,"/transactions/"+ref+"/classification",null,Map.of("category","UNKNOWN"),200,false)).get("category"));
        assertEquals(originalAmount,jdbc.queryForObject("SELECT amount FROM bank_transaction WHERE id=?",Long.class,tx));
        assertEquals(originalDate,jdbc.queryForObject("SELECT trans_date FROM bank_transaction WHERE id=?",java.time.LocalDate.class,tx));
        var d=verifiedTransactions.read(p01.id()).decisions().stream().filter(x->x.ref().source()==Source.BANK && x.ref().id()==tx).findFirst().orElseThrow();
        assertEquals(TransactionCategory.UNKNOWN,d.category());
        assertEquals(0L,d.forecastConsumptionKrw());
        assertEquals(-originalAmount,d.accountMovementKrw());
        assertFalse(d.reviewRequired());
        assertFalse(((List<?>)data(read(p01,"/expenses",200)).get("needsClassification")).stream().map(x->(Map<?,?>)x).anyMatch(x->ref.equals(x.get("transactionId"))));
        data(write(p01,"/transactions/"+ref+"/classification",null,Map.of("category","FIXED_SAVING_INVESTMENT"),200,false));
        assertEquals("FIXED_SAVING",jdbc.queryForObject("SELECT category FROM bank_transaction WHERE id=?",String.class,tx));
        assertEquals("CLASSIFICATION_CONFLICT",error(write(p01,"/transactions/"+ref+"/classification",null,Map.of("category","VARIABLE_INCLUDED"),409,false)));
    }

    @Test
    @DisplayName("현재 설정을 명시 확인해야 대시보드로 이동하고 변경은 이전 후보 및 완료 증빙을 무효화한다")
    void completesOnboardingAndInvalidatesOldAnalysis() throws Exception {
        Customer p01=customer("P01");
        String id=start(p01,all(p01),"initial");
        assertEquals("SETUP_INCOMPLETE",error(send(p01,"/onboarding/complete","early",Map.of(),409)));
        data(write(p01,"/settings/payroll",null,payroll(false),200,false));
        var reviewed=data(read(p01,"/expenses",200));
        assertTrue(((List<?>)reviewed.get("needsClassification")).isEmpty());
        assertEquals("SETTINGS",data(read(p01,"/entry",200)).get("next"));
        var done=data(send(p01,"/onboarding/complete","complete",Map.of(),200));
        assertEquals(Map.of("next","DASHBOARD","completed",true),done);
        assertEquals(done,data(send(p01,"/onboarding/complete","complete",Map.of(),200)));
        assertEquals(done,data(read(p01,"/entry",200)));
        assertEquals(1L,jdbc.queryForObject("SELECT count(*) FROM finance_access_request WHERE user_id=? AND operation='ONBOARDING'",Long.class,p01.id()));
        Long salary=jdbc.queryForObject("""
                SELECT t.id FROM bank_transaction t JOIN bank_account a ON a.id=t.account_id
                WHERE a.user_id=? AND t.category='SALARY' ORDER BY t.trans_date DESC LIMIT 1
                """,Long.class,p01.id());
        UUID session=UUID.randomUUID(),worker=UUID.randomUUID();
        assertEquals(1,jdbc.update("""
                INSERT INTO analysis_session(id,user_id,deposit_txn_id,principal_amount,data_version,status,session_data,
                  schema_version,created_at,updated_at,expires_at,absolute_expires_at,lock_version,work_token,work_expires_at)
                SELECT ?,?,id,amount,1,'RUNNING','{"candidate":"test-only"}'::jsonb,1,
                  clock_timestamp()-interval '1 minute',clock_timestamp(),clock_timestamp()+interval '30 minutes',
                  clock_timestamp()+interval '2 hours',0,?,clock_timestamp()+interval '3 minutes'
                FROM bank_transaction WHERE id=?
                """,session,p01.id(),worker,salary));
        // 동일 설정 재전송 및 같은 정규화 토큰의 표시명 변경은 완료·분석 작업권을 유지한다.
        data(write(p01,"/settings/payroll",null,payroll(false),200,false));
        var displayOnly=new java.util.HashMap<>(payroll(false));
        displayOnly.put("employer","모의회사  p01");
        assertEquals(CompanyMatchToken.of("모의회사 P01"),CompanyMatchToken.of((String)displayOnly.get("employer")));
        data(write(p01,"/settings/payroll",null,displayOnly,200,false));
        assertEquals(displayOnly.get("employer"),data(read(p01,"/settings/payroll",200)).get("employer"));
        assertEquals(done,data(read(p01,"/entry",200)));
        assertEquals(done,data(send(p01,"/onboarding/complete","complete",Map.of(),200)));
        assertEquals(1L,jdbc.queryForObject("SELECT count(*) FROM finance_access_request WHERE user_id=? AND operation='ONBOARDING'",Long.class,p01.id()));
        assertEquals(worker,jdbc.queryForObject("SELECT work_token FROM analysis_session WHERE id=?",UUID.class,session));
        assertEquals(1L,jdbc.queryForObject("SELECT data_version FROM analysis_session WHERE id=?",Long.class,session));
        data(write(p01,"/settings/payroll",null,payroll(true),200,false));
        assertEquals(2L,jdbc.queryForObject("SELECT data_version FROM analysis_session WHERE id=?",Long.class,session));
        assertEquals(1L,jdbc.queryForObject("SELECT lock_version FROM analysis_session WHERE id=?",Long.class,session));
        assertEquals("BLOCKED",jdbc.queryForObject("SELECT status FROM analysis_session WHERE id=?",String.class,session));
        assertEquals(true,jdbc.queryForObject("SELECT work_token IS NULL AND work_expires_at IS NULL AND session_data='{\"setupInvalidated\":true}'::jsonb FROM analysis_session WHERE id=?",Boolean.class,session));
        assertEquals("SETTINGS",data(read(p01,"/entry",200)).get("next"));
        assertEquals("IDEMPOTENCY_CONFLICT",error(send(p01,"/onboarding/complete","complete",Map.of(),409)));
        // A→B→A: 저장 내용이 원래 값과 동일해도 이전 확인 증빙은 부활하지 않는다.
        data(write(p01,"/settings/payroll",null,payroll(false),200,false));
        assertEquals(3L,jdbc.queryForObject("SELECT data_version FROM analysis_session WHERE id=?",Long.class,session));
        assertEquals("SETTINGS",data(read(p01,"/entry",200)).get("next"));
        assertEquals("IDEMPOTENCY_CONFLICT",error(send(p01,"/onboarding/complete","complete",Map.of(),409)));
        assertEquals(2L,jdbc.queryForObject("""
                SELECT count(*) FROM finance_access_request
                WHERE user_id=? AND operation='ONBOARDING' AND payload_json->>'event'='SETUP_INVALIDATED'
                """,Long.class,p01.id()));
        assertEquals(done,data(send(p01,"/onboarding/complete","complete-new",Map.of(),200)));
        assertEquals("COMPLETED",data(read(p01,"/syncs/"+id,200)).get("state"));
        send(p01,"/consents","revoke",consent("BANK",bank(),false),201);
        assertEquals("CONNECT",data(read(p01,"/entry",200)).get("next"));
    }
    @Test
    @DisplayName("v2 완료 증빙은 표시명 저장 전에 호환하고 매칭 토큰 변경 시 다시 완료해야 한다")
    void legacyOnboardingDisplayChange() throws Exception {
        verifyLegacyOnboardingDisplay(false);
    }

    @Test
    @DisplayName("회사명 컬럼 추가 전 v2 완료와 이전 멱등 키도 새 완료 및 표시명 변경 이후 호환한다")
    void preDisplayColumnOnboardingCompatibility() throws Exception {
        verifyLegacyOnboardingDisplay(true);
    }

    private void verifyLegacyOnboardingDisplay(boolean beforeDisplayColumn) throws Exception {
        Customer p01=customer("P01");
        String sync=start(p01,all(p01),"legacy-fingerprint-sync");
        assertEquals("COMPLETED",data(read(p01,"/syncs/"+sync,200)).get("state"));
        data(write(p01,"/settings/payroll",null,payroll(false),200,false));
        if(beforeDisplayColumn) {
            jdbc.update("UPDATE payday_setting SET company_display_name=NULL WHERE user_id=?",p01.id());
        }
        jdbc.update("UPDATE payday_setting SET updated_at=TIMESTAMPTZ '2026-11-25 00:00:00+00' WHERE user_id=?",p01.id());
        em.clear();
        var receipts=context.getBean(com.won.payday.member.service.SetupReceipts.class);
        // 실제 구 v2 순서 및 SQL로 별도 생성한 불변 완료 fixture. 새 지문 생성기를 호출하지 않는다.
        String legacy=legacyOnboardingFingerprint(p01.id(),sync,beforeDisplayColumn);
        receipts.save(p01.id(),"ONBOARDING","legacy-complete",legacy,Map.of("completed",true,"syncId",sync));
        var first=receipts.firstCompletedAt(p01.id());
        var done=Map.of("next","DASHBOARD","completed",true);
        assertEquals(done,data(read(p01,"/entry",200)));
        assertEquals(done,data(send(p01,"/onboarding/complete","legacy-complete",Map.of(),200)));
        assertEquals(1L,onboardingCount(p01));
        if(beforeDisplayColumn) {
            // 새 키로 v3 완료를 받아도 유효한 구 키의 호환을 보존해야 한다.
            assertEquals(done,data(send(p01,"/onboarding/complete","new-format-complete",Map.of(),200)));
            assertEquals(3L,onboardingCount(p01));
        }
        var displayOnly=new java.util.HashMap<>(payroll(false));
        displayOnly.put("employer","모의회사  p01");
        var saved=data(write(p01,"/settings/payroll",null,displayOnly,200,false));
        assertEquals(displayOnly.get("employer"),saved.get("employer"));
        em.clear();
        assertEquals(CompanyMatchToken.of("모의회사 P01"),jdbc.queryForObject(
                "SELECT company_match_token FROM payday_setting WHERE user_id=?",String.class,p01.id()));
        assertTrue(jdbc.queryForObject("""
                SELECT updated_at<>TIMESTAMPTZ '2026-11-25 00:00:00+00' FROM payday_setting WHERE user_id=?
                """,Boolean.class,p01.id()));
        assertEquals(done,data(read(p01,"/entry",200)));
        long count=beforeDisplayColumn?3L:2L;
        assertEquals(count,onboardingCount(p01));
        assertEquals(done,data(send(p01,"/onboarding/complete","legacy-complete",Map.of(),200)));
        assertEquals(count,onboardingCount(p01));
        assertEquals(first,receipts.firstCompletedAt(p01.id()));
        assertEquals(legacy,jdbc.queryForObject("""
                SELECT request_fingerprint FROM finance_access_request
                WHERE user_id=? AND operation='ONBOARDING' AND request_key_hash=?
                """,String.class,p01.id(),com.won.payday.member.service.SetupReceipts.keyHash("legacy-complete")));
        assertEquals(1L,jdbc.queryForObject("""
                SELECT count(*) FROM finance_access_request WHERE user_id=? AND operation='ONBOARDING'
                  AND payload_json->>'event'='ONBOARDING_FINGERPRINT_UPGRADED'
                """,Long.class,p01.id()));
        // 매칭 토큰 변경, 이후 원래 토큰 복귀 모두 재완료 전까지 기존 완료·멱등 키를 복원하지 않는다.
        var changed=new java.util.HashMap<>(payroll(false));
        changed.put("employer","별도 합성 회사");
        data(write(p01,"/settings/payroll",null,changed,200,false));
        assertEquals(Map.of("next","SETTINGS","completed",false),data(read(p01,"/entry",200)));
        assertEquals("IDEMPOTENCY_CONFLICT",error(send(p01,"/onboarding/complete","legacy-complete",Map.of(),409)));
        data(write(p01,"/settings/payroll",null,payroll(false),200,false));
        assertEquals(Map.of("next","SETTINGS","completed",false),data(read(p01,"/entry",200)));
        assertEquals("IDEMPOTENCY_CONFLICT",error(send(p01,"/onboarding/complete","legacy-complete",Map.of(),409)));
        // 무효화 직후 표시명만 바꾸어도 완료가 부활하지 않는다.
        data(write(p01,"/settings/payroll",null,displayOnly,200,false));
        assertEquals(Map.of("next","SETTINGS","completed",false),data(read(p01,"/entry",200)));
        assertEquals(count+2,onboardingCount(p01));
        assertEquals(done,data(send(p01,"/onboarding/complete","legacy-recomplete",Map.of(),200)));
        assertEquals(first,receipts.firstCompletedAt(p01.id()));
        assertEquals("IDEMPOTENCY_CONFLICT",error(send(p01,"/onboarding/complete","legacy-complete",Map.of(),409)));
    }

    private long onboardingCount(Customer c) {
        return jdbc.queryForObject("SELECT count(*) FROM finance_access_request WHERE user_id=? AND operation='ONBOARDING'",
                Long.class,c.id());
    }

    private String legacyOnboardingFingerprint(long owner,String sync,boolean beforeDisplayColumn) {
        return com.won.payday.member.service.SetupReceipts.hash(List.of("onboarding-v2",sync,0L,
                legacyDigest("payday_setting x","x.user_id",
                        beforeDisplayColumn?"to_jsonb(x) - 'company_display_name'":"to_jsonb(x)",owner),
                legacyDigest("expense_schedule x","x.user_id","to_jsonb(x)",owner),
                legacyDigest("planned_cashflow x","x.user_id","to_jsonb(x)",owner),
                legacyDigest("bank_transaction x JOIN bank_account a ON a.id=x.account_id","a.user_id",
                        "jsonb_build_array(x.id,x.category,x.classification_status,x.consumption_included,x.expense_schedule_id)",owner),
                legacyDigest("card_usage x JOIN card a ON a.id=x.card_id","a.user_id",
                        "jsonb_build_array(x.id,x.category,x.classification_status,x.consumption_included)",owner),
                legacyDigest("transaction_match x JOIN bank_transaction b ON b.id=x.bank_transaction_id JOIN bank_account a ON a.id=b.account_id",
                        "a.user_id","to_jsonb(x)",owner)));
    }

    private String legacyDigest(String from,String ownerColumn,String fields,long owner) {
        return jdbc.queryForObject("SELECT encode(sha256(convert_to(COALESCE(jsonb_agg("+fields+
                " ORDER BY x.id)::text,'[]'),'UTF8')),'hex') FROM "+from+" WHERE "+ownerColumn+"=?",String.class,owner);
    }

    @Test
    @DisplayName("실제 보유와 가정 매수·미확인 위험등급을 API-05에서 구분한다")
    void assetScoreExcludesHypotheticalHoldingsAndUnknownGrades() throws Exception {
        Customer p01 = customer("P01");
        List<String> ids = all(p01);
        String initial = start(p01, ids, "score-initial");
        assertEquals("COMPLETED", data(read(p01, "/syncs/" + initial, 200)).get("state"));
        var before = data(read(p01, "/assets", 200));
        Map<?, ?> seed;
        try (var in = getClass().getResourceAsStream("/fixtures/verification/v2.1/seed-read-expected.json")) {
            seed = JSON.readValue(java.util.Objects.requireNonNull(in).readAllBytes(), Map.class);
        }
        var evidence = (Map<?, ?>) seed.get("scoreEvidence");
        var mapping = (Map<?, ?>) seed.get("holdingEvidence");
        var beforeHoldings = ((List<?>) before.get("holdings")).stream()
                .map(v -> (Map<?, ?>) v).toList();
        for (var holding : beforeHoldings) {
            var expected = (Map<?, ?>) evidence.get(mapping.get(holding.get("holdingRef")));
            assertNotNull(expected, "원천 등급 근거 누락");
            assertEquals(expected.get("grade"), holding.get("officialRiskGrade"));
            assertEquals(expected.get("internalScore"), holding.get("internalScore"));
            assertEquals("CLASSIFIED", holding.get("classification"));
        }
        assertEquals(mapping.size(), beforeHoldings.size());
        var hypothetical = beforeHoldings.stream().filter(h -> "P01-SEC001-SAMSUNG".equals(h.get("holdingRef")))
                .findFirst().orElseThrow();
        var unknown = beforeHoldings.stream().filter(h -> "P01-SEC001-NH".equals(h.get("holdingRef")))
                .findFirst().orElseThrow();
        long hypotheticalValue = ((Number) hypothetical.get("valuationKrw")).longValue();
        long unknownValue = ((Number) unknown.get("valuationKrw")).longValue();
        // 격리 테스트의 트랜잭션 안에서만 변경한다. 새 조회가 변경된 원천을 증빙하게 한다.
        assertEquals(1, jdbc.update("""
                UPDATE securities_holding h SET is_execution=false
                FROM securities_account a WHERE a.id=h.account_id AND a.user_id=? AND h.source_holding_key=?
                """, p01.id(), hypothetical.get("holdingRef")));
        assertEquals(1, jdbc.update("""
                UPDATE securities_holding h SET risk_grade=NULL, score_evidence_id=NULL, risk_grade_source=NULL
                FROM securities_account a WHERE a.id=h.account_id AND a.user_id=? AND h.source_holding_key=?
                """, p01.id(), unknown.get("holdingRef")));
        em.clear();
        var stale = data(read(p01, "/assets", 200));
        assertNull(stale.get("currentScore"));
        assertNull(stale.get("classifiedKrw"));
        assertEquals(List.of(), stale.get("scoreDistribution"));
        String refreshed = start(p01, ids, "score-refresh");
        assertEquals("COMPLETED", data(read(p01, "/syncs/" + refreshed, 200)).get("state"));
        var after = data(read(p01, "/assets", 200));
        var remaining = ((List<?>) after.get("holdings")).stream().map(v -> (Map<?, ?>) v).toList();
        assertEquals(1, remaining.size());
        assertEquals(unknown.get("holdingRef"), remaining.getFirst().get("holdingRef"));
        assertEquals("UNCLASSIFIED", remaining.getFirst().get("classification"));
        assertNull(remaining.getFirst().get("internalScore"));
        assertNull(remaining.getFirst().get("riskGrade"));
        assertNull(remaining.getFirst().get("officialRiskGrade"));
        assertNull(remaining.getFirst().get("gradeSource"));
        // TODO: 기대값 팀 확인 필요 — 새 정책의 절대 점수는 독립 정답이 아직 없다.
        // 실제 API에서 가정 매수 제외 및 미분류 이동의 보존 관계를 확인한다.
        assertEquals(((Number) before.get("financialAssetsKrw")).longValue() - hypotheticalValue,
                ((Number) after.get("financialAssetsKrw")).longValue());
        assertEquals(((Number) before.get("classifiedKrw")).longValue() - hypotheticalValue - unknownValue,
                ((Number) after.get("classifiedKrw")).longValue());
        assertEquals(((Number) before.get("unclassifiedKrw")).longValue() + unknownValue,
                ((Number) after.get("unclassifiedKrw")).longValue());
        assertEquals(before.get("excludedKrw"), after.get("excludedKrw"));
        var groups = ((List<?>) after.get("groups")).stream().map(v -> (Map<?, ?>) v).toList();
        var investment = groups.stream().filter(g -> "INVESTMENT".equals(g.get("kind"))).findFirst().orElseThrow();
        assertEquals(unknownValue, ((Number) investment.get("amountKrw")).longValue());
        long distribution = ((List<?>) after.get("scoreDistribution")).stream().map(v -> (Map<?, ?>) v)
                .mapToLong(v -> ((Number) v.get("amountKrw")).longValue()).sum();
        assertEquals(((Number) after.get("classifiedKrw")).longValue(), distribution);
    }

    @Test
    @DisplayName("최초 대시보드, 급여 배너, 월간 원천 일정 및 잘못된 조회 요청을 실제 HTTP로 검증한다")
    void initialDashboardAndCalendar() throws Exception {
        Customer p01=customer("P01");
        mvc.perform(get("/api/v1/dashboard")).andExpect(status().isUnauthorized());
        String sync=start(p01,all(p01),"dashboard-initial");
        assertEquals("COMPLETED",data(read(p01,"/syncs/"+sync,200)).get("state"));
        data(write(p01,"/settings/payroll",null,payroll(false),200,false));
        assertEquals(Map.of("next","DASHBOARD","completed",true),
                data(send(p01,"/onboarding/complete","dashboard-complete",Map.of(),200)));
        long journalCount=jdbc.queryForObject("SELECT count(*) FROM finance_access_request",Long.class);
        var home=data(read(p01,"/dashboard",200));
        assertEquals(false,home.get("hasPlan"));
        for (String field : List.of("reservedKrw","remainingLivingKrw","spentKrw")) {
            assertTrue(home.containsKey(field));
            assertNull(home.get(field));
        }
        assertEquals(List.of(),home.get("pending"));
        assertTrue(home.containsKey("currentSalaryId"));
        assertNull(home.get("currentSalaryId"));
        assertEquals("P01-SAL-20261125",home.get("availableSalaryId"));
        assertNotNull(home.get("asOf"));
        assertEquals("ELIGIBLE",data(read(p01,"/salaries/"+home.get("availableSalaryId"),200)).get("eligibility"));

        var november=data(read(p01,"/calendar?month=2026-11",200));
        var actual=dashboardEntries(november).stream().filter(e -> "2026-11-25".equals(e.get("date"))
                && "급여 입금".equals(e.get("label"))).toList();
        assertEquals(1,actual.size());
        assertEquals("POSTED",actual.getFirst().get("state"));
        assertEquals(3200000L,((Number)actual.getFirst().get("amountKrw")).longValue());
        assertFalse(dashboardEntries(november).stream().anyMatch(e -> "급여 입금 예정".equals(e.get("label"))));

        var december=data(read(p01,"/calendar?month=2026-12",200));
        var entries=dashboardEntries(december);
        var salary=entries.stream().filter(e -> "급여 입금 예정".equals(e.get("label"))).toList();
        assertEquals(1,salary.size());
        assertEquals("2026-12-24",salary.getFirst().get("date"));
        assertEquals("ESTIMATED",salary.getFirst().get("state"));
        assertEquals("IN",salary.getFirst().get("direction"));
        assertNull(salary.getFirst().get("amountKrw"));
        // 합성 원천의 실제 처리 예정일·금액을 대조한다. 기관 일정에는 급여일 규칙 미적용.
        for (var expected : Map.of("2026-12-04",200000L,"2026-12-07",300000L,
                "2026-12-15",500000L,"2026-12-21",300000L).entrySet()) {
            assertTrue(entries.stream().anyMatch(e -> expected.getKey().equals(e.get("date"))
                    && "OUT".equals(e.get("direction")) && e.get("amountKrw") instanceof Number n
                    && expected.getValue()==n.longValue()),expected.getKey());
        }
        var days=((List<?>)december.get("days")).stream().map(v->(Map<?,?>)v).toList();
        assertEquals(entries,days.stream().flatMap(d->((List<?>)d.get("entries")).stream()).toList());
        assertEquals(entries.size(),entries.stream().map(e->e.get("entryId")).distinct().count());
        assertEquals("INVALID_MONTH",error(read(p01,"/calendar?month=2026-13",400)));
        assertEquals("INVALID_MONTH",error(read(p01,"/calendar",400)));
        var history=data(read(p01,"/plans",200));
        assertEquals(List.of(),history.get("items"));
        assertNull(history.get("nextCursor"));
        assertEquals("INVALID_CURSOR",error(read(p01,"/plans?cursor=foreign",400)));
        assertEquals("COMMON_400",error(read(p01,"/plans?limit=101",400)));
        assertEquals(journalCount,jdbc.queryForObject("SELECT count(*) FROM finance_access_request",Long.class));
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM allocation_plan",Long.class));
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM analysis_session",Long.class));
        send(p01,"/consents","dashboard-revoke",consent("BANK",bank(),false),201);
        assertEquals("CONSENT_REQUIRED",error(read(p01,"/calendar?month=2026-12",409)));
    }

    private static List<Map<?,?>> dashboardEntries(Map<?,?> calendar) {
        var result=new ArrayList<Map<?,?>>();
        for (Object row : (List<?>)calendar.get("entries")) result.add((Map<?,?>)row);
        return result;
    }

    @Test
    @DisplayName("확정 만기 지급일, 미확인 만기 제외, 본인 최종 적용 이력 및 커서 소유권 검증")
    void dashboardMaturityAndHistoryOwnership() throws Exception {
        Customer p01=customer("P01"),p02=customer("P02");
        assertEquals(1,jdbc.update("""
                UPDATE savings_contract SET maturity_handling='AUTO_CLOSE',maturity_payout_status='CONFIRMED',
                    maturity_payout_date=DATE '2027-05-12',maturity_payout_amount=2123456
                WHERE user_id=? AND source_account_key='P02-S-WON'
                """,p02.id()));
        em.clear();
        String sync02=start(p02,all(p02),"calendar-maturity");
        assertEquals("COMPLETED",data(read(p02,"/syncs/"+sync02,200)).get("state"));
        var payout=dashboardEntries(data(read(p02,"/calendar?month=2027-05",200))).stream()
                .filter(e->"예적금 만기금 지급 예정".equals(e.get("label"))).toList();
        assertEquals(1,payout.size());
        assertEquals("2027-05-12",payout.getFirst().get("date"));
        assertEquals(2123456L,((Number)payout.getFirst().get("amountKrw")).longValue());
        assertEquals("SCHEDULED",payout.getFirst().get("state"));
        assertEquals("CONFIRMED",payout.getFirst().get("certainty"));
        String sync01=start(p01,all(p01),"calendar-maturity-foreign");
        assertEquals("COMPLETED",data(read(p01,"/syncs/"+sync01,200)).get("state"));
        assertTrue(dashboardEntries(data(read(p01,"/calendar?month=2027-01",200))).stream()
                .noneMatch(e->"예적금 만기금 지급 예정".equals(e.get("label"))));
        assertTrue(dashboardEntries(data(read(p01,"/calendar?month=2027-05",200))).stream()
                .noneMatch(e->"예적금 만기금 지급 예정".equals(e.get("label"))));

        // #91 이전에 실제 계획을 생성하는 API는 없다. 격리 DB에서만 최종 적용 행을 만들어
        // 조회의 저장 계약·순서·소유권을 검사한다. 금융 계산 기대값/원본 Seed 변경 없음.
        for (String ref : List.of("P01-SAL-20261023","P01-SAL-20261125")) {
            Long id=jdbc.queryForObject("""
                    INSERT INTO allocation_plan(user_id,deposit_txn_id,deposit_amount,principal_amount,this_payday,next_payday,
                        status,created_at,updated_at,lock_version,selected_at,plan_version,selected_role,applied_at,
                        applied_data_version,calculation_policy_version,score_policy_version,applied_session_id,apply_request_fingerprint)
                    SELECT ?,t.id,t.amount,100000,t.trans_date,t.trans_date+30,'READY_FOR_CONFIRMATION',
                        CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,0,CURRENT_TIMESTAMP,1,'pudding',CURRENT_TIMESTAMP,1,
                        'test-only','test-only',?,repeat('a',64)
                    FROM bank_transaction t JOIN bank_account a ON a.id=t.account_id
                    WHERE a.user_id=? AND t.source_row_key=? RETURNING id
                    """,Long.class,p01.id(),UUID.randomUUID(),p01.id(),ref);
            assertNotNull(id);
            assertEquals(1,jdbc.update("""
                    INSERT INTO allocation_item(plan_id,payment_account_id,category,purpose,planned_amount,reserved_amount,
                        released_amount,execution_timing,status,effect_status,created_at,execution_total_amount,plan_version)
                    SELECT p.id,t.account_id,'LIVING','LIVING_RESERVE',100000,100000,0,'KEEP','PENDING',
                        'CONFIRMED',CURRENT_TIMESTAMP,100000,1 FROM allocation_plan p
                        JOIN bank_transaction t ON t.id=p.deposit_txn_id WHERE p.id=? AND p.user_id=?
                    """,id,p01.id()));
        }
        em.clear();
        var first=data(read(p01,"/plans?limit=1",200));
        var newest=(Map<?,?>)((List<?>)first.get("items")).getFirst();
        assertEquals("P01-SAL-20261125",newest.get("salaryId"));
        assertEquals("PUDDING",newest.get("selectedRole"));
        assertEquals("READY_FOR_CONFIRMATION",newest.get("status"));
        assertEquals(0L,((Number)newest.get("actualExecutedKrw")).longValue());
        assertEquals(newest.get("planId"),first.get("nextCursor"));
        var second=data(read(p01,"/plans?limit=1&cursor="+first.get("nextCursor"),200));
        assertEquals("P01-SAL-20261023",((Map<?,?>)((List<?>)second.get("items")).getFirst()).get("salaryId"));
        assertNull(second.get("nextCursor"));
        var last=(Map<?,?>)((List<?>)second.get("items")).getFirst();
        var empty=data(read(p01,"/plans?limit=1&cursor="+last.get("planId"),200));
        assertEquals(List.of(),empty.get("items"));
        assertNull(empty.get("nextCursor"));
        assertEquals(List.of(),data(read(p02,"/plans",200)).get("items"));
        assertEquals("INVALID_CURSOR",error(read(p02,"/plans?cursor="+first.get("nextCursor"),400)));
        // 실제 적용 API 대신 위의 격리 저장 행을 읽는다. 본인만 상세 접근 가능하다.
        var planId=String.valueOf(newest.get("planId"));
        var detail=data(read(p01,"/plans/"+planId,200));
        var plan=(Map<?,?>)detail.get("plan");
        assertEquals(planId,plan.get("planId"));
        assertEquals("P01-SAL-20261125",plan.get("salaryId"));
        assertEquals(100000L,((Number)plan.get("principalKrw")).longValue());
        assertEquals(3100000L,((Number)plan.get("unallocatedKrw")).longValue());
        assertEquals("READY_FOR_CONFIRMATION",plan.get("status"));
        assertNull(plan.get("approvalId"));
        assertEquals("PUDDING",detail.get("selectedRole"));
        var lines=(List<?>)detail.get("latest");
        assertEquals(1,lines.size());
        var line=(Map<?,?>)lines.getFirst();
        assertEquals("LIVING",line.get("category"));
        assertEquals("KEEP",line.get("timing"));
        assertEquals(100000L,((Number)line.get("amountKrw")).longValue());
        assertNull(line.get("executionTotalKrw"));
        assertEquals(0L,((Number)line.get("existingFundingKrw")).longValue());
        assertEquals(List.of(),detail.get("approvalQuotes"));
        assertEquals(List.of(),detail.get("executions"));
        assertEquals(detail,data(read(p01,"/plans/"+planId,200)));
        assertEquals("COMMON_404",error(read(p02,"/plans/"+planId,404)));
        assertEquals("COMMON_404",error(read(p01,"/plans/not-a-plan",404)));
        var appliedHome=data(read(p01,"/dashboard",200));
        assertEquals(true,appliedHome.get("hasPlan"));
        assertEquals(List.of(),appliedHome.get("pending"));
        for (String field : List.of("reservedKrw","remainingLivingKrw","spentKrw"))
            assertNull(appliedHome.get(field));
        // 최신 계획에 합성 직접 적금 납입 항목을 저장한다. 원천 적금 계약을 변경하지 않는다.
        Long appliedId=jdbc.queryForObject("""
                SELECT p.id FROM allocation_plan p JOIN bank_transaction t ON t.id=p.deposit_txn_id
                WHERE p.user_id=? AND t.source_row_key='P01-SAL-20261125'
                """,Long.class,p01.id());
        assertEquals(1,jdbc.update("""
                UPDATE allocation_item SET planned_amount=60000,reserved_amount=60000,execution_total_amount=60000
                WHERE plan_id=? AND purpose='LIVING_RESERVE'
                """,appliedId));
        assertEquals(1,jdbc.update("""
                INSERT INTO allocation_item(plan_id,payment_account_id,savings_contract_id,category,purpose,planned_amount,
                    reserved_amount,released_amount,execution_timing,scheduled_date,status,effect_status,
                    created_at,execution_total_amount,plan_version)
                SELECT p.id,s.payment_account_id,s.id,'SAVING','SAVING_DEPOSIT',40000,40000,0,'WAIT',
                    DATE '2026-12-22','PENDING','ESTIMATED',CURRENT_TIMESTAMP,40000,1
                FROM allocation_plan p JOIN savings_contract s ON s.user_id=p.user_id
                WHERE p.id=? AND s.payment_account_id IS NOT NULL ORDER BY s.id LIMIT 1
                """,appliedId));
        em.clear();
        var withDirect=data(read(p01,"/plans/"+planId,200));
        var direct=((List<?>)withDirect.get("latest")).stream().map(v->(Map<?,?>)v)
                .filter(v->"SAVING_DEPOSIT".equals(v.get("purpose"))).findFirst().orElseThrow();
        assertEquals("WAIT",direct.get("timing"));
        assertEquals(40000L,((Number)direct.get("executionTotalKrw")).longValue());
        var actions=(List<?>)data(read(p01,"/dashboard",200)).get("pending");
        assertEquals(1,actions.size());
        var action=(Map<?,?>)actions.getFirst();
        assertEquals(direct.get("lineId"),action.get("lineId"));
        assertEquals(planId,action.get("planId"));
        assertEquals(40000L,((Number)action.get("remainingKrw")).longValue());
        var scheduled=dashboardEntries(data(read(p01,"/calendar?month=2026-12",200))).stream()
                .filter(v->direct.get("lineId").equals(v.get("entryId"))).toList();
        assertEquals(1,scheduled.size());
        assertEquals("ESTIMATED",scheduled.getFirst().get("state"));
        assertEquals("2026-12-22",scheduled.getFirst().get("date"));
        assertEquals(40000L,((Number)scheduled.getFirst().get("amountKrw")).longValue());
    }

}
