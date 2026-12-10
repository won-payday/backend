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
        "app.signup.max-attempts-per-minute=240","app.signup.max-in-flight=4", // 최신 #231 prod 기본 후보와 동일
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
    private static final OffsetDateTime SOURCE=DAY.atTime(DAY.equals(LocalDate.of(2026,12,10))?3:6,0).atZone(SignupCatalog.KST).toOffsetDateTime();
    @Autowired JdbcTemplate jdbc;
    @MockitoSpyBean PasswordVerifier passwords;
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
        // 12/10 실제 배포 리소스 경로, 12/09 기존 외부 승인 파일 경로를 각각 통합 검증한다.
        boolean bundled=DAY.equals(LocalDate.of(2026,12,10));
        if(bundled){
            try(var in=new org.springframework.core.io.ClassPathResource(StudentPreCreditCatalog.ROOT+"P01.json").getInputStream()){
                assertArrayEquals(Files.readAllBytes(file),in.readAllBytes());
            }
            assertNotNull(StudentPreCreditCatalog.readBundled().require(SOURCE));
        }
        r.add("app.signup.student-pre-credit-file",()->bundled?"":file.toString());
        r.add("app.signup.student-pre-credit-digest",()->bundled?"":digest);
        r.add("app.signup.student-pre-credit-date",()->bundled?"":DAY.toString());
        String event=UUID.randomUUID().toString(),key=random();
        r.add("app.judge.enabled",()->true);
        r.add("app.judge.access-controls-approved",()->true);
        r.add("app.judge.event",()->event);r.add("app.judge.key",()->key);
        r.add("app.judge.origin",()->ORIGIN);
        r.add("app.judge.starts-at",()->SOURCE.minusMinutes(1).toInstant().toString());
        r.add("app.judge.ends-at",()->SOURCE.plusHours(12).toInstant().toString());
        // P01 반복 발급은 기존 4자리와 별개로 승인된 행사 정원 6명까지 허용한다.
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
        return setup(owner,notify,persona,token,DAY.getDayOfMonth(),3);
    }
    private String setup(long owner,boolean notify,String persona,String token,int payday,int samples)throws Exception{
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
        assertEquals(samples,((Number)recommend.get("sampleCount")).intValue());
        request(put("/api/v1/settings/payroll").contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(
                Map.of("salaryAccountRef",account,"livingAccountRef",account,"employer","모의회사 "+persona,
                        "payday",payday,"notifications",notify,"paydayShiftRule","PREVIOUS_BUSINESS_DAY"))),token,200,false);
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
        time(SOURCE); // 12/10은 정확히 KST 03:00부터 신규 학생 가입을 검증
        // Earlier tests keep their committed synthetic accounts for cross-owner regressions.
        // Their legacy event window must not overlap this independent dated event.
        assertEquals(0L,scalar("""
                SELECT count(*) FROM public.users WHERE login_id ~ '^J9[A-F0-9]{8}$'
                    AND created_at>=? AND created_at<?
                """,SOURCE.minusMinutes(1),SOURCE.plusHours(12)),
                "previous QR fixtures must not occupy the current judge event");
        long a=signup("STUPC"+DAY.toString().substring(8)+"A"),b=signup("STUPC"+DAY.toString().substring(8)+"B");
        assertNotEquals(a,b);
        time(SOURCE.plusHours(1));
        for(long owner:List.of(a,b)) {
            assertEquals(250_000L,balance(owner));
            assertEquals(3L,scalar("SELECT count(*) FROM bank_transaction t JOIN bank_account a ON a.id=t.account_id WHERE a.user_id=? AND t.category='SALARY'",owner));
            assertEquals(36L,scalar("SELECT result_count FROM finance_sync WHERE user_id=? AND scope_key='P01:MOCK_AGGREGATED' AND endpoint_code='BANK-004'",owner));
        }
        String jwtA=setup(a,true),jwtB=setup(b,false);
        time(SOURCE.plusHours(1).plusMinutes(1));
        var page=request(get("/api/v1/internal/admin/users"),ADMIN,200,true);
        assertNotNull(page.get("judgeEvent"));
        assertEquals(0L,((Number)((Map<?,?>)page.get("judgeEvent")).get("registeredAccounts")).longValue(),
                "no prior event account may occupy the new event");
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
                    assertTrue(List.of("MEMBER","STUDENT").contains(row.get("role")),
                            ()->"prior fixture must not be classified as current judge: role="+row.get("role"));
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
        // 동일 당일 모의 입금 전 원천을 보유하지만 등록 시각만 자동 승인 행사 밖인 계정.
        long manual=signup("STUMAN"+DAY.toString().substring(8));
        assertEquals(1,jdbc.update("UPDATE users SET created_at=? WHERE id=?",SOURCE.minusMinutes(2),manual));
        time(SOURCE.plusHours(1).plusMinutes(1).plusSeconds(1));
        String manualToken=setup(manual,false);
        time(SOURCE.plusHours(1).plusMinutes(1).plusSeconds(2));
        var manualRowPage=request(get("/api/v1/internal/admin/users").param("cursor","user_"+(manual-1))
                .param("size","1"),ADMIN,200,true);
        var manualRow=(Map<?,?>)((List<?>)manualRowPage.get("users")).getFirst();
        assertEquals("user_"+manual,manualRow.get("userId"));
        assertEquals("CHECK_REQUIRED",manualRow.get("payrollStatus"));
        assertEquals(3_200_000L,((Number)manualRow.get("amountKrw")).longValue());
        var manualAll=postData("/internal/admin/payroll/preview","unused",Map.of("scope","ALL","userIds",List.of()),ADMIN,200,true);
        assertTrue(((List<?>)manualAll.get("candidates")).stream().noneMatch(x->("user_"+manual).equals(((Map<?,?>)x).get("userId"))));
        var manualPreview=postData("/internal/admin/payroll/preview","unused",Map.of("scope","SELECTED","userIds",List.of("user_"+manual)),ADMIN,200,true);
        assertEquals(1,((Number)manualPreview.get("eligibleCount")).intValue());
        String manualTicket=(String)manualPreview.get("ticket");assertNotNull(manualTicket);
        assertEquals(250_000L,balance(manual));
        for(String expected:List.of("PAID","ALREADY_PAID")){
            var manualPaid=postData("/internal/admin/payroll/confirm","unused",Map.of("ticket",manualTicket),ADMIN,200,true);
            assertEquals(expected,((Map<?,?>)((List<?>)manualPaid.get("results")).getFirst()).get("state"));
            assertEquals(3_450_000L,balance(manual));
        }
        assertEquals(1L,scalar("SELECT count(*) FROM bank_transaction t JOIN bank_account ba ON ba.id=t.account_id WHERE ba.user_id=? AND t.source_row_key=?",manual,ref(manual)));
        assertEquals(0L,scalar("SELECT count(*) FROM payday_notification WHERE user_id=?",manual));
        var paidRowPage=request(get("/api/v1/internal/admin/users").param("cursor","user_"+(manual-1))
                .param("size","1"),ADMIN,200,true);
        var paidRow=(Map<?,?>)((List<?>)paidRowPage.get("users")).getFirst();
        assertEquals("user_"+manual,paidRow.get("userId"));
        assertEquals("PAID_RECORDED",paidRow.get("payrollStatus"));
        var manualSalary=read("/salaries/"+ref(manual)+"?includeRecommendation=true",manualToken);
        assertEquals("ELIGIBLE",manualSalary.get("eligibility"));
        assertEquals(3_200_000L,((Number)manualSalary.get("selectableMaxKrw")).longValue());
        assertEquals(2_050_000L,((Number)manualSalary.get("requiredReserveKrw")).longValue());
        assertEquals(1_150_000L,((Number)manualSalary.get("allocatableSurplusKrw")).longValue());
        System.out.println("ADMIN_MANUAL_MOCK_PAYROLL_VERIFIED date="+DAY);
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
        assertThrows(BusinessException.class,()->pack.chooseP01(SOURCE.minusSeconds(1)));
        assertTrue(pack.personas(DAY.plusDays(1)).isEmpty());
        assertEquals(List.of("P01","P02","P03","P04"),pack.personas(DAY));
        for(int i=0;i<6;i++)assertEquals("P01",pack.chooseP01(SOURCE.plusHours(1)).persona());
        assertThrows(BusinessException.class,()->pack.chooseP01(SOURCE.plusDays(1)));
        assertThrows(BusinessException.class,()->JudgePreCreditCatalog.read(
                new org.springframework.core.io.ByteArrayResource(JSON.writeValueAsBytes(Map.of("format",1,"date",DAY.toString(),
                        "approved",true,"sha256",Map.of("P01",digests.get("P01"),"P02",digests.get("P02"))))),resource));
        assertThrows(BusinessException.class,()->JudgePreCreditCatalog.read(manifest,
                persona->new org.springframework.core.io.FileSystemResource(p01.resolve("catalog.json"))));
        doReturn(pack).when(judges).payrollCatalog();

        time(SOURCE.plusHours(1).plusMinutes(4));
        assertNotNull(judges.adminWindow());
        assertEquals(6,judges.adminWindow().maxAccounts());
        var owners=new ArrayList<Long>();
        var judgeSessionTokens=new ArrayList<String>();
        var cases=java.util.Collections.nCopies(6,"P01");
        // 기존 독립 P01 selected-principal-expected.json 및 입금 전 검산값. 모두 다른 고객 원천이다.
        long[] before={250_000L,250_000L,250_000L,250_000L,250_000L,250_000L};
        long[] amounts={3_200_000L,3_200_000L,3_200_000L,3_200_000L,3_200_000L,3_200_000L};
        long[] after={3_450_000L,3_450_000L,3_450_000L,3_450_000L,3_450_000L,3_450_000L};
        long[] beforeCounts={36,36,36,36,36,36};
        long[] mandatory={2_050_000L,2_050_000L,2_050_000L,2_050_000L,2_050_000L,2_050_000L};
        long[] surplus={1_150_000L,1_150_000L,1_150_000L,1_150_000L,1_150_000L,1_150_000L};
        for(int i=0;i<cases.size();i++){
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
            setup(owner,i!=5,persona,login.accessToken());
        }
        assertEquals(ErrorCode.SIGNUP_LIMIT_REACHED,assertThrows(BusinessException.class,
                ()->judges.enter(judges.prepare(null).cookie())).getErrorCode());
        time(SOURCE.plusHours(1).plusMinutes(5));
        var ids=owners.stream().map(owner->"user_"+owner).toList();
        var judgesPreview=postData("/internal/admin/payroll/preview","unused",Map.of("scope","SELECTED","userIds",ids),ADMIN,200,true);
        assertEquals(6,((Number)judgesPreview.get("eligibleCount")).intValue(),()->String.valueOf(judgesPreview.get("candidates")));
        var judgeCandidates=(List<?>)judgesPreview.get("candidates");
        for(int i=0;i<cases.size();i++){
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
        // 한 명만 먼저 지급하고 나머지 다섯 고객의 잔액·당일 입금이 바뀌지 않았는지 확인한다.
        var oneJudge=postData("/internal/admin/payroll/preview","unused",Map.of("scope","SELECTED","userIds",List.of(ids.getFirst())),ADMIN,200,true);
        assertEquals(1,((Number)oneJudge.get("eligibleCount")).intValue());
        var onePaid=postData("/internal/admin/payroll/confirm","unused",Map.of("ticket",oneJudge.get("ticket")),ADMIN,200,true);
        assertEquals("PAID",((Map<?,?>)((List<?>)onePaid.get("results")).getFirst()).get("state"));
        assertEquals(after[0],balance(firstJudge));
        for(long other:owners.subList(1,owners.size())){
            assertEquals(before[0],balance(other));
            assertEquals(0L,scalar("SELECT count(*) FROM bank_transaction t JOIN bank_account b ON b.id=t.account_id WHERE b.user_id=? AND t.source_row_key=?",other,ref(other)));
        }
        // 전체 선택은 이미 지급된 고객을 제외하고 미지급 고객만 승인한다.
        var remainingPreview=postData("/internal/admin/payroll/preview","unused",Map.of("scope","SELECTED","userIds",ids),ADMIN,200,true);
        assertEquals(5,((Number)remainingPreview.get("eligibleCount")).intValue());
        String remainingTicket=(String)remainingPreview.get("ticket");
        assertNotNull(remainingTicket);
        for(String expected:List.of("PAID","ALREADY_PAID")){
            var batch=postData("/internal/admin/payroll/confirm","unused",Map.of("ticket",remainingTicket),ADMIN,200,true);
            var payments=(List<?>)batch.get("results");
            assertEquals(5,payments.size());
            for(var payment:payments)assertEquals(expected,((Map<?,?>)payment).get("state"));
        }
        for(int i=0;i<cases.size();i++){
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
            assertEquals(i==5?0L:1L,scalar("SELECT count(*) FROM payday_notification WHERE user_id=?",owner));
        }
        assertEquals(3_450_000L,balance(a));assertEquals(3_450_000L,balance(b));
        System.out.println("JUDGE_PRE_CREDIT_ADMIN_VERIFIED date="+DAY);
        System.out.println("JUDGE_SIX_P01_PRE_CREDIT_VERIFIED date="+DAY);
        // 학생 자동 진입의 모든 BCrypt 호출에서 실제 트랜잭션이 없음을 검증한다.
        org.mockito.Mockito.doAnswer(invocation -> {
            assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
            return invocation.callRealMethod();
        }).when(passwords).encodeForSignup(org.mockito.ArgumentMatchers.anyString());
        org.mockito.Mockito.doAnswer(invocation -> {
            assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
            return invocation.callRealMethod();
        }).when(passwords).matches(org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.nullable(String.class));
        var automaticOwners=verifyAutomaticStudentEntry();
        var burstOwners=verifyStudentEntryBurst();
        if(DAY.equals(LocalDate.of(2026,12,10))){
            // 기존 80명 ALL 실제 지급과 별개인 미지급 100명을 실제 SELECTED/confirm으로 검증.
            var selectedOwners=new ArrayList<Long>(batchOwners.subList(82,100));
            selectedOwners.addAll(automaticOwners);
            selectedOwners.addAll(burstOwners);
            // 자동 가입 INSERT의 PostgreSQL wall clock도 기존 signup/judge fixture와
            // 동일하게 격리 행사 시각에 맞춘다. 실제 발급 ID·계좌·금융 원장은 변경하지 않는다.
            for(long owner:selectedOwners.subList(18,100))
                assertEquals(1,jdbc.update("UPDATE users SET created_at=? WHERE id=?",SOURCE.plusHours(1).plusMinutes(5),owner));
            verify100SelectedPayments(selectedOwners);
        }
        if(DAY.equals(LocalDate.of(2026,12,10)))verifyGeneratedMockPayroll();
        System.out.println("STUDENT_PRE_CREDIT_ADMIN_VERIFIED date="+DAY);
    }

    /** 표준 rolling P01에는 어제 급여가 이미 존재한다. 그 원장을 그대로 두고 별도 시연 급여를 생성한다. */
    private void verifyGeneratedMockPayroll()throws Exception {
        time(SOURCE.plusHours(3));
        var normal=provisioner.createSelected(new com.won.payday.member.dto.SignupInput("MOCKPAY10","synthetic-test-only","일반 모의 검증"),
                passwords.encodeForSignup("synthetic-test-only"),catalog.requireSelection(SOURCE.plusHours(3)),"P01",350).owner();
        String token=setup(normal,true,"P01",loginToken(normal),9,4);
        long before=balance(normal);
        long oldSalaryCount=scalar("""
                SELECT count(*) FROM bank_transaction t JOIN bank_account b ON b.id=t.account_id
                WHERE b.user_id=? AND t.category='SALARY'
                """,normal);
        assertEquals(4L,oldSalaryCount);
        time(SOURCE.plusHours(3).plusSeconds(5));
        var rowPage=request(get("/api/v1/internal/admin/users").param("cursor","user_"+(normal-1)).param("size","1"),ADMIN,200,true);
        var row=(Map<?,?>)((List<?>)rowPage.get("users")).getFirst();
        assertEquals("user_"+normal,row.get("userId"));
        assertEquals("CHECK_REQUIRED",row.get("payrollStatus"));
        assertEquals(3_200_000L,((Number)row.get("amountKrw")).longValue());
        var preview=postData("/internal/admin/payroll/preview","unused",Map.of("scope","SELECTED","userIds",List.of("user_"+normal)),ADMIN,200,true);
        assertEquals(1,((Number)preview.get("eligibleCount")).intValue(),()->"generated preview "+((Map<?,?>)((List<?>)preview.get("candidates")).getFirst()).get("reason"));
        String ticket=(String)preview.get("ticket");assertNotNull(ticket);
        String salaryRef=null;
        for(String expected:List.of("PAID","ALREADY_PAID")){
            var paid=postData("/internal/admin/payroll/confirm","unused",Map.of("ticket",ticket),ADMIN,200,true);
            var payment=(Map<?,?>)((List<?>)paid.get("results")).getFirst();
            assertEquals(expected,payment.get("state"),()->"generated confirm "+payment.get("reason"));
            salaryRef=(String)payment.get("salaryId");
            assertEquals(before+3_200_000L,balance(normal));
        }
        assertTrue(com.won.payday.payday.service.GeneratedMockPayroll.isReference(salaryRef));
        assertEquals(1L,scalar("SELECT count(*) FROM bank_transaction t JOIN bank_account b ON b.id=t.account_id WHERE b.user_id=? AND t.raw_trans_class=?",normal,
                com.won.payday.payday.service.GeneratedMockPayroll.MARKER));
        assertEquals(5L,scalar("SELECT count(*) FROM bank_transaction t JOIN bank_account b ON b.id=t.account_id WHERE b.user_id=? AND t.category='SALARY'",normal));
        assertEquals(1L,scalar("SELECT count(*) FROM payday_notification WHERE user_id=?",normal));
        var paidPage=request(get("/api/v1/internal/admin/users").param("cursor","user_"+(normal-1)).param("size","1"),ADMIN,200,true);
        assertEquals("PAID_RECORDED",((Map<?,?>)((List<?>)paidPage.get("users")).getFirst()).get("payrollStatus"));
        assertEquals(salaryRef,read("/dashboard",token).get("currentSalaryId"));
        var salary=read("/salaries/"+salaryRef+"?includeRecommendation=true",token);
        assertEquals("ELIGIBLE",salary.get("eligibility"));
        assertEquals(3_200_000L,((Number)salary.get("selectableMaxKrw")).longValue());
        assertEquals(9L,scalar("SELECT payday_day_of_month FROM payday_setting WHERE user_id=?",normal));
        var duplicate=postData("/internal/admin/payroll/preview","unused",Map.of("scope","SELECTED","userIds",List.of("user_"+normal)),ADMIN,200,true);
        assertEquals(0,((Number)duplicate.get("eligibleCount")).intValue());
        assertNull(duplicate.get("ticket"));
        System.out.println("ADMIN_GENERATED_MOCK_PAYROLL_VERIFIED date="+DAY);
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

    private List<Long> verifyAutomaticStudentEntry() throws Exception {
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
        return List.of(owner,Long.parseLong(secondId.substring(5)));
    }

    private record BurstResult(int status,long nanos,String userId,int attempts,int http429,int http503,int firstEnterStatus) {}

    private static final int BURST_ATTEMPTS=24;
    private static final long BURST_BUDGET_NANOS=java.util.concurrent.TimeUnit.SECONDS.toNanos(90);

    private String responseErrorCode(org.springframework.mock.web.MockHttpServletResponse response) {
        try {
            // UTF-8 byte decoding does not throw the checked UnsupportedEncodingException of MockHttpServletResponse.
            var data=JSON.readValue(new String(response.getContentAsByteArray(),java.nio.charset.StandardCharsets.UTF_8),Map.class);
            if(data.get("error") instanceof Map<?,?> e && e.get("code") instanceof String code
                    && java.util.Arrays.stream(ErrorCode.values()).anyMatch(value->value.getCode().equals(code)))return code;
        } catch(RuntimeException invalid) { /* 응답 원문과 예외 내용은 출력하지 않는다. */ }
        return "UNKNOWN";
    }

    private boolean retryable(org.springframework.mock.web.MockHttpServletResponse response,boolean entry) {
        if(response.getStatus()==503)return entry;
        return response.getStatus()==429&&"SIGNUP_RATE_LIMIT".equals(responseErrorCode(response));
    }

    private void logTerminalRejection(String phase,org.springframework.mock.web.MockHttpServletResponse response) {
        System.out.printf("STUDENT_ENTRY_REJECTED date=%s phase=%s status=%d code=%s%n",
                DAY,phase,response.getStatus(),responseErrorCode(response));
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
            if(!retryable(res,false)||!pauseBurst(attempt,begin)){
                logTerminalRejection("prepare",res);
                return new BurstResult(status,System.nanoTime()-begin,null,requests,limited,unavailable,0);
            }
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
            if(!retryable(res,true)||!pauseBurst(attempt,begin)){
                logTerminalRejection("enter",res);
                return new BurstResult(status,System.nanoTime()-begin,null,requests,limited,unavailable,firstEnter);
            }
        }
        throw new AssertionError("student retry loop exhausted");
    }

    private long sharedSignupCount() {
        return scalar("SELECT count(DISTINCT user_id) FROM public.bank_account WHERE source_account_key ~ '^SG[0-9]+-'");
    }

    /** 격리 단일 WAS 실제 MockMvc+PostgreSQL. 12/09 30명, 12/10 80명 동시 시작. */
    private List<Long> verifyStudentEntryBurst() throws Exception {
        final int count=DAY.equals(LocalDate.of(2026,12,10))?80:30;
        long before=scalar("SELECT count(*) FROM users WHERE login_id LIKE 'STU%'");
        long sharedBefore=sharedSignupCount();
        int sharedLimit=catalog.maxAccounts();
        System.out.printf("STUDENT_ENTRY_CAPACITY date=%s before=%d limit=%d clients=%d%n",
                DAY,sharedBefore,sharedLimit,count);
        assertEquals(350,sharedLimit,"production-equivalent shared signup limit");
        assertTrue(sharedBefore+count<=sharedLimit,"isolated fixture leaves too little shared signup capacity for this burst");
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
                "STUDENT_ENTRY_BURST date=%s clients=%d maxInFlight=4 perMinute=240 http200=%d final429=%d final503=%d other=%d firstEnter429=%d firstEnter503=%d totalRequests=%d total429=%d total503=%d p95ms=%d successP95ms=%d finalRate503=%.2f%% requestRate503=%.2f%%%n",
                DAY,count,ok,throttled,unavailable,count-ok-throttled-unavailable,first429,first503,totalRequests,total429,total503,p95ms,successP95ms,unavailable*100.0/count,total503*100.0/totalRequests);
        var owners=new java.util.HashSet<String>();
        for(var result:results)if(result.status()==200){
            assertNotNull(result.userId());assertTrue(owners.add(result.userId()));
            assertEquals(250_000L,balance(Long.parseLong(result.userId().substring(5))));
        }
        assertEquals(before+ok,scalar("SELECT count(*) FROM users WHERE login_id LIKE 'STU%'"));
        assertEquals(sharedBefore+ok,sharedSignupCount(),"only successfully created owners consume shared signup capacity");
        assertEquals(count,ok,"all concurrent students must finish with a unique valid session within bounded retries");
        return owners.stream().map(id->Long.parseLong(id.substring(5))).sorted().toList();
    }

    private void verify100SelectedPayments(List<Long> owners) throws Exception {
        assertEquals(100,owners.size());
        assertEquals(100,new java.util.HashSet<>(owners).size());
        for(long owner:owners){
            assertEquals(250_000L,balance(owner));
            setup(owner,false);
        }
        time(SOURCE.plusHours(1).plusMinutes(6));
        var ids=owners.stream().map(owner->"user_"+owner).toList();
        long previewStart=System.nanoTime();
        var preview=postData("/internal/admin/payroll/preview","unused",
                Map.of("scope","SELECTED","userIds",ids),ADMIN,200,true);
        long previewMs=java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-previewStart);
        assertEquals(100,((List<?>)preview.get("candidates")).size());
        assertEquals(100,((Number)preview.get("eligibleCount")).intValue());
        String ticket100=(String)preview.get("ticket");
        assertNotNull(ticket100);
        long confirmStart=System.nanoTime();
        var paid=postData("/internal/admin/payroll/confirm","unused",Map.of("ticket",ticket100),ADMIN,200,true);
        long confirmMs=java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-confirmStart);
        var paidIds=new java.util.HashSet<String>();
        var results=(List<?>)paid.get("results");
        assertEquals(100,results.size());
        for(var item:results){
            var payment=(Map<?,?>)item;
            assertEquals("PAID",payment.get("state"));
            assertTrue(paidIds.add((String)payment.get("userId")));
        }
        assertEquals(new java.util.HashSet<>(ids),paidIds);
        var replay=postData("/internal/admin/payroll/confirm","unused",Map.of("ticket",ticket100),ADMIN,200,true);
        assertEquals(100,((List<?>)replay.get("results")).size());
        for(var item:(List<?>)replay.get("results"))assertEquals("ALREADY_PAID",((Map<?,?>)item).get("state"));
        for(long owner:owners){
            assertEquals(3_450_000L,balance(owner));
            assertEquals(1L,scalar("SELECT count(*) FROM bank_transaction t JOIN bank_account ba ON ba.id=t.account_id WHERE ba.user_id=? AND t.source_row_key=?",owner,ref(owner)));
        }
        System.out.printf("ADMIN_PAYROLL_SELECTED_100_VERIFIED date=%s clients=100 previewMs=%d confirmMs=%d%n",DAY,previewMs,confirmMs);
    }
}
