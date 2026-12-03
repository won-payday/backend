package com.won.payday.mydata;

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
    "app.mydata.mock.consent-validity-seconds=86400",
    "app.mydata.mock.source-as-of=2026-11-25T12:00:00+09:00"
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
    @Autowired SalaryPrincipalService salaryPrincipal;
    @Autowired AnalysisRunStore analysisRuns;
    private MockMvc mvc;

    @DynamicPropertySource
    static void isolatedDb(DynamicPropertyRegistry registry) {
        String url=System.getenv("PAYDAY_JPA_TEST_DB_URL");
        if(!"jdbc:postgresql://localhost:5432/payday_seed_review".equals(url)
                && !"jdbc:postgresql://127.0.0.1:5432/payday_seed_review".equals(url))
            throw new IllegalStateException("격리 검증 DB만 허용");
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
        return Map.of("salaryAccountRef","P01-B001","livingAccountRef","P01-B001","employer","MOCK_EMPLOYER_P01",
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
    @DisplayName("급여 원금 세션을 재사용하고 소유권·버전·작업권을 대조한다")
    void analysisRunUsesSalaryValidationAndDiscardsInvalidatedWork() throws Exception {
        Customer p01 = customer("P01");
        Customer p02 = customer("P02");
        var fixture = JSON.readTree(new ClassPathResource("fixtures/verification/v2.1/seed-read-expected.json")
                .getContentAsByteArray()).required("p01ReservationInputs");
        String salaryId = fixture.required("salaryTransactionKey").asText();
        var body = Map.of("salaryId", salaryId, "principalKrw", 2_900_000L);
        assertEquals("SETUP_INCOMPLETE", error(send(p01, "/runs", "draft", body, 409)));
        start(p01, all(p01), "run-sync");
        write(p01, "/settings/payroll", null, payroll(false), 200, false);
        send(p01, "/onboarding/complete", "run-onboarding", Map.of(), 200);
        long excess = fixture.required("salaryAmount").asLong() + 1;
        assertEquals("EXCEEDS_AVAILABLE", error(send(p01, "/runs", "over", Map.of(
                "salaryId", salaryId, "principalKrw", excess), 422)));
        var session = data(send(p01, "/runs", "draft", body, 201));
        assertEquals(300_000L, ((Number) session.get("unallocatedKrw")).longValue());
        assertEquals(session, data(send(p01, "/runs", "draft", body, 200)));
        UUID id = UUID.fromString((String) session.get("runId"));
        String path = "/runs/" + id;
        assertEquals("RUN_NOT_AVAILABLE", error(read(p02, path, 404)));
        assertEquals("RUN_NOT_READY", error(read(p01, path + "/candidates", 409)));
        assertEquals("STALE_VERSION", error(send(p01, path + "/start", "stale", Map.of("planVersion", 1), 409)));
        var work = analysisRuns.start(p01.id(), id, "worker", new RunInput(0));
        assertNotNull(work.lease());
        assertEquals("RUNNING", data(send(p01, path + "/start", "worker", Map.of("planVersion", 0), 202)).get("state"));
        assertEquals("RUN_ALREADY_RUNNING",
                error(send(p01, path + "/start", "other-worker", Map.of("planVersion", 0), 409)));
        var before = analysisRuns.get(p01.id(), id).expiresAt();
        read(p01, path, 200);
        assertEquals(before, analysisRuns.get(p01.id(), id).expiresAt());
        assertEquals(0L, jdbc.queryForObject("SELECT count(*) FROM allocation_plan WHERE user_id=? AND applied_session_id=?",
                Long.class, p01.id(), id));
        write(p01, "/settings/payroll", null, payroll(true), 200, false);
        em.clear();
        assertFalse(analysisRuns.stop(work.lease(), new Issue("LATE", "지연 응답", false), AnalysisSessionStatus.BLOCKED));
        assertEquals("NEEDS_REANALYSIS", data(read(p01, path, 200)).get("state"));
        assertEquals("RUN_NOT_READY", error(read(p01, path + "/candidates", 409)));
    }

    @Test
    @DisplayName("검증 급여와 기존 확보금을 분리하고 기관 이벤트와 알림을 중복 접수하지 않는다")
    void payrollIdentityAndPrincipal() throws Exception {
        Customer p01 = customer("P01");
        Customer p02 = customer("P02");
        var fixture = JSON.readTree(new ClassPathResource("fixtures/verification/v2.1/seed-read-expected.json")
                .getContentAsByteArray());
        var salaryInputs = fixture.required("p01ReservationInputs");
        var salaryAccount = fixture.required("salaryAccount");
        long deposit = salaryInputs.required("salaryAmount").asLong();
        long plannedSavings = salaryInputs.required("plannedSavingsAmount").asLong();
        String salaryId = salaryInputs.required("salaryTransactionKey").asText();
        String salaryPath = "/salaries/" + salaryId;
        var event = new java.util.HashMap<String, Object>(Map.of(
                "eventId", "payroll-event-1", "accountRef", salaryAccount.required("key").asText(), "transactionRef", salaryId,
                "payerLabel", "MOCK_EMPLOYER_P01", "postedAt", "2026-11-25T09:00:00+09:00",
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
        write(p01, "/settings/payroll", null, payroll(true), 200, false);

        var salary = data(read(p01, salaryPath, 200));
        assertEquals("ELIGIBLE", salary.get("eligibility"));
        assertEquals("2026-11-25", salary.get("creditedDate"));
        // TODO: 기대값 팀 확인 필요 — P01 기본 상태의 독립 API-13 선택 한도.
        long originalLimit = ((Number) salary.get("selectableMaxKrw")).longValue();
        assertTrue(originalLimit > 0 && originalLimit <= deposit);
        var principal = salaryPrincipal.requirePrincipal(p01.id(), salaryId, 2_900_000);
        assertEquals(300_000L, principal.unallocatedKrw());
        assertEquals(deposit, principal.depositKrw());
        read(p01, "/salaries/P01-BONUS-20261125", 404);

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
        assertEquals(1L, jdbc.queryForObject(
                "SELECT count(*) FROM payday_notification WHERE user_id=? AND status='PENDING'", Long.class, p01.id()));

        // 예정 적금 전액을 확보한 경우를 기존 P01 입력값으로 재현한다. 기존 Seed는 테스트 종료 시 복구된다.
        jdbc.update("UPDATE fund_reservation SET reserved_amount=?, remaining_amount=? WHERE user_id=?",
                plannedSavings, plannedSavings, p01.id());
        em.clear();
        var restricted = data(read(p01, salaryPath, 200));
        // TODO: 기대값 팀 확인 필요 — 예정 적금 전액을 확보한 상태의 독립 API-13 선택 한도.
        assertEquals("ELIGIBLE", restricted.get("eligibility"));
        long restrictedLimit = ((Number) restricted.get("selectableMaxKrw")).longValue();
        assertTrue(restrictedLimit > 0 && restrictedLimit < originalLimit);
        assertEquals(restrictedLimit, salaryPrincipal.requirePrincipal(p01.id(), salaryId, restrictedLimit).selectedKrw());
        var tooHigh = assertThrows(BusinessException.class,
                () -> salaryPrincipal.requirePrincipal(p01.id(), salaryId, restrictedLimit + 1));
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
        long bankBalance=accounts.stream().filter(a->"BANK".equals(a.get("kind")))
                .mapToLong(a->((Number)a.get("balanceKrw")).longValue()).sum();
        assertTrue(bankBalance>0);
        assertEquals(bankBalance,excluded);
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
        String p02Id=start(p02,all(p02),"initial");
        var p02Sync=data(read(p02,"/syncs/"+p02Id,200));
        assertEquals("EMPTY",scope(p02Sync,"BANK:LOAN").get("status"));
        assertEquals("EMPTY",scope(p02Sync,"SECURITIES:ACCOUNT").get("status"));
        assertEquals(0,scope(p02Sync,"BANK:LOAN").get("itemCount"));
        assertEquals("SETUP_INCOMPLETE",error(send(p01,"/onboarding/complete","complete",Map.of(),409)));
    }

    @Test
    @DisplayName("부분 실패 재조회와 철회 이후 접근 차단을 검증한다")
    void partialRetryAndRevocation() throws Exception {
        Customer p04=customer("P04"),p05=customer("P05");
        String p04Id=start(p04,all(p04),"initial");
        var s04=data(read(p04,"/syncs/"+p04Id,200));
        assertEquals("NOT_CONNECTED",scope(s04,"SECURITIES:ACCOUNT").get("status"));
        List<String> ids=all(p05);
        String parent=start(p05,ids,"initial");
        var s05=data(read(p05,"/syncs/"+parent,200));
        assertEquals("PARTIAL",s05.get("state"));
        assertEquals("FAILED",scope(s05,"BANK:LOAN").get("status"));
        assertNull(scope(s05,"BANK:LOAN").get("itemCount"));
        assertEquals("PARTIAL",scope(s05,"CARD:TRANSACTION").get("status"));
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
        var foreign=new java.util.HashMap<>(payroll(false));
        foreign.put("livingAccountRef","P02-B001");
        assertEquals("COMMON_404",error(write(p01,"/settings/payroll",null,foreign,404,false)));
        var settings=data(write(p01,"/settings/payroll",null,payroll(false),200,false));
        assertEquals("P01-B001",settings.get("salaryAccountRef"));
        assertEquals(settings.get("salaryAccountRef"),settings.get("livingAccountRef"));
        assertEquals(false,settings.get("notifications"));
        assertEquals("MOCK_EMPLOYER_P01",jdbc.queryForObject("SELECT company_match_token FROM payday_setting WHERE user_id=?",String.class,p01.id()));
        assertEquals(true,jdbc.queryForObject("SELECT living_account_id=salary_account_id AND salary_notification_enabled=false FROM payday_setting WHERE user_id=?",Boolean.class,p01.id()));
        var unknownShift=new java.util.HashMap<>(payroll(false));
        unknownShift.remove("paydayShiftRule");
        assertEquals("UNKNOWN",data(write(p01,"/settings/payroll",null,unknownShift,200,false)).get("paydayShiftRule"));
        var invalid=new java.util.HashMap<>(payroll(false));
        invalid.put("payday",32);
        write(p01,"/settings/payroll",null,invalid,400,false);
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
        // 팀 합의: 고객이 별도 키로 명시적으로 등록한 같은 지출은 각각 저장한다.
        edit.remove("scheduleId"); edit.put("active",true); edit.put("purpose","DEBT"); edit.put("itemType","DEBT_OTHER");
        var debtBody=Map.of("changes",List.of(edit));
        data(write(p01,"/expenses","debt-copy",debtBody,200,true));
        data(write(p01,"/expenses","debt-copy",debtBody,200,true));
        data(write(p01,"/expenses","debt-copy-again",debtBody,200,true));
        assertEquals(2L,jdbc.queryForObject("SELECT count(*) FROM expense_schedule WHERE user_id=? AND purpose='DEBT' AND name='테스트용 정기 생활비'",Long.class,p01.id()));
        assertEquals(flowBefore+3,jdbc.queryForObject("SELECT count(*) FROM planned_cashflow WHERE user_id=?",Long.class,p01.id()));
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
    @DisplayName("모든 정기지출 목적 및 금융 원천 수정안을 저장하고 원래 의무와 확보금을 보존한다")
    void editsAllExpensePurposesAndSourceForecasts() throws Exception {
        Customer p01=customer("P01"),p02=customer("P02");
        start(p01,all(p01),"initial");
        start(p02,all(p02),"initial");
        var before=data(read(p01,"/expenses",200));
        var rows=((List<?>)before.get("schedules")).stream().map(x->(Map<?,?>)x).toList();
        assertEquals(5,rows.size());
        var sourceCard=rows.stream().filter(x->"CARD".equals(x.get("purpose"))).findFirst().orElseThrow();
        var sourceDebt=rows.stream().filter(x->"DEBT".equals(x.get("purpose"))).findFirst().orElseThrow();
        var sourceSaving=rows.stream().filter(x->"SAVING_INVESTMENT".equals(x.get("purpose"))).findFirst().orElseThrow();
        var sourceDigestSql="""
                SELECT md5(jsonb_agg(to_jsonb(p) ORDER BY p.id)::text) FROM planned_cashflow p
                WHERE p.user_id=? AND p.source_kind IN ('LOAN','CARD','SAVINGS','AUTO_TRANSFER')
                """;
        var digest=jdbc.queryForObject(sourceDigestSql,String.class,p01.id());
        var fundDigest=jdbc.queryForObject("SELECT md5(jsonb_agg(to_jsonb(f) ORDER BY f.id)::text) FROM fund_reservation f WHERE user_id=?",String.class,p01.id());
        assertEquals(sourceCard.get("sourceExpectedProcessingDate"),sourceCard.get("expectedProcessingDate"));
        var edits=new ArrayList<Map<String,Object>>();
        for(var row:List.of(sourceCard,sourceDebt,sourceSaving)) {
            var edit=expenseEdit(row);
            // 테스트 전용 고객 입력. 시연 독립 금융 기대값을 바꾸지 않는다.
            edit.put("amountKrw",((Number)row.get("amountKrw")).longValue()+1L);
            edit.put("dueDay",Math.max(1,((Number)row.get("dueDay")).intValue()-1));
            edits.add(edit);
        }
        var foreign=new java.util.HashMap<>(edits.getFirst());
        foreign.put("paymentAccountRef","P02-B001");
        assertEquals("COMMON_404",error(write(p02,"/expenses","foreign-source",Map.of("changes",List.of(foreign)),404,true)));
        var changed=data(write(p01,"/expenses","source-edits",Map.of("changes",edits),200,true));
        var after=((List<?>)changed.get("schedules")).stream().map(x->(Map<?,?>)x).toList();
        assertEquals(rows.size(),after.size());
        for(var original:List.of(sourceCard,sourceDebt,sourceSaving)) {
            var override=after.stream().filter(x->original.get("scheduleId").equals(x.get("scheduleId"))).findFirst().orElseThrow();
            assertEquals("CUSTOMER_OVERRIDE",override.get("sourceType"));
            assertEquals(original.get("itemType"),override.get("itemType"));
            assertEquals("ESTIMATED",override.get("certainty"));
            assertEquals(original.get("amountKrw"),override.get("sourceAmountKrw"));
            assertEquals(original.get("expectedProcessingDate"),override.get("sourceExpectedProcessingDate"));
            assertEquals(((Number)original.get("amountKrw")).longValue()+1L,((Number)override.get("amountKrw")).longValue());
        }
        assertEquals(digest,jdbc.queryForObject(sourceDigestSql,String.class,p01.id()));
        assertEquals(fundDigest,jdbc.queryForObject("SELECT md5(jsonb_agg(to_jsonb(f) ORDER BY f.id)::text) FROM fund_reservation f WHERE user_id=?",String.class,p01.id()));
        assertEquals(3L,jdbc.queryForObject("SELECT count(*) FROM expense_schedule WHERE user_id=? AND origin_cashflow_id IS NOT NULL",Long.class,p01.id()));
        var manual=new ArrayList<Map<String,Object>>();
        var items=Map.of("LIVING","LIVING_OTHER","DEBT","DEBT_OTHER","SAVING_INVESTMENT","SAVING_INVESTMENT_OTHER","CARD","CARD_BILL","OTHER","OTHER");
        for(String purpose:List.of("LIVING","DEBT","SAVING_INVESTMENT","CARD","OTHER")) {
            manual.add(Map.of("itemType",items.get(purpose),"itemName","테스트 고객 "+purpose,"amountKrw",1000L,"dueDay",31,
                    "paymentMethod",purpose.equals("CARD")?"CARD":"BANK","paymentAccountRef","P01-B001","purpose",purpose,"active",true));
        }
        var added=data(write(p01,"/expenses","all-purposes",Map.of("changes",manual),200,true));
        var addedRows=((List<?>)added.get("schedules")).stream().map(x->(Map<?,?>)x).filter(x->"CUSTOMER_INPUT".equals(x.get("sourceType"))).toList();
        assertEquals(5,addedRows.size());
        assertEquals(Set.of("LIVING","DEBT","SAVING_INVESTMENT","CARD","OTHER"),addedRows.stream().map(x->x.get("purpose")).collect(java.util.stream.Collectors.toSet()));
        for(var row:addedRows) {
            assertEquals(items.get(row.get("purpose")),row.get("itemType"));
            assertNull(row.get("counterpartyLabel"));
            assertEquals("2026-11-30",row.get("expectedProcessingDate"));
            assertEquals("ESTIMATED",row.get("certainty"));
        }
        data(write(p01,"/settings/payroll",null,payroll(false),200,false));
        assertEquals("DASHBOARD",data(send(p01,"/onboarding/complete","complete-all",Map.of(),200)).get("next"));
        var disable=expenseEdit(after.stream().filter(x->"CARD".equals(x.get("purpose"))).findFirst().orElseThrow());
        disable.put("active",false);
        data(write(p01,"/expenses","disable-card-estimate",Map.of("changes",List.of(disable)),200,true));
        assertEquals(digest,jdbc.queryForObject(sourceDigestSql,String.class,p01.id()));
        assertEquals("SETTINGS",data(read(p01,"/entry",200)).get("next"));
        // 원천 지급 완료/취소 후에도 활성 수정안 때문에 최초 설정이 막히지 않아야 한다.
        for(var statusValue:List.of("PAID","CANCELLED")) {
            String purpose=statusValue.equals("PAID")?"DEBT":"SAVING_INVESTMENT";
            var original=after.stream().filter(x->purpose.equals(x.get("purpose"))).findFirst().orElseThrow();
            assertEquals(1,jdbc.update("""
                    UPDATE planned_cashflow p SET status=?
                    FROM expense_schedule e WHERE e.origin_cashflow_id=p.id AND e.user_id=? AND e.purpose=?
                    """,statusValue,p01.id(),purpose));
            em.clear();
            // 아직 DB에서 수정안이 활성인 상태에서 완료해야 ready()의 종료 원천 제외를 검증할 수 있다.
            assertEquals(1L, jdbc.queryForObject("""
                    SELECT count(*) FROM expense_schedule e
                    JOIN planned_cashflow p ON p.id=e.origin_cashflow_id
                    WHERE e.user_id=? AND e.purpose=? AND e.active=true AND p.status=?
                    """, Long.class, p01.id(), purpose, statusValue));
            assertEquals("DASHBOARD", data(send(p01,"/onboarding/complete","complete-active-"+purpose,Map.of(),200)).get("next"));
            var retired=((List<?>)data(read(p01,"/expenses",200)).get("schedules")).stream().map(x->(Map<?,?>)x)
                    .filter(x->original.get("scheduleId").equals(x.get("scheduleId"))).findFirst().orElseThrow();
            assertEquals(false,retired.get("active"));
            assertNull(retired.get("expectedProcessingDate"));
            var edit=expenseEdit(retired);
            edit.put("active",true);
            assertEquals("EXPENSE_CONFLICT",error(write(p01,"/expenses","retired-activate-"+purpose,Map.of("changes",List.of(edit)),409,true)));
            // DB의 실제 원천/확보금은 변경하지 않는 비활성화만 허용한다.
            var beforeDisable=jdbc.queryForObject(sourceDigestSql,String.class,p01.id());
            edit.put("active",false);
            data(write(p01,"/expenses","retired-disable-"+purpose,Map.of("changes",List.of(edit)),200,true));
            assertEquals(beforeDisable,jdbc.queryForObject(sourceDigestSql,String.class,p01.id()));
            assertEquals(fundDigest,jdbc.queryForObject("SELECT md5(jsonb_agg(to_jsonb(f) ORDER BY f.id)::text) FROM fund_reservation f WHERE user_id=?",String.class,p01.id()));
        }
        assertEquals("DASHBOARD",data(send(p01,"/onboarding/complete","complete-retired",Map.of(),200)).get("next"));

        // 격리 트랜잭션에서만 원천의 미래 회차를 재현한다. 기존 Seed는 변경하지 않는다.
        assertEquals(1, jdbc.update("""
                UPDATE planned_cashflow SET scheduled_date='2026-12-25', expected_processing_date='2026-12-28'
                WHERE user_id=? AND occurrence_key='P01-CARD-DEC'
                """, p01.id()));
        em.clear();
        var accountChange = expenseEdit(sourceCard);
        accountChange.put("dueDay", 25);
        accountChange.put("paymentAccountRef", "P01-B002");
        var alternateAccount = data(write(p01,"/expenses","override-other-account",Map.of("changes",List.of(accountChange)),200,true));
        var november = ((List<?>) alternateAccount.get("schedules")).stream().map(x -> (Map<?,?>) x)
                .filter(x -> sourceCard.get("scheduleId").equals(x.get("scheduleId"))).findFirst().orElseThrow();
        assertEquals("2026-11-25", november.get("expectedProcessingDate"));
        assertEquals("2026-12-28", november.get("sourceExpectedProcessingDate"));
        var movedSourceDigest = jdbc.queryForObject(sourceDigestSql, String.class, p01.id());
        accountChange.put("paymentAccountRef", sourceCard.get("paymentAccountRef"));
        var originalAccount = data(write(p01,"/expenses","override-return-account",Map.of("changes",List.of(accountChange)),200,true));
        var returned = ((List<?>) originalAccount.get("schedules")).stream().map(x -> (Map<?,?>) x)
                .filter(x -> sourceCard.get("scheduleId").equals(x.get("scheduleId"))).findFirst().orElseThrow();
        assertEquals("2026-11-25", returned.get("expectedProcessingDate"));
        assertEquals("2026-12-28", returned.get("sourceExpectedProcessingDate"));
        assertEquals("ESTIMATED", returned.get("certainty"));
        assertEquals(1L, jdbc.queryForObject("""
                SELECT count(*) FROM planned_cashflow f JOIN expense_schedule e ON e.id=f.expense_schedule_id
                WHERE e.user_id=? AND e.purpose='CARD' AND e.origin_cashflow_id IS NOT NULL
                  AND f.status='SCHEDULED' AND f.scheduled_date='2026-11-25'
                  AND f.expected_processing_date='2026-11-25'
                """, Long.class, p01.id()));
        assertEquals(movedSourceDigest, jdbc.queryForObject(sourceDigestSql, String.class, p01.id()));
    }

    private static Map<String,Object> expenseEdit(Map<?,?> row) {
        var edit=new java.util.HashMap<String,Object>();
        for(String name:List.of("scheduleId","itemType","itemName","counterpartyLabel","amountKrw","dueDay","paymentMethod","paymentAccountRef","purpose","active"))
            edit.put(name,row.get(name));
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
        // 동일 설정 재전송은 현재 완료 상태 및 분석 버전을 유지한다.
        data(write(p01,"/settings/payroll",null,payroll(false),200,false));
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
}
