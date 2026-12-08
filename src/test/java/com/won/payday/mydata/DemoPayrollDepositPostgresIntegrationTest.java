package com.won.payday.mydata;

import com.won.payday.ai.dto.AnalysisRunDtos;
import com.won.payday.ai.service.AnalysisRunStore;
import com.won.payday.ai.service.FinancialPreparationProbe;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.member.service.SetupReceipts;
import com.won.payday.support.ReviewDatabase;
import com.won.payday.support.DemoReviewClock;
import org.springframework.context.annotation.Import;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.HashMap;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.auditing.AuditingHandler;
import org.springframework.data.auditing.DateTimeProvider;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 승인된 별도 입금 전 archive에서만 실행한다. 두 고객의 실제 서비스와 커밋/롤백을 검증한다. */
@SpringBootTest(properties={
        "spring.jpa.hibernate.ddl-auto=validate","spring.sql.init.mode=never","spring.ai.model.chat=none",
        "payday.execution.recovery-delay=PT1H","app.mydata.mock.enabled=true",
        "app.mydata.mock.terms-version=demo-v1","app.mydata.mock.consent-validity-seconds=86400",
        "app.payday.demo-deposit.enabled=true"
})
@Import(DemoReviewClock.Config.class)
@ActiveProfiles("local")
@EnabledIfEnvironmentVariable(named="PAYDAY_PRE_CREDIT_HTTP_TEST",matches="true")
class DemoPayrollDepositPostgresIntegrationTest {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private static final String OPERATOR=randomToken(), BANK=randomToken(), ADMIN=randomToken(), TICKET=randomToken(), SENTINEL="!MOCK_FIXTURE_LOGIN_DISABLED!";
    private static final String ADMIN_ORIGIN="https://admin.example.invalid";
    private static final Set<String> DAYS=Set.of("2026-12-07","2026-12-08","2026-12-09","2026-12-10");
    // 독립 selected-principal-expected.json과 원본 합성 원장의 수치; 운영 manifest에서 기대값을 복사하지 않는다.
    private record Expected(String persona,String login,String account,String company,long before,long amount,long after,
                            long sourceBefore,long sourceRows,long mandatory,long discretionary) {}
    private static final Expected P02=new Expected("P02","PAYDAY02","P02-B001","모의회사 P02",
            4700000L,2800000L,7500000L,21L,16L,1000000L,1800000L);
    private static final Expected P03=new Expected("P03","PAYDAY03","P03-B001","모의회사 P03",
            300000L,2600000L,2900000L,18L,15L,2100000L,500000L);
    private Expected expected;
    private String requestedRef;
    @MockitoSpyBean JdbcTemplate jdbc;
    @MockitoSpyBean SetupReceipts setupReceipts;
    @Autowired WebApplicationContext context;
    @Autowired AuditingHandler auditing;
    @Autowired DateTimeProvider auditClock;
    @Autowired AnalysisRunStore runs;
    @Autowired DemoReviewClock reviewClock;
    private MockMvc mvc;
    private String jwt;
    @AfterEach void restoreAuditClock(){auditing.setDateTimeProvider(auditClock);}
    private static String randomToken(){byte[] key=new byte[32];new SecureRandom().nextBytes(key);return Base64.getUrlEncoder().withoutPadding().encodeToString(key);}
    @DynamicPropertySource
    static void isolated(DynamicPropertyRegistry r){
        String url=ReviewDatabase.url(),user=System.getenv("PAYDAY_JPA_TEST_DB_USERNAME"),password=System.getenv("PAYDAY_JPA_TEST_DB_PASSWORD");
        if(user==null||password==null)throw new IllegalStateException("review DB credentials required");
        byte[] key=new byte[32];new SecureRandom().nextBytes(key);
        String secret=Base64.getEncoder().encodeToString(key);
        r.add("spring.datasource.url",()->url);r.add("spring.datasource.username",()->user);r.add("spring.datasource.password",()->password);
        r.add("app.jwt.secret",()->secret);r.add("app.payday.mock-payroll-token",()->BANK);r.add("app.payday.demo-deposit.token",()->OPERATOR);
        String persona=System.getenv().getOrDefault("PRE_CREDIT_PERSONA","P02");
        String login="PAYDAY"+persona.substring(1);
        var read=new JdbcTemplate(new DriverManagerDataSource(url,user,password));
        long owner=read.queryForObject("SELECT id FROM users WHERE login_id=?",Long.class,persona);
        Instant now=LocalDate.parse(System.getenv("DEMO_DATE")).atStartOfDay(java.time.ZoneId.of("Asia/Seoul")).toInstant();
        r.add("app.admin.enabled",()->true);r.add("app.admin.access-controls-approved",()->true);
        r.add("app.admin.token",()->ADMIN);r.add("app.admin.ticket-key",()->TICKET);
        r.add("app.admin.origin",()->ADMIN_ORIGIN);
        r.add("app.admin.starts-at",()->now.toString());
        r.add("app.admin.ends-at",()->now.plusSeconds(86399).toString());
        r.add("app.admin.targets",()->owner+":"+login+":JUDGE:"+persona);
    }
    private void setTime(OffsetDateTime time){
        reviewClock.set(time.toInstant());
        auditing.setDateTimeProvider(()->Optional.of(time.withOffsetSameInstant(ZoneOffset.UTC)));
        doReturn(time).when(jdbc).queryForObject(eq("SELECT clock_timestamp()"),org.mockito.ArgumentMatchers.<RowMapper<OffsetDateTime>>any());
    }
    private Map<?,?> request(MockHttpServletRequestBuilder b,String auth,int code)throws Exception{
        if(auth!=null)b.header("Authorization","Bearer "+auth);
        String raw=mvc.perform(b).andExpect(status().is(code)).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return JSON.readValue(raw,Map.class);
    }
    private Map<?,?> body(Map<?,?> result){assertEquals(true,result.get("success"));return (Map<?,?>)result.get("data");}
    private MockHttpServletRequestBuilder postBody(String path,String key,Map<String,?> value)throws Exception{
        return post("/api/v1"+path).header("Idempotency-Key",key).contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(value));
    }
    private Map<?,?> send(String path,String key,Map<String,?> value,int code)throws Exception{return body(request(postBody(path,key,value),jwt,code));}
    private Map<?,?> read(String path)throws Exception{return body(request(get("/api/v1"+path),jwt,200));}
    private Map<?,?> deposit(String date,String auth,int code)throws Exception{
        return deposit(date,requestedRef,auth,code);
    }
    private Map<?,?> deposit(String date,String ref,String auth,int code)throws Exception{
        Map<String,Object> payload=new HashMap<>();payload.put("demoDate",date);
        if(ref!=null)payload.put("depositRef",ref);
        return request(postBody("/internal/demo-payroll-deposits","ignored",payload),auth,code);
    }
    private MockHttpServletRequestBuilder adminHeaders(MockHttpServletRequestBuilder request){
        return request.secure(true).header("X-Payday-Admin","1").header("Sec-Fetch-Site","same-origin").header("Origin",ADMIN_ORIGIN);
    }
    private Map<?,?> adminPreview(String scope,List<String> ids)throws Exception{
        return body(request(adminHeaders(postBody("/internal/admin/payroll/preview","unused",Map.of("scope",scope,"userIds",ids))),ADMIN,200));
    }
    private Map<?,?> adminConfirm(String ticket,int status)throws Exception{
        var result=request(adminHeaders(postBody("/internal/admin/payroll/confirm","unused",Map.of("ticket",ticket))),ADMIN,status);
        return status==200?body(result):result;
    }
    private static Map<?,?> firstResult(Map<?,?> data,String key){
        return (Map<?,?>)((List<?>)data.get(key)).getFirst();
    }
    private String consent(String institution,List<String> scopes)throws Exception{
        return (String)send("/consents","pre-credit-"+institution,Map.of("institution",institution,"scopes",scopes,"accepted",true,"termsVersion","demo-v1"),201).get("consentId");
    }
    private long scalar(String sql,Object... args){return jdbc.queryForObject(sql,Long.class,args);}
    private long balance(long owner){return scalar("SELECT balance FROM bank_account WHERE user_id=? AND source_account_key=?",owner,expected.account());}

    // 실제 격리 PostgreSQL 조회: 같은 관측 시각 이전/이후의 기기 기록을 분리한다.
    private void assertObservedPresence(long owner,OffsetDateTime observedAt) {
        var push=org.mockito.Mockito.mock(com.won.payday.notification.service.PushService.class);
        org.mockito.Mockito.when(push.inAppEnabled()).thenReturn(true);
        var query=new com.won.payday.admin.service.AdminPayrollService(
                context.getBean(com.won.payday.admin.service.AdminAccess.class),jdbc,
                context.getBean(com.won.payday.payday.service.PendingPayrollSource.class),
                context.getBean(com.won.payday.payday.service.DemoPayrollDepositService.class),push);
        long device=jdbc.queryForObject("""
                INSERT INTO push_device(user_id,device_ref,created_at) VALUES (?,?,?) RETURNING id
                """,Long.class,owner,UUID.randomUUID(),observedAt.minusSeconds(3));
        UUID earlier=UUID.randomUUID(),later=UUID.randomUUID();
        try {
            for(var item:List.of(earlier,later)){
                OffsetDateTime seen=item.equals(earlier)?observedAt.minusSeconds(2):observedAt.plusSeconds(1);
                assertEquals(1,jdbc.update("""
                        INSERT INTO push_client(device_id,client_ref,sequence,active,last_seen_at) VALUES (?,?,1,true,?)
                        """,device,item,seen));
            }
            var page=query.users(null,2);
            assertTrue(page.presenceEnabled());
            assertTrue(observedAt.isEqual(page.observedAt()));
            assertEquals(1L,page.onlineUsers().longValue());
            var row=page.users().getFirst();
            assertEquals("user_"+owner,row.userId());
            assertEquals("ONLINE",row.presence());
            assertTrue(observedAt.minusSeconds(2).isEqual(row.lastSeenAt()));
            // 관측 시각 이후의 기록만 남으면 UNKNOWN, 현재 접속 집계에도 넣지 않는다.
            assertEquals(1,jdbc.update("DELETE FROM push_client WHERE device_id=? AND client_ref=?",device,earlier));
            var futureOnly=query.users(null,2);
            assertEquals(0L,futureOnly.onlineUsers().longValue());
            assertEquals("UNKNOWN",futureOnly.users().getFirst().presence());
            assertNull(futureOnly.users().getFirst().lastSeenAt());
        } finally {
            // 이 테스트에서 만든 기기/클라이언트만 제거한다. 공유 DB 또는 다른 고객은 건드리지 않는다.
            jdbc.update("DELETE FROM push_client WHERE device_id=? AND client_ref IN (?,?)",device,earlier,later);
            assertEquals(1,jdbc.update("DELETE FROM push_device WHERE id=? AND user_id=?",device,owner));
        }
    }

    @Test
    @DisplayName("실제 모의 입금 전 대기, 원장/조회/완료 증빙 원자 갱신 및 중복 거절을 검증한다")
    void committedDepositAndRollback()throws Exception{
        String date=System.getenv("DEMO_DATE");
        assertTrue(DAYS.contains(date),"approved weekday fixture required");
        String persona=System.getenv().getOrDefault("PRE_CREDIT_PERSONA","P02");
        expected=switch(persona){case "P02"->P02;case "P03"->P03;default->throw new AssertionError("approved fixture required");};
        LocalDate day=LocalDate.parse(date);
        String ref="demo-payroll-"+expected.persona()+"-"+day;
        // 기존 날짜만 보내는 요청도 계속 검증하고, 다른 합성 원천은 승인 참조로 선택한다.
        requestedRef=expected==P02?null:ref;
        OffsetDateTime source=OffsetDateTime.parse(date+"T06:00:00+09:00"),completed=source.plusHours(1),credited=completed.plusMinutes(1);
        assertEquals("payday_seed_review",jdbc.queryForObject("SELECT current_database()",String.class));
        assertEquals(5L,scalar("SELECT count(*) FROM users WHERE password_hash=?",SENTINEL));
        assertEquals(105L,scalar("SELECT count(*) FROM bank_transaction"));
        assertEquals(78L,scalar("SELECT count(*) FROM finance_sync WHERE data_as_of=?",source));
        long owner=scalar("SELECT id FROM users WHERE login_id=? AND email=lower(?)||'@example.invalid'",expected.persona(),expected.persona());
        assertEquals(expected.before(),balance(owner));
        setTime(completed);
        mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String password=UUID.randomUUID().toString();
        assertEquals(1,jdbc.update("UPDATE users SET login_id=?,password_hash=? WHERE id=? AND password_hash=?",
                expected.login(),new BCryptPasswordEncoder(12).encode(password),owner,SENTINEL));
        jwt=(String)body(request(postBody("/auth/login","pre-credit-login",Map.of("loginId",expected.login(),"password",password)),null,200)).get("accessToken");
        assertNotNull(jwt);
        request(adminHeaders(get("/api/v1/internal/admin/session")),null,401);
        request(adminHeaders(get("/api/v1/internal/admin/session")),jwt,401);
        request(adminHeaders(get("/api/v1/internal/admin/session")),BANK,401);
        request(get("/api/v1/internal/admin/session").secure(true),ADMIN,403);
        request(get("/api/v1/internal/admin/session").secure(true).header("X-Payday-Admin","1")
                .header("Origin","https://other.example.invalid"),ADMIN,403);
        assertEquals(true,body(request(adminHeaders(get("/api/v1/internal/admin/session")),ADMIN,200)).get("authenticated"));
        var users=body(request(adminHeaders(get("/api/v1/internal/admin/users").param("size","2")),ADMIN,200));
        assertEquals(5L,((Number)users.get("registeredUsers")).longValue());
        assertEquals(1,((List<?>)users.get("users")).size());
        assertNull(users.get("nextCursor"));
        var approvedRow=firstResult(users,"users");
        assertEquals("user_"+owner,approvedRow.get("userId"));
        assertEquals("JUDGE",approvedRow.get("role"));
        assertFalse(approvedRow.containsKey("passwordHash"));
        assertFalse(approvedRow.containsKey("email"));
        assertObservedPresence(owner,completed);
        var nextPage=body(request(adminHeaders(get("/api/v1/internal/admin/users").param("size","2")
                .param("cursor","user_"+owner)),ADMIN,200));
        assertEquals(5L,((Number)nextPage.get("registeredUsers")).longValue());
        assertTrue(((List<?>)nextPage.get("users")).isEmpty());
        assertNull(nextPage.get("nextCursor"));
        var beforeSetup=adminPreview("ALL",List.of());
        assertEquals(0,((Number)beforeSetup.get("eligibleCount")).intValue());
        assertNull(beforeSetup.get("ticket"));
        var notApproved=adminPreview("SELECTED",List.of("user_9223372036854775807"));
        assertEquals("NOT_APPROVED",firstResult(notApproved,"candidates").get("status"));
        deposit(date,null,401);deposit(date,BANK,401);deposit(date,jwt,403);
        deposit("2026-12-06",OPERATOR,400);
        deposit(date,"not-approved-source",OPERATOR,400);
        // 형식 오류는 DTO 경계에서, 형식이 올바른 미승인 참조는 원천 조회에서 거절한다.
        for(String malformed:List.of("", " ", "a/b", "a".repeat(129)))
            deposit(date,malformed,OPERATOR,400);
        assertEquals(expected.before(),balance(owner));
        assertEquals(105L,scalar("SELECT count(*) FROM bank_transaction"));
        assertEquals(0L,scalar("SELECT count(*) FROM payroll_event_receipt"));
        deposit(date,OPERATOR,409);
        assertEquals(expected.before(),balance(owner));
        var ids=List.of(consent("BANK",List.of("ACCOUNT","TRANSACTION","LOAN")),consent("CARD",List.of("ACCOUNT","BILL","TRANSACTION")),consent("SECURITIES",List.of("ACCOUNT","TRANSACTION","HOLDING")));
        String sync=(String)send("/syncs","pre-credit-sync",Map.of("consentIds",ids),202).get("syncId");
        assertEquals("COMPLETED",read("/syncs/"+sync).get("state"));
        var recommend=(Map<?,?>)read("/assets").get("payrollRecommendation");
        assertNotNull(recommend);assertEquals(expected.account(),recommend.get("salaryAccountRef"));
        assertEquals(expected.company(),recommend.get("employer"));assertEquals(3,((Number)recommend.get("sampleCount")).intValue());
        var setting=Map.of("salaryAccountRef",expected.account(),"livingAccountRef",expected.account(),"employer",expected.company(),
                "payday",day.getDayOfMonth(),"notifications",true,"paydayShiftRule","PREVIOUS_BUSINESS_DAY");
        body(request(put("/api/v1/settings/payroll").contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(setting)),jwt,200));
        deposit(date,OPERATOR,409); // 명시적 최초 완료 전
        send("/onboarding/complete","pre-credit-complete",Map.of(),200);
        if(date.equals("2026-12-07")){
            String wrong="demo-payroll-"+(expected==P02?"P03":"P02")+"-"+day;
            deposit(date,wrong,OPERATOR,409);
            assertEquals(expected.before(),balance(owner));
            assertEquals(105L,scalar("SELECT count(*) FROM bank_transaction"));
        }
        var waiting=read("/dashboard");assertNull(waiting.get("currentSalaryId"));
        String old=(String)waiting.get("availableSalaryId");assertNotNull(old);
        var oldSalary=read("/salaries/"+old);assertEquals("UNAVAILABLE",oldSalary.get("eligibility"));
        assertEquals(0L,((Number)oldSalary.get("selectableMaxKrw")).longValue());
        var oldRecommendation=read("/salaries/"+old+"?includeRecommendation=true");
        assertEquals("INELIGIBLE",oldRecommendation.get("allocationRecommendationStatus"));
        assertEquals(Boolean.FALSE,oldRecommendation.get("allocationRecommended"));
        assertNull(oldRecommendation.get("requiredReserveKrw"));
        assertNull(oldRecommendation.get("allocatableSurplusKrw"));
        var belowMinimum=request(postBody("/runs","pre-credit-old-minimum",Map.of("salaryId",old,"principalKrw",100000L)),jwt,400);
        assertEquals("BELOW_MIN_PRINCIPAL",((Map<?,?>)belowMinimum.get("error")).get("code"));
        // 최소 원금을 충족해도 선택 상한이 0원인 이전 급여는 거절해야 한다.
        var rejected=request(postBody("/runs","pre-credit-old-rejected",Map.of("salaryId",old,"principalKrw",200000L)),jwt,422);
        assertEquals("EXCEEDS_AVAILABLE",((Map<?,?>)rejected.get("error")).get("code"));
        // 새 정책에서는 만료 회차의 신규 세션을 만들 수 없다. 격리 DB에만 구 정책의 미적용 세션을 재현한다.
        UUID oldRun=UUID.randomUUID();
        long oldTxn=scalar("SELECT t.id FROM bank_transaction t JOIN bank_account a ON a.id=t.account_id WHERE a.user_id=? AND t.source_row_key=?",owner,old);
        var legacyState=Map.of("input",Map.of("salaryId",old,"unallocatedKrw",0L),"snapshotId",UUID.randomUUID().toString());
        assertEquals(1,jdbc.update("""
                INSERT INTO analysis_session(id,user_id,deposit_txn_id,principal_amount,data_version,status,
                    session_data,schema_version,created_at,updated_at,expires_at,absolute_expires_at,lock_version)
                VALUES (?,?,?,100000,1,'RUNNING',CAST(? AS jsonb),1,?,?,?,?,0)
                """,oldRun,owner,oldTxn,JSON.writeValueAsString(legacyState),source,source,credited.plusHours(1),credited.plusHours(2)));
        long journal=scalar("SELECT count(*) FROM finance_access_request WHERE user_id=?",owner);
        long foreignSources=scalar("SELECT count(*) FROM finance_sync WHERE user_id<>? AND data_as_of=?",owner,source);
        long otherBalance=scalar("SELECT sum(balance) FROM bank_account WHERE user_id<>?",owner);
        long oldVersion=scalar("SELECT data_version FROM analysis_session WHERE id=?",oldRun);
        setTime(credited);
        // 실제 원장/조회 갱신이 이뤄진 다음 완료 증빙 단계에서 실패를 주입하여 전체 롤백을 확인한다.
        doThrow(new BusinessException(ErrorCode.SYNC_CONFLICT)).doCallRealMethod().when(setupReceipts)
                .save(eq(owner),eq("ONBOARDING"),eq("internal-payroll-"+ref),anyString(),anyMap());
        deposit(date,OPERATOR,409);
        assertEquals(expected.before(),balance(owner));
        assertEquals(105L,scalar("SELECT count(*) FROM bank_transaction"));
        assertEquals(journal,scalar("SELECT count(*) FROM finance_access_request WHERE user_id=?",owner));
        assertEquals(oldVersion,scalar("SELECT data_version FROM analysis_session WHERE id=?",oldRun));
        assertEquals(0L,scalar("SELECT count(*) FROM payroll_event_receipt"));
        assertNull(read("/dashboard").get("currentSalaryId"));
        // 격리 fixture의 선접수 영수증: 입금 원장이 없으면 READY가 아니어야 한다.
        String eventKey=SetupReceipts.keyHash(ref);
        assertEquals(1,jdbc.update("""
                INSERT INTO payroll_event_receipt(event_key_hash,request_fingerprint,match_state,created_at)
                VALUES (?,?,'UNCONFIRMED',?)
                """,eventKey,"0".repeat(64),credited));
        var preexisting=adminPreview("SELECTED",List.of("user_"+owner));
        assertEquals(0,((Number)preexisting.get("eligibleCount")).intValue());
        assertNull(preexisting.get("ticket"));
        assertEquals("BLOCKED",firstResult(preexisting,"candidates").get("status"));
        assertEquals("EVENT_CONFLICT",firstResult(preexisting,"candidates").get("reason"));
        assertEquals(expected.before(),balance(owner));
        assertEquals(105L,scalar("SELECT count(*) FROM bank_transaction"));
        assertEquals(1L,scalar("SELECT count(*) FROM payroll_event_receipt"));
        // 이 테스트에서 직접 추가한 격리 증빙만 제거하고 기존 정상 지급 회귀를 계속한다.
        assertEquals(1,jdbc.update("DELETE FROM payroll_event_receipt WHERE event_key_hash=? AND match_state='UNCONFIRMED'",eventKey));
        // 고객 잠금 이후/잔액 쓰기 직전의 두 확인권 검사에서 각각 만료를 재현한다.
        var deposits=context.getBean(com.won.payday.payday.service.DemoPayrollDepositService.class);
        assertEquals(ErrorCode.CHECK_EXPIRED,assertThrows(BusinessException.class,
                ()->deposits.adminDeposit(day,ref,owner,expected.login(),()->false)).getErrorCode());
        var checks=new java.util.concurrent.atomic.AtomicInteger();
        assertEquals(ErrorCode.CHECK_EXPIRED,assertThrows(BusinessException.class,
                ()->deposits.adminDeposit(day,ref,owner,expected.login(),()->checks.incrementAndGet()==1)).getErrorCode());
        assertEquals(2,checks.get());
        assertEquals(expected.before(),balance(owner));
        assertEquals(105L,scalar("SELECT count(*) FROM bank_transaction"));
        assertEquals(journal,scalar("SELECT count(*) FROM finance_access_request WHERE user_id=?",owner));
        assertEquals(0L,scalar("SELECT count(*) FROM payroll_event_receipt"));
        // 미리보기는 승인 고객/원천을 재검증하지만 금융 원장에는 쓰지 않는다.
        var preview=adminPreview("SELECTED",List.of("user_"+owner));
        assertEquals(1,((Number)preview.get("eligibleCount")).intValue());
        assertEquals("READY",firstResult(preview,"candidates").get("status"));
        assertEquals(expected.amount(),((Number)firstResult(preview,"candidates").get("amountKrw")).longValue());
        assertEquals(expected.before(),balance(owner));
        assertEquals(105L,scalar("SELECT count(*) FROM bank_transaction"));
        assertEquals(journal,scalar("SELECT count(*) FROM finance_access_request WHERE user_id=?",owner));
        String ticket=(String)preview.get("ticket");
        assertNotNull(ticket);
        String tampered=(ticket.charAt(0)=='A'?"B":"A")+ticket.substring(1);
        adminConfirm(tampered,400);
        assertEquals(expected.before(),balance(owner));
        var batch=adminConfirm(ticket,200);
        var payment=firstResult(batch,"results");
        assertEquals("PAID",payment.get("state"));
        assertEquals(ref,payment.get("salaryId"));
        assertEquals("PENDING",payment.get("notificationStatus"));
        assertEquals(preview.get("operationId"),batch.get("operationId"));
        var replay=adminConfirm(ticket,200);
        assertEquals("ALREADY_PAID",firstResult(replay,"results").get("state"));
        var afterPreview=adminPreview("ALL",List.of());
        assertEquals(0,((Number)afterPreview.get("eligibleCount")).intValue());
        assertEquals("ALREADY_PAID",firstResult(afterPreview,"candidates").get("status"));
        var received=body(deposit(date,OPERATOR,200));
        assertEquals(ref,received.get("salaryId"));assertEquals("MATCHED",received.get("state"));
        assertEquals(expected.amount(),((Number)received.get("amountKrw")).longValue());
        assertTrue(credited.isEqual(OffsetDateTime.parse((String)received.get("creditedAt"))));
        assertEquals(expected.after(),balance(owner));
        assertEquals(106L,scalar("SELECT count(*) FROM bank_transaction"));
        assertEquals(expected.sourceBefore()+1,scalar("SELECT result_count FROM finance_sync WHERE user_id=? AND scope_key=? AND endpoint_code='BANK-004'",owner,expected.persona()+":MOCK_AGGREGATED"));
        assertEquals(expected.sourceRows(),scalar("SELECT count(*) FROM finance_sync WHERE user_id=? AND data_as_of=? AND requested_at=?",owner,credited,credited));
        assertEquals(foreignSources,scalar("SELECT count(*) FROM finance_sync WHERE user_id<>? AND data_as_of=?",owner,source));
        assertEquals(otherBalance,scalar("SELECT sum(balance) FROM bank_account WHERE user_id<>?",owner));
        assertEquals("BLOCKED",jdbc.queryForObject("SELECT status FROM analysis_session WHERE id=?",String.class,oldRun));
        assertEquals(oldVersion+1,scalar("SELECT data_version FROM analysis_session WHERE id=?",oldRun));
        assertTrue(completed.isEqual(jdbc.queryForObject("SELECT min(created_at) FROM finance_access_request WHERE user_id=? AND operation='ONBOARDING' AND payload_json->>'event' IS NULL",(rs,n)->rs.getObject(1,OffsetDateTime.class),owner)));
        assertEquals(1L,scalar("SELECT count(*) FROM payday_notification WHERE user_id=? AND status='PENDING'",owner));
        assertEquals(1L,scalar("SELECT count(*) FROM payroll_event_receipt"));
        // 재요청은 현재 시각이 달라지고 DB가 timestamptz를 UTC로 반환해도 동일 응답이어야 한다.
        long afterJournal=scalar("SELECT count(*) FROM finance_access_request WHERE user_id=?",owner);
        setTime(credited.plusSeconds(1));
        assertEquals(received,body(deposit(date,OPERATOR,200)));
        assertEquals(afterJournal,scalar("SELECT count(*) FROM finance_access_request WHERE user_id=?",owner));
        assertEquals(expected.after(),balance(owner));
        assertEquals(1L,scalar("SELECT count(*) FROM payroll_event_receipt"));
        assertTrue(credited.isEqual(jdbc.queryForObject("SELECT trans_at FROM bank_transaction WHERE source_row_key=?",
                (rs,n)->rs.getObject(1,OffsetDateTime.class),ref)));
        assertEquals(106L,scalar("SELECT count(*) FROM bank_transaction"));
        assertEquals(1L,scalar("SELECT count(*) FROM payday_notification WHERE user_id=?",owner));
        assertEquals(ref,read("/dashboard").get("currentSalaryId"));
        assertEquals(ref,read("/dashboard").get("availableSalaryId"));
        var salary=read("/salaries/"+ref);
        assertEquals("ELIGIBLE",salary.get("eligibility"));assertEquals(expected.amount(),((Number)salary.get("selectableMaxKrw")).longValue());
        assertEquals("NOT_REQUESTED", salary.get("allocationRecommendationStatus"));
        assertEquals(Boolean.FALSE, salary.get("allocationRecommended"));
        var newRecommendation=read("/salaries/"+ref+"?includeRecommendation=true");
        assertEquals("RECOMMENDED",newRecommendation.get("allocationRecommendationStatus"));
        assertEquals(Boolean.TRUE,newRecommendation.get("allocationRecommended"));
        assertEquals(expected.mandatory(),((Number)newRecommendation.get("requiredReserveKrw")).longValue());
        assertEquals(expected.discretionary(),((Number)newRecommendation.get("allocatableSurplusKrw")).longValue());
        assertEquals(expected.amount(),((Number)newRecommendation.get("selectableMaxKrw")).longValue());
        assertEquals(ref,read("/dashboard").get("currentSalaryId"));
        long txn=scalar("SELECT id FROM bank_transaction WHERE source_row_key=?",ref);
        var prepared=FinancialPreparationProbe.inspect(context,owner,txn,expected.amount());
        assertNotNull(prepared.fact());
        assertEquals(expected.mandatory(),((Number)((Map<?,?>)prepared.fact().get("facts")).get("mandatory_need_krw")).longValue());
        assertEquals(expected.discretionary(),((Number)prepared.fact().get("discretionary_krw")).longValue());
        UUID run=UUID.fromString((String)send("/runs","pre-credit-new-run",Map.of("salaryId",ref,"principalKrw",expected.amount()),201).get("runId"));
        // 두 번째 고객은 같은 서비스에서 독립 산술과 분석 시작까지 확인한다. P02 전용 후보/적용 시연은 기존대로 유지한다.
        if(expected==P03){assertNotNull(run);return;}
        var lease=runs.start(owner,run,"pre-credit-start",new AnalysisRunDtos.RunInput(0,1L)).lease();
        FinancialPreparationProbe.publishForSelection(context,runs,lease);
        String path="/runs/"+run;
        var card=(Map<?,?>)((List<?>)read(path+"/candidates").get("candidates")).getFirst();
        String candidate=(String)card.get("candidateId");
        body(request(put("/api/v1"+path+"/selection").contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(Map.of("candidateId",candidate,"revision",1L,"factPackVersion",1L,"planVersion",0))),jwt,200));
        send(path+"/apply","pre-credit-apply",Map.of("salaryId",ref,"revision",1L,"factPackVersion",1L,
                "expectedPlanVersion",0,"candidateId",candidate,"source","CANDIDATE"),200);
        var applied=read("/dashboard");
        assertEquals(true,applied.get("hasPlan"));assertNull(applied.get("currentSalaryId"));assertNull(applied.get("availableSalaryId"));
        assertEquals(expected.amount(),scalar("SELECT principal_amount FROM allocation_plan WHERE user_id=?",owner));
        assertEquals(106L,scalar("SELECT count(*) FROM bank_transaction"));
    }
}
