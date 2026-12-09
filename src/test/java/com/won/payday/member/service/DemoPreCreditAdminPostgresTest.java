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

/** CI 격리 DB에만 여섯 계정을 만들고 네 고객의 실제 HTTP 지급/재시도·동의·금융 격리를 검증한다. */
@SpringBootTest(properties={
        "spring.jpa.hibernate.ddl-auto=validate","spring.sql.init.mode=never","spring.ai.model.chat=none",
        "app.signup.enabled=false","app.signup.rolling-enabled=false","app.push.enabled=false",
        "app.push.in-app-enabled=false","app.payday.demo-deposit.enabled=true",
        "app.mydata.mock.enabled=true","app.mydata.mock.terms-version=demo-v1",
        "app.mydata.mock.consent-validity-seconds=86400","app.mydata.mock.terms-contract-enabled=false",
        "payday.execution.recovery-delay=PT1H"
})
@Import(DemoReviewClock.Config.class)
@ActiveProfiles("local")
@EnabledIfEnvironmentVariable(named="PAYDAY_DEMO_PRE_CREDIT_TEST",matches="true")
class DemoPreCreditAdminPostgresTest {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private static final String ADMIN=random(),SIGN=random(),JWT=random();
    private static final String ORIGIN="https://admin.example.invalid";
    private static final LocalDate DAY=LocalDate.parse(System.getenv().getOrDefault("PAYDAY_PRE_CREDIT_BATCH_DATE","2026-12-09"));
    private static final OffsetDateTime SOURCE=DAY.atTime(6,0).atZone(SignupCatalog.KST).toOffsetDateTime();
    private static final String BATCH="PCR"+DAY.toString().substring(8);
    private static final List<String> PERSONAS=List.of("P02","P02","P02","P02","P02","P02");
    private static List<Long> owners;
    private static List<Map<String,Object>> originals;
    private static DemoAccountBatch.Plan plan;
    @MockitoSpyBean JdbcTemplate jdbc;
    @Autowired JwtTokenService tokens;
    @Autowired WebApplicationContext context;
    @Autowired AuditingHandler auditing;
    @Autowired DateTimeProvider auditClock;
    @Autowired DemoReviewClock clock;
    private MockMvc mvc;

    private static String random(){byte[] bytes=new byte[32];new SecureRandom().nextBytes(bytes);return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);}

    @DynamicPropertySource
    static synchronized void setupDatabase(DynamicPropertyRegistry r) throws Exception {
        String url=ReviewDatabase.url(),user=System.getenv("PAYDAY_JPA_TEST_DB_USERNAME"),password=System.getenv("PAYDAY_JPA_TEST_DB_PASSWORD");
        assertNotNull(user);assertNotNull(password);
        if(owners==null) {
            var ds=new DriverManagerDataSource(url,user,password);
            var raw=new JdbcTemplate(ds);
            assertEquals("payday_seed_review",raw.queryForObject("SELECT current_database()",String.class));
            originals=raw.queryForList("SELECT id,balance,withdrawable_amount,balance_as_of FROM bank_account ORDER BY id");
            Path dir=Path.of(System.getenv("PAYDAY_DEMO_PRE_CREDIT_REVIEW_DIR"));
            Path file=dir.resolve("catalog.json");
            String digest=Files.readString(dir.resolve("catalog.sha256")).strip();
            assertThrows(BusinessException.class,()->DemoPreCreditCatalog.read(file,"0".repeat(64),DAY));
            assertThrows(BusinessException.class,()->DemoPreCreditCatalog.read(file,digest,DAY.plusDays(1)));
            var approved=DemoPreCreditCatalog.read(file,digest,DAY);
            plan=new DemoAccountBatch.Plan("payday_seed_review",DAY,BATCH,PERSONAS,100);
            try(var cli=DemoAccountCli.open(ds)) {
                var jdbc=cli.getBean(JdbcTemplate.class);
                var replay=new MockSourceReplay(cli.getBean(FinanceSyncRepository.class),jdbc);
                var policy=new MockMydataPolicy(true,"demo-v1",86400,jdbc);
                var provisioner=new SignupProvisioner(jdbc,replay,policy) {
                    @Override OffsetDateTime databaseNow(){return SOURCE.plusMinutes(1);}
                };
                var manager=cli.getBean(JpaTransactionManager.class);
                var batch=new DemoAccountBatch(jdbc,provisioner,RollingSignupPack.disabled(),new PasswordVerifier(),manager);
                long before=raw.queryForObject("SELECT count(*) FROM users",Long.class);
                var mixed=new DemoAccountBatch.Plan(plan.database(),DAY,"MIXED",List.of("P01","P02","P02","P02","P02","P02"),100);
                assertThrows(BusinessException.class,()->batch.prepare(mixed,approved));
                assertEquals(before,raw.queryForObject("SELECT count(*) FROM users",Long.class));
                // 마지막 슬롯 실패에도 새 사용자, 거래 및 새 합성 약정 전부 롤백.
                var failLast=new SignupProvisioner(jdbc,replay,policy) {
                    private int calls;
                    @Override OffsetDateTime databaseNow(){return SOURCE.plusMinutes(1);}
                    @Override public Created createSelected(com.won.payday.member.dto.SignupInput input,String hash,
                            SignupCatalog.Selection selection,String persona,int limit){
                        var created=super.createSelected(input,hash,selection,persona,limit);
                        if(++calls==6)throw new IllegalStateException("synthetic failure");
                        return created;
                    }
                };
                long terms=raw.queryForObject("SELECT count(*) FROM product_terms",Long.class);
                long accounts=raw.queryForObject("SELECT count(*) FROM bank_account",Long.class);
                var failurePlan=new DemoAccountBatch.Plan(plan.database(),DAY,"FAILB",PERSONAS,100);
                assertThrows(IllegalStateException.class,()->new DemoAccountBatch(jdbc,failLast,RollingSignupPack.disabled(),
                        new PasswordVerifier(),manager).prepare(failurePlan,approved));
                assertEquals(before,raw.queryForObject("SELECT count(*) FROM users",Long.class));
                assertEquals(terms,raw.queryForObject("SELECT count(*) FROM product_terms",Long.class));
                assertEquals(accounts,raw.queryForObject("SELECT count(*) FROM bank_account",Long.class));
                assertEquals(6,batch.prepare(plan,approved));
                assertEquals(before+6,raw.queryForObject("SELECT count(*) FROM users",Long.class));
                assertEquals(ErrorCode.LOGIN_ID_UNAVAILABLE,assertThrows(BusinessException.class,
                        ()->batch.prepare(plan,approved)).getErrorCode());
            }
            owners=java.util.stream.IntStream.rangeClosed(1,6)
                    .mapToObj(slot->raw.queryForObject("SELECT id FROM users WHERE login_id=?",Long.class,plan.loginId(slot))).toList();
        }
        String targets=java.util.stream.IntStream.range(0,6).mapToObj(i->owners.get(i)+":"+plan.loginId(i+1)+":"
                +(i<4?"JUDGE":i==4?"PRESENTER":"RESERVE")+":P02").collect(java.util.stream.Collectors.joining(","));
        r.add("spring.datasource.url",()->url);r.add("spring.datasource.username",()->user);r.add("spring.datasource.password",()->password);
        r.add("app.jwt.secret",()->JWT);r.add("app.admin.enabled",()->true);r.add("app.admin.access-controls-approved",()->true);
        r.add("app.admin.token",()->ADMIN);r.add("app.admin.ticket-key",()->SIGN);r.add("app.admin.origin",()->ORIGIN);
        r.add("app.admin.starts-at",()->SOURCE.minusMinutes(1).toInstant().toString());
        r.add("app.admin.ends-at",()->SOURCE.plusHours(12).toInstant().toString());r.add("app.admin.targets",()->targets);
    }

    @AfterEach void restore(){auditing.setDateTimeProvider(auditClock);}

    private void time(OffsetDateTime at){
        clock.set(at.toInstant());
        auditing.setDateTimeProvider(()->Optional.of(at));
        doReturn(at).when(jdbc).queryForObject(eq("SELECT clock_timestamp()"),org.mockito.ArgumentMatchers.<RowMapper<OffsetDateTime>>any());
    }
    private long scalar(String sql,Object... args){return jdbc.queryForObject(sql,Long.class,args);}
    private String account(long owner){return "SG"+owner+"-P02-B001";}
    private long balance(long owner){return scalar("SELECT balance FROM bank_account WHERE user_id=? AND source_account_key=?",owner,account(owner));}
    private String ref(long owner){return "SG"+owner+"-demo-payroll-P02-"+DAY;}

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
                Map.of("salaryAccountRef",account(owner),"livingAccountRef",account(owner),"employer","모의회사 P02",
                        "payday",DAY.getDayOfMonth(),"notifications",notify,"paydayShiftRule","PREVIOUS_BUSINESS_DAY"))),token,200,false);
        postData("/onboarding/complete","pc-complete",Map.of(),token,200,false);
        assertNull(read("/dashboard",token).get("currentSalaryId"));
        return token;
    }

    @Test void fourJudgesIndependentDepositsConsentAndReplay()throws Exception{
        assertEquals(6,owners.stream().distinct().count());
        mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        time(SOURCE.plusHours(1));
        var jwt=new ArrayList<String>();
        for(int i=0;i<6;i++){
            long owner=owners.get(i);
            assertEquals(4_700_000L,balance(owner));
            assertEquals(3L,scalar("""
                    SELECT count(*) FROM bank_transaction t JOIN bank_account a ON a.id=t.account_id
                    WHERE a.user_id=? AND t.category='SALARY'
                    """,owner));
            assertEquals(21L,scalar("SELECT result_count FROM finance_sync WHERE user_id=? AND scope_key='P02:MOCK_AGGREGATED' AND endpoint_code='BANK-004'",owner));
            if(i<4)jwt.add(setup(owner,i!=3));
        }
        time(SOURCE.plusHours(1).plusMinutes(1));
        // 기존 승인 6명은 모두 포함하고, 추가 모의 계정은 읽기 전용이다.
        var listed=new java.util.LinkedHashSet<String>();
        var approvedIds=owners.stream().map(id->"user_"+id).collect(java.util.stream.Collectors.toSet());
        var approvedListed=new java.util.HashSet<String>();
        String cursor=null;
        long registered=scalar("SELECT count(*) FROM users");
        int pages=0;
        long previous=0;
        do {
            assertTrue(++pages<=registered+1,"cursor must terminate");
            var query=get("/api/v1/internal/admin/users").param("size","2");
            if(cursor!=null)query.param("cursor",cursor);
            var data=request(query,ADMIN,200,true);
            assertEquals(registered,((Number)data.get("registeredUsers")).longValue());
            assertEquals(false,data.get("presenceEnabled"));
            assertNull(data.get("onlineUsers"));
            var rows=(List<?>)data.get("users");
            assertTrue(rows.size()<=2);
            for(Object item:rows) {
                var row=(Map<?,?>)item;
                assertEquals(true,row.get("accountActive"));
                assertEquals("UNKNOWN",row.get("presence"));
                assertNull(row.get("lastSeenAt"));
                String id=(String)row.get("userId");
                long owner=Long.parseLong(id.substring(5));
                assertTrue(owner>previous);
                previous=owner;
                assertTrue(listed.add(id));
                if(approvedIds.contains(id)){
                    approvedListed.add(id);
                    int slot=owners.indexOf(owner);
                    assertEquals(slot<4?"JUDGE":slot==4?"PRESENTER":"RESERVE",row.get("role"));
                    assertEquals("P02",row.get("persona"));
                }else{
                    assertTrue(List.of("MEMBER","STUDENT").contains(row.get("role")));
                    assertEquals("NO_APPROVED_SOURCE",row.get("payrollStatus"));
                    assertNull(row.get("amountKrw"));
                    assertEquals("NOT_APPLICABLE",row.get("notificationStatus"));
                    assertTrue(scalar("""
                            SELECT count(*) FROM bank_account b WHERE b.user_id=?
                              AND b.institution_code='0010001' AND b.source_account_key ~ '(P0[1-5])-B001$'
                            """,owner)>0,"extra row requires synthetic source evidence");
                }
            }
            cursor=(String)data.get("nextCursor");
            if(cursor!=null){
                assertEquals(2,rows.size());
                assertEquals("user_"+previous,cursor);
            }
        }while(cursor!=null);
        assertEquals(approvedIds,approvedListed);
        var preview=postData("/internal/admin/payroll/preview","unused",Map.of("scope","ALL","userIds",List.of()),ADMIN,200,true);
        assertEquals(4,((Number)preview.get("eligibleCount")).intValue());
        assertEquals(6,((List<?>)preview.get("candidates")).size());
        for(long owner:owners)assertEquals(4_700_000L,balance(owner));
        String ticket=(String)preview.get("ticket");assertNotNull(ticket);
        var paid=postData("/internal/admin/payroll/confirm","unused",Map.of("ticket",ticket),ADMIN,200,true);
        var results=(List<?>)paid.get("results");assertEquals(4,results.size());
        assertTrue(results.stream().allMatch(x->"PAID".equals(((Map<?,?>)x).get("state"))));
        assertEquals(4,results.stream().map(x->((Map<?,?>)x).get("salaryId")).distinct().count());
        for(int i=0;i<6;i++){
            long owner=owners.get(i);
            assertEquals(i<4?7_500_000L:4_700_000L,balance(owner));
            assertEquals(i<4?22L:21L,scalar("SELECT result_count FROM finance_sync WHERE user_id=? AND scope_key='P02:MOCK_AGGREGATED' AND endpoint_code='BANK-004'",owner));
            assertEquals(i<4?1L:0L,scalar("""
                    SELECT count(*) FROM bank_transaction t JOIN bank_account a ON a.id=t.account_id
                    WHERE a.user_id=? AND t.source_row_key=?
                    """,owner,ref(owner)));
            assertEquals(i<3?1L:0L,scalar("SELECT count(*) FROM payday_notification WHERE user_id=?",owner));
            if(i<4){
                var home=read("/dashboard",jwt.get(i));assertEquals(ref(owner),home.get("currentSalaryId"));
                var salary=read("/salaries/"+ref(owner)+"?includeRecommendation=true",jwt.get(i));
                assertEquals("ELIGIBLE",salary.get("eligibility"));
                assertEquals(2_800_000L,((Number)salary.get("selectableMaxKrw")).longValue());
                assertEquals(1_000_000L,((Number)salary.get("requiredReserveKrw")).longValue());
                assertEquals(1_800_000L,((Number)salary.get("allocatableSurplusKrw")).longValue());
            }
        }
        var again=postData("/internal/admin/payroll/confirm","unused",Map.of("ticket",ticket),ADMIN,200,true);
        assertTrue(((List<?>)again.get("results")).stream().allMatch(x->"ALREADY_PAID".equals(((Map<?,?>)x).get("state"))));
        assertEquals(4L,scalar("SELECT count(*) FROM payroll_event_receipt WHERE salary_ref IN (?,?,?,?)",
                ref(owners.get(0)),ref(owners.get(1)),ref(owners.get(2)),ref(owners.get(3))));
        assertEquals(originals,jdbc.queryForList("""
                SELECT id,balance,withdrawable_amount,balance_as_of FROM bank_account
                WHERE user_id NOT IN (?,?,?,?,?,?) ORDER BY id
                """,owners.toArray()));
        // XML의 실제 테스트 출력에 남겨 날짜가 다른 stale 결과로 게이트를 통과하지 못하게 한다.
        System.out.println("PRE_CREDIT_ADMIN_VERIFIED date="+DAY);
    }
}
