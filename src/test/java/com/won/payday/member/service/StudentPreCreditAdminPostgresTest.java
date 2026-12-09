package com.won.payday.member.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.global.security.JwtTokenService;
import com.won.payday.global.security.PasswordVerifier;
import com.won.payday.mydata.repository.FinanceSyncRepository;
import com.won.payday.mydata.service.MockMydataPolicy;
import com.won.payday.mydata.service.MockSourceReplay;
import com.won.payday.support.DemoReviewClock;
import com.won.payday.support.ReviewDatabase;
import com.won.paydayops.DemoAccountCli;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.ArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.auditing.AuditingHandler;
import org.springframework.data.auditing.DateTimeProvider;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.JpaTransactionManager;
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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** CI 격리 DB 학생 가입 및 기존 관리자 지급 HTTP 실제 경로. */
@SpringBootTest(properties={
        "spring.jpa.hibernate.ddl-auto=validate","spring.sql.init.mode=never","spring.ai.model.chat=none",
        "app.signup.enabled=true","app.signup.student-enabled=true","app.signup.rolling-enabled=false",
        "app.signup.student-origin=https://admin.example.invalid","app.signup.student-pre-credit-enabled=true",
        "app.signup.access-controls-approved=true","app.signup.max-accounts=350",
        "app.signup.max-attempts-per-minute=240","app.signup.max-in-flight=8", // #231 운영 후보와 동일한 격리 설정
        "app.admin.student-targets-enabled=true","app.push.enabled=false",
        "app.push.in-app-enabled=false","app.payday.demo-deposit.enabled=true",
        "app.mydata.mock.enabled=true","app.mydata.mock.terms-version=demo-v1",
        "app.mydata.mock.consent-validity-seconds=86400","app.mydata.mock.terms-contract-enabled=false",
        "payday.execution.recovery-delay=PT1H"
})
@Import(DemoReviewClock.Config.class)
@ActiveProfiles("local")
@EnabledIfEnvironmentVariable(named="PAYDAY_STUDENT_PRE_CREDIT_TEST",matches="true")
class StudentPreCreditAdminPostgresTest {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private static final String ADMIN=random(),SIGN=random(),JWT=random();
    private static final String ORIGIN="https://admin.example.invalid";
    private static final LocalDate DAY=LocalDate.parse(System.getenv().getOrDefault("PAYDAY_PRE_CREDIT_BATCH_DATE","2026-12-09"));
    private static final OffsetDateTime SOURCE=DAY.atTime(6,0).atZone(SignupCatalog.KST).toOffsetDateTime();
    @MockitoSpyBean JdbcTemplate jdbc;
    @MockitoSpyBean PasswordVerifier passwords;
    @Autowired JwtTokenService tokens;
    @Autowired WebApplicationContext context;
    @Autowired SignupProvisioner provisioner;
    @Autowired SignupCatalog catalog;
    @Autowired AuditingHandler auditing;
    @Autowired DateTimeProvider auditClock;
    @Autowired DemoReviewClock clock;
    private MockMvc mvc;

    private static String random(){byte[] bytes=new byte[32];new SecureRandom().nextBytes(bytes);return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);}

    @DynamicPropertySource
    static void setupDatabase(DynamicPropertyRegistry r) throws Exception {
        String url=ReviewDatabase.url(),user=System.getenv("PAYDAY_JPA_TEST_DB_USERNAME"),password=System.getenv("PAYDAY_JPA_TEST_DB_PASSWORD");
        assertNotNull(user);assertNotNull(password);
        Path dir=Path.of(System.getenv("PAYDAY_STUDENT_PRE_CREDIT_REVIEW_DIR"));
        Path file=dir.resolve("catalog.json");
        String digest=Files.readString(dir.resolve("catalog.sha256")).strip();
        assertThrows(BusinessException.class,()->StudentPreCreditCatalog.read(file,"0".repeat(64),DAY));
        assertThrows(BusinessException.class,()->StudentPreCreditCatalog.read(file,digest,DAY.plusDays(1)));
        var approved=StudentPreCreditCatalog.read(file,digest,DAY);
        assertThrows(BusinessException.class,()->approved.require(SOURCE.minusSeconds(1)));
        r.add("spring.datasource.url",()->url);r.add("spring.datasource.username",()->user);r.add("spring.datasource.password",()->password);
        r.add("app.jwt.secret",()->JWT);r.add("app.admin.enabled",()->true);r.add("app.admin.access-controls-approved",()->true);
        r.add("app.admin.token",()->ADMIN);r.add("app.admin.ticket-key",()->SIGN);r.add("app.admin.origin",()->ORIGIN);
        r.add("app.admin.starts-at",()->SOURCE.minusMinutes(1).toInstant().toString());
        r.add("app.admin.ends-at",()->SOURCE.plusHours(12).toInstant().toString());r.add("app.admin.targets",()->"");
        r.add("app.signup.student-pre-credit-file",()->file.toString());
        r.add("app.signup.student-pre-credit-digest",()->digest);
        r.add("app.signup.student-pre-credit-date",DAY::toString);
    }
    @AfterEach void restore(){auditing.setDateTimeProvider(auditClock);}

    private void time(OffsetDateTime at){
        clock.set(at.toInstant());
        auditing.setDateTimeProvider(()->Optional.of(at));
        doReturn(at).when(jdbc).queryForObject(eq("SELECT clock_timestamp()"),org.mockito.ArgumentMatchers.<RowMapper<OffsetDateTime>>any());
    }
    private long scalar(String sql,Object... args){return jdbc.queryForObject(sql,Long.class,args);}
    private String account(long owner){return "SG"+owner+"-P01-B001";}
    private long balance(long owner){return scalar("SELECT balance FROM bank_account WHERE user_id=? AND source_account_key=?",owner,account(owner));}
    private String ref(long owner){return "SG"+owner+"-demo-payroll-P01-"+DAY;}

    private Map<?,?> request(MockHttpServletRequestBuilder b,String token,int expected,boolean admin)throws Exception{
        b.header("Authorization","Bearer "+token);
        if(admin)b.secure(true).header("X-Payday-Admin","1").header("Sec-Fetch-Site","same-origin").header("Origin",ORIGIN);
        String raw=mvc.perform(b).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        var envelope=JSON.readValue(raw,Map.class);
        assertEquals(true,envelope.get("success"));
        return (Map<?,?>)envelope.get("data");
    }
    private Map<?,?> postData(String path,String key,Map<String,?> data,String token,int code,boolean admin)throws Exception{
        return request(post("/api/v1"+path).header("Idempotency-Key",key).contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(data)),token,code,admin);
    }
    private String loginToken(long owner){
        String hash=jdbc.queryForObject("SELECT password_hash FROM users WHERE id=?",String.class,owner);
        return tokens.issue(owner,hash);
    }
    private Map<?,?> read(String path,String token)throws Exception{return request(get("/api/v1"+path),token,200,false);}
    private String setup(long owner,boolean notify)throws Exception{
        String token=loginToken(owner);
        var ids=new ArrayList<String>();
        var scopes=Map.of("BANK",List.of("ACCOUNT","TRANSACTION","LOAN"),"CARD",List.of("ACCOUNT","BILL","TRANSACTION"),
                "SECURITIES",List.of("ACCOUNT","TRANSACTION","HOLDING"));
        for(var entry:scopes.entrySet()){
            var data=postData("/consents","pc-consent-"+entry.getKey(),Map.of("institution",entry.getKey(),
                    "scopes",entry.getValue(),"accepted",true,"termsVersion","demo-v1"),token,201,false);
            ids.add((String)data.get("consentId"));
        }
        String sync=(String)postData("/syncs","pc-sync",Map.of("consentIds",ids),token,202,false).get("syncId");
        assertEquals("COMPLETED",read("/syncs/"+sync,token).get("state"));
        var recommend=(Map<?,?>)read("/assets",token).get("payrollRecommendation");
        assertNotNull(recommend);assertEquals(account(owner),recommend.get("salaryAccountRef"));
        assertEquals(3,((Number)recommend.get("sampleCount")).intValue());
        request(put("/api/v1/settings/payroll").contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(
                Map.of("salaryAccountRef",account(owner),"livingAccountRef",account(owner),"employer","모의회사 P01",
                        "payday",DAY.getDayOfMonth(),"notifications",notify,"paydayShiftRule","PREVIOUS_BUSINESS_DAY"))),token,200,false);
        postData("/onboarding/complete","pc-complete",Map.of(),token,200,false);
        assertNull(read("/dashboard",token).get("currentSalaryId"));
        return token;
    }


    private long signup(String login)throws Exception {
        var response=mvc.perform(post("/api/v1/auth/signup").secure(true).header("Origin",ORIGIN)
                .header("X-Payday-Browser","1").header("X-Payday-Student","1")
                .contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(Map.of("loginId",login,"password","synthetic-"+UUID.randomUUID(),"name","체험"))))
                .andExpect(status().isOk()).andReturn().getResponse();
        var envelope=JSON.readValue(response.getContentAsString(java.nio.charset.StandardCharsets.UTF_8),Map.class);
        assertEquals(true,envelope.get("success"));
        long owner=scalar("SELECT id FROM users WHERE login_id=?",login);
        // 가입 INSERT의 실제 DB clock은 테스트에서 제어되지 않는다. 격리 DB에서만
        // 고정 시연 시계와 신규 고객 생성 시각을 맞춘다. 금융 원장/약정은 바꾸지 않는다.
        assertEquals(1,jdbc.update("UPDATE users SET created_at=? WHERE id=? AND login_id=?",SOURCE.plusHours(1),owner,login));
        return owner;
    }

    @Test void studentsIndependentActualSignupAndPayroll()throws Exception {
        assertEquals("payday_seed_review",jdbc.queryForObject("SELECT current_database()",String.class));
        mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        var originals=jdbc.queryForList("SELECT id,balance,withdrawable_amount,balance_as_of FROM bank_account ORDER BY id");
        time(SOURCE.plusHours(1));
        long a=signup("STUPC"+DAY.toString().substring(8)+"A"),b=signup("STUPC"+DAY.toString().substring(8)+"B");
        assertNotEquals(a,b);
        for(long owner:List.of(a,b)) {
            assertEquals(250_000L,balance(owner));
            assertEquals(3L,scalar("SELECT count(*) FROM bank_transaction t JOIN bank_account a ON a.id=t.account_id WHERE a.user_id=? AND t.category='SALARY'",owner));
            assertEquals(36L,scalar("SELECT result_count FROM finance_sync WHERE user_id=? AND scope_key='P01:MOCK_AGGREGATED' AND endpoint_code='BANK-004'",owner));
        }
        String jwtA=setup(a,true),jwtB=setup(b,false);
        time(SOURCE.plusHours(1).plusMinutes(1));
        var page=request(get("/api/v1/internal/admin/users"),ADMIN,200,true);
        var rows=(List<?>)page.get("users");
        var expectedStudents=java.util.Set.of("user_"+a,"user_"+b);
        var found=new java.util.HashSet<String>();
        // 이전 날짜 검증 자료 및 활성 seed가 남아 있어도 이번 행사 대상만 지급 승인된다.
        String cursor=(String)page.get("nextCursor");
        int pages=0;
        for(;;){
            assertTrue(++pages<=((Number)page.get("registeredUsers")).longValue()+1);
            for(Object item:rows){
                var row=(Map<?,?>)item;
                String id=(String)row.get("userId");
                if(expectedStudents.contains(id)){
                    assertTrue(found.add(id));
                    assertEquals("STUDENT",row.get("role"));assertEquals("P01",row.get("persona"));
                    assertEquals("CHECK_REQUIRED",row.get("payrollStatus"));
                }else{
                    assertTrue(List.of("MEMBER","STUDENT").contains(row.get("role")));
                    assertEquals("NO_APPROVED_SOURCE",row.get("payrollStatus"));assertNull(row.get("amountKrw"));
                }
            }
            if(cursor==null)break;
            page=request(get("/api/v1/internal/admin/users").param("cursor",cursor),ADMIN,200,true);
            rows=(List<?>)page.get("users");cursor=(String)page.get("nextCursor");
        }
        assertEquals(expectedStudents,found);
        var preview=postData("/internal/admin/payroll/preview","unused",Map.of("scope","SELECTED","userIds",List.of("user_"+a)),ADMIN,200,true);
        assertEquals(1,((Number)preview.get("eligibleCount")).intValue());
        String ticket=(String)preview.get("ticket");assertNotNull(ticket);
        var paid=postData("/internal/admin/payroll/confirm","unused",Map.of("ticket",ticket),ADMIN,200,true);
        assertEquals("PAID",((Map<?,?>)((List<?>)paid.get("results")).getFirst()).get("state"));
        assertEquals(3_450_000L,balance(a));assertEquals(250_000L,balance(b));
        var repeat=postData("/internal/admin/payroll/confirm","unused",Map.of("ticket",ticket),ADMIN,200,true);
        assertEquals("ALREADY_PAID",((Map<?,?>)((List<?>)repeat.get("results")).getFirst()).get("state"));
        var all=postData("/internal/admin/payroll/preview","unused",Map.of("scope","ALL","userIds",List.of()),ADMIN,200,true);
        assertEquals(1,((Number)all.get("eligibleCount")).intValue());
        var result=postData("/internal/admin/payroll/confirm","unused",Map.of("ticket",all.get("ticket")),ADMIN,200,true);
        assertEquals("PAID",((Map<?,?>)((List<?>)result.get("results")).getFirst()).get("state"));
        for(long owner:List.of(a,b)) {
            assertEquals(3_450_000L,balance(owner));
            assertEquals(37L,scalar("SELECT result_count FROM finance_sync WHERE user_id=? AND scope_key='P01:MOCK_AGGREGATED' AND endpoint_code='BANK-004'",owner));
            assertEquals(1L,scalar("SELECT count(*) FROM bank_transaction t JOIN bank_account ba ON ba.id=t.account_id WHERE ba.user_id=? AND t.source_row_key=?",owner,ref(owner)));
            var token=owner==a?jwtA:jwtB;
            var salary=read("/salaries/"+ref(owner)+"?includeRecommendation=true",token);
            assertEquals("ELIGIBLE",salary.get("eligibility"));
            assertEquals(3_200_000L,((Number)salary.get("selectableMaxKrw")).longValue());
            assertEquals(2_050_000L,((Number)salary.get("requiredReserveKrw")).longValue());
            assertEquals(1_150_000L,((Number)salary.get("allocatableSurplusKrw")).longValue());
        }
        assertEquals(1L,scalar("SELECT count(*) FROM payday_notification WHERE user_id=?",a));
        assertEquals(0L,scalar("SELECT count(*) FROM payday_notification WHERE user_id=?",b));
        assertEquals(originals,jdbc.queryForList("SELECT id,balance,withdrawable_amount,balance_as_of FROM bank_account WHERE user_id NOT IN (?,?) ORDER BY id",a,b));
        // 동일 격리 검토본의 실제 P01 복제 경로로 승인 후보 51명을 만든다.
        // 해시 생성 비용만 재사용하며 금융 원천, 소유자 ID, 계좌와 급여 참조는 별개다.
        var selection=catalog.requireStudentSelection(SOURCE.plusHours(1).plusMinutes(1));
        String hash=jdbc.queryForObject("SELECT password_hash FROM users WHERE id=?",String.class,a);
        long extra=0;
        for(int i=0;i<49;i++){
            String login="STU"+DAY.toString().substring(8)+"L%03d".formatted(i);
            var created=provisioner.createSelected(new com.won.payday.member.dto.SignupInput(login,
                    "synthetic-test-only","격리 상한 검증"),hash,selection,"P01",1000);
            assertEquals(1,jdbc.update("UPDATE users SET created_at=? WHERE id=?",SOURCE.plusHours(1),created.owner()));
            extra=created.owner();
        }
        assertEquals(51L,scalar("""
                SELECT count(*) FROM users WHERE (login_id LIKE ? OR login_id LIKE ?) AND created_at>=? AND created_at<?
                ""","STU"+DAY.toString().substring(8)+"L%","STUPC"+DAY.toString().substring(8)+"%",SOURCE.minusMinutes(1),SOURCE.plusHours(12)));
        var over=mvc.perform(post("/api/v1/internal/admin/payroll/preview").secure(true)
                .header("Authorization","Bearer "+ADMIN).header("X-Payday-Admin","1")
                .header("Sec-Fetch-Site","same-origin").header("Origin",ORIGIN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(Map.of("scope","ALL","userIds",List.of()))))
                .andExpect(status().isConflict()).andReturn().getResponse();
        var error=JSON.readValue(over.getContentAsString(java.nio.charset.StandardCharsets.UTF_8),Map.class);
        assertEquals("ADMIN_BATCH_LIMIT",((Map<?,?>)error.get("error")).get("code"));
        assertNull(error.get("data"));
        assertEquals(250_000L,balance(extra));
        // 이미 발급한 확인권도 전체 학생 수에 영향받지 않는다.
        var replay=postData("/internal/admin/payroll/confirm","unused",Map.of("ticket",ticket),ADMIN,200,true);
        assertEquals("ALREADY_PAID",((Map<?,?>)((List<?>)replay.get("results")).getFirst()).get("state"));
        setup(extra,false);
        // 최초 설정 직후 동일한 고정 시각은 신규 급여가 아니다. 운영의 엄격한
        // creditedAt > firstCompletedAt 검증을 유지하고, 격리 테스트의 시각만 진행한다.
        var firstCompleted=jdbc.queryForObject("""
                SELECT min(created_at) FROM finance_access_request
                WHERE user_id=? AND operation='ONBOARDING'
                  AND payload_json->'completed'='true'::jsonb
                  AND payload_json->>'event' IS NULL
                """,(rs,n)->rs.getObject(1,OffsetDateTime.class),extra);
        assertNotNull(firstCompleted);
        assertTrue(firstCompleted.isEqual(SOURCE.plusHours(1).plusMinutes(1)));
        var sameInstant=postData("/internal/admin/payroll/preview","unused",
                Map.of("scope","SELECTED","userIds",List.of("user_"+extra)),ADMIN,200,true);
        assertEquals(0,((Number)sameInstant.get("eligibleCount")).intValue());
        assertNull(sameInstant.get("ticket"));
        assertEquals(250_000L,balance(extra));
        time(SOURCE.plusHours(1).plusMinutes(2));
        var single=postData("/internal/admin/payroll/preview","unused",Map.of("scope","SELECTED","userIds",List.of("user_"+extra)),ADMIN,200,true);
        var candidates=(List<?>)single.get("candidates");
        assertEquals(1,candidates.size());
        var candidate=(Map<?,?>)candidates.getFirst();
        assertEquals("READY",candidate.get("status"),()->"isolated single preview reason="+candidate.get("reason"));
        assertEquals(1,((Number)single.get("eligibleCount")).intValue());
        assertNotNull(single.get("ticket"));
        var singlePaid=postData("/internal/admin/payroll/confirm","unused",Map.of("ticket",single.get("ticket")),ADMIN,200,true);
        assertEquals("PAID",((Map<?,?>)((List<?>)singlePaid.get("results")).getFirst()).get("state"));
        assertEquals(3_450_000L,balance(extra));
        assertEquals(3_450_000L,balance(a));assertEquals(3_450_000L,balance(b));
        // 학생 자동 진입의 모든 BCrypt 호출에서 실제 트랜잭션이 없음을 검증한다.
        org.mockito.Mockito.doAnswer(invocation -> {
            assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
            return invocation.callRealMethod();
        }).when(passwords).encodeForSignup(org.mockito.ArgumentMatchers.anyString());
        org.mockito.Mockito.doAnswer(invocation -> {
            assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
            return invocation.callRealMethod();
        }).when(passwords).matches(org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.nullable(String.class));
        verifyAutomaticStudentEntry();
        verifyStudentEntryBurst();
        System.out.println("STUDENT_PRE_CREDIT_ADMIN_VERIFIED date="+DAY);
    }

    private MockHttpServletRequestBuilder studentEntry(String step) {
        return post("/api/v1/auth/student/"+step).secure(true).header("Origin",ORIGIN)
                .header("X-Payday-Browser","1").header("X-Payday-Student","1")
                .header("Sec-Fetch-Site","same-origin");
    }

    private jakarta.servlet.http.Cookie browserCookie(org.springframework.mock.web.MockHttpServletResponse response,String name) {
        String header=response.getHeader("Set-Cookie");
        assertNotNull(header);
        assertTrue(header.startsWith(name+"="));
        assertTrue(header.contains("HttpOnly")&&header.contains("Secure")&&header.contains("SameSite=Strict"));
        return new jakarta.servlet.http.Cookie(name,header.substring(name.length()+1,header.indexOf(';')));
    }

    private void verifyAutomaticStudentEntry() throws Exception {
        long before=scalar("SELECT count(*) FROM users WHERE login_id LIKE 'STU%'");
        mvc.perform(post("/api/v1/auth/student/prepare").secure(true).header("Origin",ORIGIN)
                .header("X-Payday-Browser","1")).andExpect(status().isForbidden());
        mvc.perform(studentEntry("prepare").header("Origin","https://other.example.invalid"))
                .andExpect(status().isForbidden());
        mvc.perform(studentEntry("enter")).andExpect(status().isBadRequest());
        var prepared=mvc.perform(studentEntry("prepare")).andExpect(status().isOk()).andReturn().getResponse();
        var recovery=browserCookie(prepared,"__Host-payday-student-recovery");
        assertEquals(before,scalar("SELECT count(*) FROM users WHERE login_id LIKE 'STU%'"));
        var first=mvc.perform(studentEntry("enter").cookie(recovery))
                .andExpect(status().isOk()).andReturn().getResponse();
        var session=browserCookie(first,"__Host-payday-session");
        var firstData=(Map<?,?>)JSON.readValue(first.getContentAsString(java.nio.charset.StandardCharsets.UTF_8),Map.class).get("data");
        assertEquals("Cookie",firstData.get("tokenType"));assertNull(firstData.get("accessToken"));
        String id=(String)((Map<?,?>)firstData.get("user")).get("id");
        long owner=Long.parseLong(id.substring(5));
        assertEquals(250_000L,balance(owner));
        assertEquals(1L,scalar("SELECT count(*) FROM users WHERE id=? AND login_id ~ '^STU[A-Z0-9]{7}$'",owner));
        var statusResponse=mvc.perform(get("/api/v1/auth/session").cookie(session))
                .andExpect(status().isOk()).andReturn().getResponse();
        var statusData=(Map<?,?>)JSON.readValue(statusResponse.getContentAsString(java.nio.charset.StandardCharsets.UTF_8),Map.class).get("data");
        assertEquals(id,statusData.get("userId"));assertEquals(true,statusData.get("student"));assertEquals(false,statusData.get("demoInvite"));
        mvc.perform(studentEntry("enter").cookie(recovery,session)).andExpect(status().isForbidden());
        var restored=mvc.perform(studentEntry("prepare").cookie(recovery)).andExpect(status().isOk()).andReturn().getResponse();
        var restoredCookie=browserCookie(restored,"__Host-payday-student-recovery");
        assertEquals(recovery.getValue(),restoredCookie.getValue());
        var repeat=mvc.perform(studentEntry("enter").cookie(restoredCookie)).andExpect(status().isOk()).andReturn().getResponse();
        var repeatData=(Map<?,?>)JSON.readValue(repeat.getContentAsString(java.nio.charset.StandardCharsets.UTF_8),Map.class).get("data");
        assertEquals(id,((Map<?,?>)repeatData.get("user")).get("id"));
        assertEquals(before+1,scalar("SELECT count(*) FROM users WHERE login_id LIKE 'STU%'"));
        var other=browserCookie(mvc.perform(studentEntry("prepare")).andExpect(status().isOk()).andReturn().getResponse(),
                "__Host-payday-student-recovery");
        var second=mvc.perform(studentEntry("enter").cookie(other)).andExpect(status().isOk()).andReturn().getResponse();
        var secondData=(Map<?,?>)JSON.readValue(second.getContentAsString(java.nio.charset.StandardCharsets.UTF_8),Map.class).get("data");
        String secondId=(String)((Map<?,?>)secondData.get("user")).get("id");
        assertNotEquals(id,secondId);assertEquals(250_000L,balance(Long.parseLong(secondId.substring(5))));
        assertEquals(before+2,scalar("SELECT count(*) FROM users WHERE login_id LIKE 'STU%'"));
    }

    private record BurstResult(int status,long nanos,String userId,int attempts,int http429,int http503,int firstEnterStatus) {}

    private static final int BURST_ATTEMPTS=24;
    private static final long BURST_BUDGET_NANOS=java.util.concurrent.TimeUnit.SECONDS.toNanos(90);

    private boolean retryable(org.springframework.mock.web.MockHttpServletResponse response,boolean entry) throws Exception {
        if(response.getStatus()==503)return entry;
        if(response.getStatus()!=429)return false;
        var data=JSON.readValue(response.getContentAsString(java.nio.charset.StandardCharsets.UTF_8),Map.class);
        return data.get("error") instanceof Map<?,?> e && "SIGNUP_RATE_LIMIT".equals(e.get("code"));
    }

    private boolean pauseBurst(int attempt,long begin) throws InterruptedException {
        long wait=1000+java.util.concurrent.ThreadLocalRandom.current().nextLong(Math.min(4000,1000L*(attempt+1)));
        if(attempt+1>=BURST_ATTEMPTS || System.nanoTime()-begin+java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(wait)>=BURST_BUDGET_NANOS)return false;
        Thread.sleep(wait);
        return true;
    }

    /** 각각 독립적인 가상 학생의 prepare → 같은 복구 쿠키 enter 재시도 → 인증 확인을 수행한다. */
    private BurstResult burstStudent() throws Exception {
        long begin=System.nanoTime();
        int requests=0, limited=0, unavailable=0, firstEnter=0;
        jakarta.servlet.http.Cookie recovery=null;
        for(int attempt=0;attempt<BURST_ATTEMPTS;attempt++){
            var res=mvc.perform(studentEntry("prepare")).andReturn().getResponse();
            requests++;
            int status=res.getStatus();
            if(status==200){recovery=browserCookie(res,"__Host-payday-student-recovery");break;}
            if(status==429)limited++;if(status==503)unavailable++;
            if(!retryable(res,false)||!pauseBurst(attempt,begin))
                return new BurstResult(status,System.nanoTime()-begin,null,requests,limited,unavailable,0);
        }
        if(recovery==null)throw new AssertionError("missing prepared student credential");
        for(int attempt=0;attempt<BURST_ATTEMPTS;attempt++){
            var res=mvc.perform(studentEntry("enter").cookie(recovery)).andReturn().getResponse();
            requests++;
            int status=res.getStatus();
            if(attempt==0)firstEnter=status;
            if(status==200){
                var data=(Map<?,?>)JSON.readValue(res.getContentAsString(java.nio.charset.StandardCharsets.UTF_8),Map.class).get("data");
                String userId=(String)((Map<?,?>)data.get("user")).get("id");
                var session=browserCookie(res,"__Host-payday-session");
                var confirmed=mvc.perform(get("/api/v1/auth/session").cookie(session)).andReturn().getResponse();
                assertEquals(200,confirmed.getStatus());
                var sessionData=(Map<?,?>)JSON.readValue(confirmed.getContentAsString(java.nio.charset.StandardCharsets.UTF_8),Map.class).get("data");
                assertEquals(userId,sessionData.get("userId"));
                assertEquals(true,sessionData.get("student"));assertEquals(false,sessionData.get("demoInvite"));
                return new BurstResult(200,System.nanoTime()-begin,userId,requests,limited,unavailable,firstEnter);
            }
            if(status==429)limited++;if(status==503)unavailable++;
            if(!retryable(res,true)||!pauseBurst(attempt,begin))
                return new BurstResult(status,System.nanoTime()-begin,null,requests,limited,unavailable,firstEnter);
        }
        throw new AssertionError("student retry loop exhausted");
    }

    /** 격리 단일 WAS 실제 MockMvc+PostgreSQL. 12/09 30명, 12/10 80명 동시 시작. */
    private void verifyStudentEntryBurst() throws Exception {
        final int count=DAY.equals(LocalDate.of(2026,12,10))?80:30;
        long before=scalar("SELECT count(*) FROM users WHERE login_id LIKE 'STU%'");
        var ready=new java.util.concurrent.CountDownLatch(count);
        var start=new java.util.concurrent.CountDownLatch(1);
        var pool=java.util.concurrent.Executors.newFixedThreadPool(count);
        var futures=new ArrayList<java.util.concurrent.Future<BurstResult>>();
        var results=new ArrayList<BurstResult>();
        try {
            for(int i=0;i<count;i++)futures.add(pool.submit(()->{
                ready.countDown();
                if(!start.await(30,java.util.concurrent.TimeUnit.SECONDS))throw new IllegalStateException("burst start timeout");
                return burstStudent();
            }));
            assertTrue(ready.await(30,java.util.concurrent.TimeUnit.SECONDS));
            start.countDown();
            for(var future:futures)results.add(future.get(150,java.util.concurrent.TimeUnit.SECONDS));
        } finally {
            start.countDown();
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(30,java.util.concurrent.TimeUnit.SECONDS));
        }
        long ok=results.stream().filter(r->r.status()==200).count();
        long throttled=results.stream().filter(r->r.status()==429).count();
        long unavailable=results.stream().filter(r->r.status()==503).count();
        long first429=results.stream().filter(r->r.firstEnterStatus()==429).count();
        long first503=results.stream().filter(r->r.firstEnterStatus()==503).count();
        int totalRequests=results.stream().mapToInt(BurstResult::attempts).sum();
        int total429=results.stream().mapToInt(BurstResult::http429).sum();
        int total503=results.stream().mapToInt(BurstResult::http503).sum();
        var sorted=results.stream().mapToLong(BurstResult::nanos).sorted().toArray();
        var successes=results.stream().filter(r->r.status()==200).mapToLong(BurstResult::nanos).sorted().toArray();
        long p95ms=java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(sorted[(int)Math.ceil(count*0.95)-1]);
        long successP95ms=ok==0?-1:java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(successes[(int)Math.ceil(ok*0.95)-1]);
        System.out.printf(java.util.Locale.ROOT,
                "STUDENT_ENTRY_BURST date=%s clients=%d maxInFlight=8 perMinute=240 http200=%d final429=%d final503=%d other=%d firstEnter429=%d firstEnter503=%d totalRequests=%d total429=%d total503=%d p95ms=%d successP95ms=%d finalRate503=%.2f%% requestRate503=%.2f%%%n",
                DAY,count,ok,throttled,unavailable,count-ok-throttled-unavailable,first429,first503,totalRequests,total429,total503,p95ms,successP95ms,unavailable*100.0/count,total503*100.0/totalRequests);
        var owners=new java.util.HashSet<String>();
        for(var result:results)if(result.status()==200){
            assertNotNull(result.userId());assertTrue(owners.add(result.userId()));
            assertEquals(250_000L,balance(Long.parseLong(result.userId().substring(5))));
        }
        assertEquals(before+ok,scalar("SELECT count(*) FROM users WHERE login_id LIKE 'STU%'"));
        assertEquals(count,ok,"all concurrent students must finish with a unique valid session within bounded retries");
    }
}
