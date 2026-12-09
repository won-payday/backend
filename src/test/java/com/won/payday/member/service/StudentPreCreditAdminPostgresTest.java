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
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import javax.sql.DataSource;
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
import static org.mockito.Mockito.doReturn;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** CI 격리 DB 학생 가입 및 기존 관리자 지급 HTTP 실제 경로. */
@SpringBootTest(properties={
        "spring.jpa.hibernate.ddl-auto=validate","spring.sql.init.mode=never","spring.ai.model.chat=none",
        "app.signup.enabled=true","app.signup.student-enabled=true","app.signup.rolling-enabled=true",
        "app.signup.student-origin=https://admin.example.invalid","app.signup.student-pre-credit-enabled=true",
        "app.signup.access-controls-approved=true","app.signup.max-accounts=350",
        "app.signup.max-attempts-per-minute=100","app.signup.max-in-flight=4",
        "app.admin.student-targets-enabled=true","app.push.enabled=false",
        "app.push.in-app-enabled=false","app.payday.demo-deposit.enabled=true",
        "app.mydata.mock.enabled=true","app.mydata.mock.terms-version=demo-v1",
        "app.mydata.mock.consent-validity-seconds=86400","app.mydata.mock.terms-contract-enabled=false",
        "payday.execution.recovery-delay=PT1H"
})
@Import({DemoReviewClock.Config.class,StudentPreCreditAdminPostgresTest.JdbcClockConfig.class})
@ActiveProfiles("local")
@EnabledIfEnvironmentVariable(named="PAYDAY_STUDENT_PRE_CREDIT_TEST",matches="true")
class StudentPreCreditAdminPostgresTest {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private static final String ADMIN=random(),SIGN=random(),JWT=random();
    private static final String ORIGIN="https://admin.example.invalid";
    private static final LocalDate DAY=LocalDate.parse(System.getenv().getOrDefault("PAYDAY_PRE_CREDIT_BATCH_DATE","2026-12-09"));
    private static final OffsetDateTime SOURCE=DAY.atTime(6,0).atZone(SignupCatalog.KST).toOffsetDateTime();
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtTokenService tokens;
    @Autowired WebApplicationContext context;
    @Autowired SignupProvisioner provisioner;
    @Autowired SignupCatalog catalog;
    @MockitoSpyBean JudgeAccessService judges;
    @Autowired com.won.payday.payday.service.DemoPayrollDepositService deposits;
    @Autowired AuditingHandler auditing;
    @Autowired DateTimeProvider auditClock;
    @Autowired DemoReviewClock clock;
    private MockMvc mvc;
    private final java.util.Set<String> judgeTokens=new java.util.HashSet<>();

    /**
     * 날짜를 바꾸는 한 SQL만 대체하고 나머지는 실제 PostgreSQL JDBC를 수행한다.
     * 100개 복제와 80개 전체 온보딩/급여 처리의 호출 인자·스택을 Mockito가 보관하지 않게 한다.
     * 운영 Bean이나 다른 테스트에는 적용되지 않는다.
     */
    @TestConfiguration(proxyBeanMethods=false)
    static class JdbcClockConfig {
        @Bean @Primary
        JdbcTemplate jdbcTemplate(DataSource dataSource,DemoReviewClock clock) {
            return new JdbcTemplate(dataSource) {
                @Override
                @SuppressWarnings("unchecked")
                public <T> T queryForObject(String sql,RowMapper<T> rowMapper) {
                    if("SELECT clock_timestamp()".equals(sql))
                        return (T)OffsetDateTime.ofInstant(clock.instant(),SignupCatalog.KST);
                    return super.queryForObject(sql,rowMapper);
                }
            };
        }
    }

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
        String event=UUID.randomUUID().toString(),key=random();
        r.add("app.judge.enabled",()->true);
        r.add("app.judge.access-controls-approved",()->true);
        r.add("app.judge.event",()->event);r.add("app.judge.key",()->key);
        r.add("app.judge.origin",()->ORIGIN);
        r.add("app.judge.starts-at",()->SOURCE.minusMinutes(1).toInstant().toString());
        r.add("app.judge.ends-at",()->SOURCE.plusHours(12).toInstant().toString());
        // 승인된 pack은 운영 정원이 실수로 4보다 커도 네 자리에서 멈춰야 한다.
        r.add("app.judge.max-accounts",()->6);
    }
    @AfterEach void restore(){auditing.setDateTimeProvider(auditClock);}

    private void time(OffsetDateTime at){
        clock.set(at.toInstant());
        auditing.setDateTimeProvider(()->Optional.of(at));
        assertEquals(at,jdbc.queryForObject("SELECT clock_timestamp()",
                (rs,n)->rs.getObject(1,OffsetDateTime.class)));
    }
    private long scalar(String sql,Object... args){return jdbc.queryForObject(sql,Long.class,args);}
    private String account(long owner){return "SG"+owner+"-P01-B001";}
    private long balance(long owner){return scalar("SELECT balance FROM bank_account WHERE user_id=? AND source_account_key=?",owner,account(owner));}
    private String ref(long owner){return "SG"+owner+"-demo-payroll-P01-"+DAY;}

    private Map<?,?> request(MockHttpServletRequestBuilder b,String token,int expected,boolean admin)throws Exception{
        if(judgeTokens.contains(token))
            b.secure(true).cookie(new jakarta.servlet.http.Cookie("__Host-payday-session",token))
                    .header("X-Payday-Browser","1").header("Sec-Fetch-Site","same-origin");
        else b.header("Authorization","Bearer "+token);
        if(admin)b.secure(true).header("X-Payday-Admin","1").header("Sec-Fetch-Site","same-origin").header("Origin",ORIGIN);
        var result=mvc.perform(b).andReturn();
        var response=result.getResponse();
        if(response.getStatus()!=expected){
            // 실패한 경로의 HTTP 상태만 기록한다. 토큰/확인권/본문/사용자 데이터는 출력하지 않는다.
            var handler=result.getHandler();
            String route=handler instanceof org.springframework.web.method.HandlerMethod method
                    ?method.getBeanType().getSimpleName()+"."+method.getMethod().getName():"UNRESOLVED";
            System.out.printf("STUDENT_ADMIN_HTTP date=%s method=%s handler=%s expected=%d actual=%d%n",
                    DAY,result.getRequest().getMethod(),route,expected,response.getStatus());
        }
        assertEquals(expected,response.getStatus(),"student/admin HTTP status");
        String raw=response.getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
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
        return setup(owner,notify,"P01",loginToken(owner));
    }
    private String setup(long owner,boolean notify,String persona,String token)throws Exception{
        String account="SG"+owner+"-"+persona+"-B001";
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
        assertNotNull(recommend);assertEquals(account,recommend.get("salaryAccountRef"));
        assertEquals(3,((Number)recommend.get("sampleCount")).intValue());
        request(put("/api/v1/settings/payroll").contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(
                Map.of("salaryAccountRef",account,"livingAccountRef",account,"employer","모의회사 "+persona,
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
        // 실제 릴리스 pack이 같은 커밋에 들어와도 날짜별 격리 테스트를 오염시키지 않는다.
        doReturn(JudgePreCreditCatalog.unconfigured()).when(judges).payrollCatalog();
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
        // 기존 2명 + 실제 P01 복제 98명: ALL/SELECTED 100명 경계와 101명 거절.
        var selection=catalog.requireStudentSelection(SOURCE.plusHours(1).plusMinutes(1));
        String hash=jdbc.queryForObject("SELECT password_hash FROM users WHERE id=?",String.class,a);
        var batchOwners=new ArrayList<Long>();
        batchOwners.add(a);batchOwners.add(b);
        for(int i=0;i<98;i++){
            String login="STU"+DAY.toString().substring(8)+"L%03d".formatted(i);
            var created=provisioner.createSelected(new com.won.payday.member.dto.SignupInput(login,
                    "synthetic-test-only","격리 상한 검증"),hash,selection,"P01",1000);
            assertEquals(1,jdbc.update("UPDATE users SET created_at=? WHERE id=?",SOURCE.plusHours(1),created.owner()));
            batchOwners.add(created.owner());
        }
        var ids100=batchOwners.stream().map(owner->"user_"+owner).toList();
        var selected100=postData("/internal/admin/payroll/preview","unused",Map.of("scope","SELECTED","userIds",ids100),ADMIN,200,true);
        assertEquals(100,((List<?>)selected100.get("candidates")).size());
        // 발표 당일 격리 회귀에서 80명 실제 설정 및 전체 지급을 검증한다.
        var readyOwners=DAY.equals(LocalDate.of(2026,12,10))?batchOwners.subList(2,82):List.<Long>of();
        for(long owner:readyOwners){
            setup(owner,false);
        }
        time(SOURCE.plusHours(1).plusMinutes(2));
        long previewStart=System.nanoTime();
        var all100=postData("/internal/admin/payroll/preview","unused",Map.of("scope","ALL","userIds",List.of()),ADMIN,200,true);
        long previewMs=java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-previewStart);
        assertEquals(100,((List<?>)all100.get("candidates")).size());
        assertEquals(readyOwners.size(),((Number)all100.get("eligibleCount")).intValue());
        if(!readyOwners.isEmpty()){
            String bulkTicket=(String)all100.get("ticket");assertNotNull(bulkTicket);
            long confirmStart=System.nanoTime();
            var bulk=postData("/internal/admin/payroll/confirm","unused",Map.of("ticket",bulkTicket),ADMIN,200,true);
            long confirmMs=java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-confirmStart);
            var payments=(List<?>)bulk.get("results");
            assertEquals(80,payments.size());
            for(var payment:payments)assertEquals("PAID",((Map<?,?>)payment).get("state"));
            for(long owner:readyOwners){
                assertEquals(3_450_000L,balance(owner));
                assertEquals(1L,scalar("SELECT count(*) FROM bank_transaction t JOIN bank_account ba ON ba.id=t.account_id WHERE ba.user_id=? AND t.source_row_key=?",owner,ref(owner)));
            }
            var again=postData("/internal/admin/payroll/confirm","unused",Map.of("ticket",bulkTicket),ADMIN,200,true);
            assertEquals(80,((List<?>)again.get("results")).size());
            for(var payment:(List<?>)again.get("results"))assertEquals("ALREADY_PAID",((Map<?,?>)payment).get("state"));
            System.out.printf("ADMIN_PAYROLL_BATCH_VERIFIED date=%s clients=80 previewMs=%d confirmMs=%d%n",DAY,previewMs,confirmMs);
        }
        String extraLogin="STU"+DAY.toString().substring(8)+"L098";
        var created=provisioner.createSelected(new com.won.payday.member.dto.SignupInput(extraLogin,
                "synthetic-test-only","격리 상한 검증"),hash,selection,"P01",1000);
        long extra=created.owner();
        assertEquals(1,jdbc.update("UPDATE users SET created_at=? WHERE id=?",SOURCE.plusHours(1),extra));
        var ids101=new ArrayList<>(ids100);ids101.add("user_"+extra);
        mvc.perform(post("/api/v1/internal/admin/payroll/preview").secure(true)
                .header("Authorization","Bearer "+ADMIN).header("X-Payday-Admin","1")
                .header("Sec-Fetch-Site","same-origin").header("Origin",ORIGIN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(Map.of("scope","SELECTED","userIds",ids101))))
                .andExpect(status().isBadRequest());
        assertEquals(101L,scalar("""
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
        assertTrue(firstCompleted.isEqual(SOURCE.plusHours(1).plusMinutes(2)));
        var sameInstant=postData("/internal/admin/payroll/preview","unused",
                Map.of("scope","SELECTED","userIds",List.of("user_"+extra)),ADMIN,200,true);
        assertEquals(0,((Number)sameInstant.get("eligibleCount")).intValue());
        assertNull(sameInstant.get("ticket"));
        assertEquals(250_000L,balance(extra));
        time(SOURCE.plusHours(1).plusMinutes(3));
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
        // 같은 격리 자료로 실제 공통 QR prepare/enter와 자동 지급 승인까지 연결한다.
        Path p01=Path.of(System.getenv("PAYDAY_STUDENT_PRE_CREDIT_REVIEW_DIR"));
        Path p02=Path.of(System.getenv("PAYDAY_DEMO_PRE_CREDIT_REVIEW_DIR"));
        Path p03=Path.of(System.getenv("PAYDAY_JUDGE_P03_PRE_CREDIT_REVIEW_DIR"));
        Path p04=Path.of(System.getenv("PAYDAY_JUDGE_P04_PRE_CREDIT_REVIEW_DIR"));
        var dirs=Map.of("P01",p01,"P02",p02,"P03",p03,"P04",p04);
        var digests=new java.util.TreeMap<String,String>();
        for(var item:dirs.entrySet())digests.put(item.getKey(),Files.readString(item.getValue().resolve("catalog.sha256")).strip());
        var manifest=new org.springframework.core.io.ByteArrayResource(JSON.writeValueAsBytes(
                Map.of("format",1,"date",DAY.toString(),"approved",true,"sha256",digests)));
        java.util.function.Function<String,org.springframework.core.io.Resource> resource=persona->
                new org.springframework.core.io.FileSystemResource(dirs.get(persona).resolve("catalog.json"));
        var pack=JudgePreCreditCatalog.read(manifest,resource);
        assertThrows(BusinessException.class,()->pack.choose(SOURCE.minusSeconds(1),0));
        assertTrue(pack.personas(DAY.plusDays(1)).isEmpty());
        assertEquals(List.of("P01","P02","P03","P04"),pack.personas(DAY));
        for(int i=0;i<4;i++)assertEquals(pack.personas(DAY).get(i),pack.choose(SOURCE.plusHours(1),i).persona());
        assertEquals(ErrorCode.SIGNUP_LIMIT_REACHED,assertThrows(BusinessException.class,
                ()->pack.choose(SOURCE.plusHours(1),4)).getErrorCode());
        assertThrows(BusinessException.class,()->JudgePreCreditCatalog.read(
                new org.springframework.core.io.ByteArrayResource(JSON.writeValueAsBytes(Map.of("format",1,"date",DAY.toString(),
                        "approved",true,"sha256",Map.of("P01",digests.get("P01"),"P02",digests.get("P02"))))),resource));
        assertThrows(BusinessException.class,()->JudgePreCreditCatalog.read(manifest,
                persona->new org.springframework.core.io.FileSystemResource(p01.resolve("catalog.json"))));
        doReturn(pack).when(judges).payrollCatalog();

        time(SOURCE.plusHours(1).plusMinutes(4));
        assertNotNull(judges.adminWindow());
        assertEquals(4,judges.adminWindow().maxAccounts());
        var owners=new ArrayList<Long>();
        var judgeSessionTokens=new ArrayList<String>();
        var cases=List.of("P01","P02","P03","P04");
        // 독립 selected-principal-expected.json 및 원천 입금 전 검산. P01은 뒤의 두 거래가 미발생.
        long[] before={250_000L,4_700_000L,300_000L,3_700_000L};
        long[] amounts={3_200_000L,2_800_000L,2_600_000L,2_600_000L};
        long[] after={3_450_000L,7_500_000L,2_900_000L,6_300_000L};
        long[] beforeCounts={36,21,18,21};
        long[] mandatory={2_050_000L,1_000_000L,2_100_000L,1_400_000L};
        long[] surplus={1_150_000L,1_800_000L,500_000L,1_200_000L};
        for(int i=0;i<4;i++){
            String persona=cases.get(i);
            var credential=judges.prepare(null);
            var login=judges.enter(credential.cookie());
            long owner=Long.parseLong(login.user().id().substring(5));
            assertFalse(owners.contains(owner));
            owners.add(owner);
            // DB INSERT 시각만 격리 시계에 맞춘다. 금융 원천은 건드리지 않는다.
            assertEquals(1,jdbc.update("UPDATE users SET created_at=? WHERE id=?",SOURCE.plusHours(1).plusMinutes(4),owner));
            assertEquals(login.user().id(),judges.enter(credential.cookie()).user().id());
            if(i==0){
                // 격리 DB에서만 첫 슬롯의 증빙을 일시 불일치시켜 이후 가입 차단과 기존 복구 보존을 검증한다.
                assertEquals(1,jdbc.update("UPDATE users SET name=? WHERE id=?","심사위원03",owner));
                try {
                    long countBefore=scalar("SELECT count(*) FROM users");
                    assertEquals(ErrorCode.TEMPORARILY_UNAVAILABLE,assertThrows(BusinessException.class,
                            ()->judges.enter(judges.prepare(null).cookie())).getErrorCode());
                    assertEquals(countBefore,scalar("SELECT count(*) FROM users"));
                    assertEquals(login.user().id(),judges.enter(credential.cookie()).user().id());
                } finally {
                    assertEquals(1,jdbc.update("UPDATE users SET name=? WHERE id=?","심사위원01",owner));
                }
                // 기존 P01의 보조계좌 키만 격리 DB에서 일시적으로 바꿔 P05 급여 계좌 혼재를 재현한다.
                String other="SG"+owner+"-P01-B002", mixed="SG"+owner+"-P05-B001";
                assertEquals(1,jdbc.update("UPDATE bank_account SET source_account_key=? WHERE user_id=? AND source_account_key=?",mixed,owner,other));
                try {
                    long countBefore=scalar("SELECT count(*) FROM users");
                    assertEquals(ErrorCode.TEMPORARILY_UNAVAILABLE,assertThrows(BusinessException.class,
                            ()->judges.enter(judges.prepare(null).cookie())).getErrorCode());
                    assertEquals(countBefore,scalar("SELECT count(*) FROM users"));
                    assertEquals(login.user().id(),judges.enter(credential.cookie()).user().id());
                } finally {
                    assertEquals(1,jdbc.update("UPDATE bank_account SET source_account_key=? WHERE user_id=? AND source_account_key=?",other,owner,mixed));
                }
            }
            assertEquals(before[i],scalar("SELECT balance FROM bank_account WHERE user_id=? AND source_account_key=?",
                    owner,"SG"+owner+"-"+persona+"-B001"));
            assertEquals(3L,scalar("SELECT count(*) FROM bank_transaction t JOIN bank_account b ON b.id=t.account_id WHERE b.user_id=? AND t.category='SALARY'",owner));
            assertEquals(beforeCounts[i],scalar("SELECT result_count FROM finance_sync WHERE user_id=? AND scope_key=? AND endpoint_code='BANK-004'",owner,persona+":MOCK_AGGREGATED"));
            // 행사 토큰은 Bearer 전송이 금지되며 실제 브라우저 Cookie 계약을 사용한다.
            judgeTokens.add(login.accessToken());
            judgeSessionTokens.add(login.accessToken());
            setup(owner,i!=3,persona,login.accessToken());
        }
        assertEquals(ErrorCode.SIGNUP_LIMIT_REACHED,assertThrows(BusinessException.class,
                ()->judges.enter(judges.prepare(null).cookie())).getErrorCode());
        time(SOURCE.plusHours(1).plusMinutes(5));
        var ids=owners.stream().map(owner->"user_"+owner).toList();
        var judgesPreview=postData("/internal/admin/payroll/preview","unused",Map.of("scope","SELECTED","userIds",ids),ADMIN,200,true);
        assertEquals(4,((Number)judgesPreview.get("eligibleCount")).intValue(),()->String.valueOf(judgesPreview.get("candidates")));
        var judgeCandidates=(List<?>)judgesPreview.get("candidates");
        for(int i=0;i<4;i++){
            var judgeCandidate=(Map<?,?>)judgeCandidates.get(i);
            assertEquals("JUDGE",judgeCandidate.get("role"));
            assertEquals(cases.get(i),judgeCandidate.get("persona"));
            assertEquals("READY",judgeCandidate.get("status"));
            assertEquals(amounts[i],((Number)judgeCandidate.get("amountKrw")).longValue());
        }
        String judgeTicket=(String)judgesPreview.get("ticket");assertNotNull(judgeTicket);
        long firstJudge=owners.getFirst();
        String firstLogin=jdbc.queryForObject("SELECT login_id FROM users WHERE id=?",String.class,firstJudge);
        String firstRef="SG"+firstJudge+"-demo-payroll-P01-"+DAY;
        var expired=SOURCE.plusHours(1).plusMinutes(5).toInstant(); // 잠금 뒤 DB 시각과 동일한 종료 경계
        assertEquals(ErrorCode.TEMPORARILY_UNAVAILABLE,assertThrows(BusinessException.class,
                ()->deposits.adminDepositJudge(DAY,firstRef,firstJudge,firstLogin,expired)).getErrorCode());
        assertEquals(ErrorCode.TEMPORARILY_UNAVAILABLE,assertThrows(BusinessException.class,
                ()->deposits.adminPreviewJudge(DAY,firstRef,firstJudge,firstLogin,expired)).getErrorCode());
        assertEquals(before[0],balance(firstJudge));
        assertEquals(0L,scalar("SELECT count(*) FROM bank_transaction t JOIN bank_account b ON b.id=t.account_id WHERE b.user_id=? AND t.source_row_key=?",firstJudge,firstRef));
        for(String expected:List.of("PAID","ALREADY_PAID")){
            var batch=postData("/internal/admin/payroll/confirm","unused",Map.of("ticket",judgeTicket),ADMIN,200,true);
            var payments=(List<?>)batch.get("results");
            assertEquals(4,payments.size());
            for(var payment:payments)assertEquals(expected,((Map<?,?>)payment).get("state"));
        }
        for(int i=0;i<4;i++){
            long owner=owners.get(i);String persona=cases.get(i);
            assertEquals(after[i],scalar("SELECT balance FROM bank_account WHERE user_id=? AND source_account_key=?",
                    owner,"SG"+owner+"-"+persona+"-B001"));
            assertEquals(beforeCounts[i]+1,scalar("SELECT result_count FROM finance_sync WHERE user_id=? AND scope_key=? AND endpoint_code='BANK-004'",owner,persona+":MOCK_AGGREGATED"));
            String salaryRef="SG"+owner+"-demo-payroll-"+persona+"-"+DAY;
            var salary=read("/salaries/"+salaryRef+"?includeRecommendation=true",judgeSessionTokens.get(i));
            assertEquals("ELIGIBLE",salary.get("eligibility"));
            assertEquals(amounts[i],((Number)salary.get("selectableMaxKrw")).longValue());
            assertEquals(mandatory[i],((Number)salary.get("requiredReserveKrw")).longValue());
            assertEquals(surplus[i],((Number)salary.get("allocatableSurplusKrw")).longValue());
            assertEquals(1L,scalar("SELECT count(*) FROM bank_transaction t JOIN bank_account b ON b.id=t.account_id WHERE b.user_id=? AND t.source_row_key=?",
                    owner,"SG"+owner+"-demo-payroll-"+persona+"-"+DAY));
            assertEquals(i==3?0L:1L,scalar("SELECT count(*) FROM payday_notification WHERE user_id=?",owner));
        }
        assertEquals(3_450_000L,balance(a));assertEquals(3_450_000L,balance(b));
        System.out.println("JUDGE_PRE_CREDIT_ADMIN_VERIFIED date="+DAY);
        System.out.println("JUDGE_FOUR_DISTINCT_PRE_CREDIT_VERIFIED date="+DAY);
        System.out.println("STUDENT_PRE_CREDIT_ADMIN_VERIFIED date="+DAY);
    }
}
