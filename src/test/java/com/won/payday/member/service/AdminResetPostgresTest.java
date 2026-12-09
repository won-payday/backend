package com.won.payday.member.service;

import com.won.payday.admin.dto.AdminDtos.PreviewInput;
import com.won.payday.admin.dto.AdminDtos.Scope;
import com.won.payday.admin.dto.AdminResetDtos.ConfirmInput;
import com.won.payday.admin.service.AdminResetService;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.security.JwtTokenService;
import com.won.payday.global.security.PasswordVerifier;
import com.won.payday.member.dto.SignupInput;
import com.won.payday.support.DemoReviewClock;
import com.won.payday.support.ReviewDatabase;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;

/** 실제 DB 초기화는 절대 실행하지 않고 별도 CI PostgreSQL의 합성 복제 고객만 검증한다. */
@SpringBootTest(properties={
        "spring.jpa.hibernate.ddl-auto=validate","spring.sql.init.mode=never","spring.ai.model.chat=none",
        "app.signup.enabled=false","app.admin.enabled=true","app.admin.access-controls-approved=true",
        "app.admin.reset-registry-active=true","app.admin.reset-enabled=true","app.admin.reset-maintenance=false",
        "app.admin.reset-online-approved=true","app.push.enabled=false","app.push.in-app-enabled=false",
        "app.mydata.mock.enabled=true","app.mydata.mock.terms-version=signup-review",
        "app.mydata.mock.consent-validity-seconds=86400"
})
@Import(DemoReviewClock.Config.class)
@ActiveProfiles("local")
@EnabledIfEnvironmentVariable(named="PAYDAY_ADMIN_RESET_TEST",matches="true")
class AdminResetPostgresTest {
    private static final OffsetDateTime TIME=OffsetDateTime.parse("2026-11-25T13:00:00+09:00");
    private static final LocalDate DAY=TIME.toLocalDate();
    private static final String ADMIN=secret(),SIGN=secret(),JWT=secret();
    @Autowired SignupProvisioner provisioner;
    @Autowired PasswordVerifier passwords;
    @Autowired JwtTokenService tokens;
    @Autowired AdminResetService reset;
    @Autowired com.won.payday.admin.service.AdminResetRegistry registry;
    @Autowired org.springframework.web.context.WebApplicationContext context;
    @Autowired DemoReviewClock clock;
    @Autowired PlatformTransactionManager transactions;
    @MockitoSpyBean JdbcTemplate jdbc;

    private static String secret(){
        byte[] bytes=new byte[32];new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
    @DynamicPropertySource
    static void setup(DynamicPropertyRegistry r){
        r.add("spring.datasource.url",ReviewDatabase::url);
        r.add("spring.datasource.username",()->System.getenv("PAYDAY_JPA_TEST_DB_USERNAME"));
        r.add("spring.datasource.password",()->System.getenv("PAYDAY_JPA_TEST_DB_PASSWORD"));
        r.add("app.jwt.secret",()->JWT);
        r.add("app.admin.token",()->ADMIN);r.add("app.admin.ticket-key",()->SIGN);
        r.add("app.admin.origin",()->"https://admin.example.invalid");
        r.add("app.admin.starts-at",()->TIME.minusHours(1).toInstant().toString());
        r.add("app.admin.ends-at",()->TIME.plusHours(1).toInstant().toString());
        r.add("app.admin.targets",()->"");
    }
    private String state(long owner){return jdbc.queryForObject("SELECT payday_reset.snapshot(?)::text",String.class,owner);}
    private long balance(long owner,String persona){return jdbc.queryForObject("SELECT balance FROM public.bank_account WHERE user_id=? AND source_account_key=?",Long.class,owner,"SG"+owner+"-"+persona+"-B001");}
    private long scalar(String sql,Object... args){return jdbc.queryForObject(sql,Long.class,args);}
    private String id(long owner){return "user_"+owner;}
    private ConfirmInput confirm(String ticket){return new ConfirmInput(ticket,"초기화");}
    private void change(long owner,String persona){
        assertEquals(1,jdbc.update("UPDATE public.bank_account SET balance=balance-100000,withdrawable_amount=withdrawable_amount-100000 WHERE user_id=? AND source_account_key=?",owner,"SG"+owner+"-"+persona+"-B001"));
    }
    @Test void restoresOneAndSelectedWithRollbackAndRejectsUnprovenAll() throws Exception {
        assertEquals("payday_seed_review",jdbc.queryForObject("SELECT current_database()",String.class));
        clock.set(TIME.toInstant());
        doReturn(TIME).when(jdbc).queryForObject(eq("SELECT clock_timestamp()"),org.mockito.ArgumentMatchers.<RowMapper<OffsetDateTime>>any());
        var catalog=SignupCatalog.read("mock/signup/review-catalog.json");
        String raw="synthetic-"+UUID.randomUUID(),hash=passwords.encodeForSignup(raw);
        var original=jdbc.queryForList("SELECT id,balance,withdrawable_amount FROM public.bank_account ORDER BY id");
        assertEquals(5L,scalar("SELECT count(*) FROM public.users"));
        // #233의 공용 지급 DTO 상한은 100명이지만 초기화 SELECTED는 50명까지만 허용.
        var tooMany=java.util.stream.LongStream.rangeClosed(1,51).mapToObj(this::id).toList();
        assertThrows(BusinessException.class,()->reset.preview(new PreviewInput(Scope.SELECTED,tooMany)));
        assertThrows(BusinessException.class,()->reset.preview(new PreviewInput(Scope.SELECTED,List.of())));
        assertThrows(BusinessException.class,()->reset.preview(new PreviewInput(Scope.ALL,List.of(id(1)))));
        assertEquals(List.of("P01","P02","P03","P04","P05"),jdbc.queryForList("SELECT login_id FROM public.users ORDER BY login_id",String.class));
        // 실운영 비밀번호가 아니라 매 실행 새로 생성한 격리 합성 해시만 사용한다.
        var activate=new ProcessBuilder("python3","scripts/activate_demo_accounts.py","--review","--capture-reset-baseline");
        activate.environment().put("PAYDAY_DEMO_DB_CONFIRM","payday_seed_review");
        activate.environment().put("PAYDAY_DEMO_RESET_BASELINE_CONFIRM","2026-11-25:standard");
        for(int i=1;i<=5;i++)activate.environment().put("PAYDAY_DEMO_PASSWORD_HASH_P0"+i,
                passwords.encodeForSignup("synthetic-"+UUID.randomUUID()));
        var process=activate.redirectErrorStream(true).start();
        assertTrue(process.waitFor(180,java.util.concurrent.TimeUnit.SECONDS),"isolated activation timeout");
        assertEquals(0,process.exitValue(),"isolated verified seed activation failed");
        assertEquals(5L,scalar("SELECT count(*) FROM payday_reset.baseline WHERE generation=0 AND catalog_version='verified-seed-2026-11-25-standard'"));
        assertEquals(List.of("PAYDAY","PAYDAY02","PAYDAY03","PAYDAY04","PAYDAY05"),
                jdbc.queryForList("SELECT login_id FROM public.users ORDER BY login_id",String.class));
        long a=provisioner.create(new SignupInput("RSOWNERA",raw,"체험"),hash,catalog,"P01",1000).owner();
        long b=provisioner.create(new SignupInput("RSOWNERB",raw,"체험"),hash,catalog,"P02",1000).owner();
        assertEquals(3450000L,balance(a,"P01"));assertEquals(7500000L,balance(b,"P02"));
        String baselineA=state(a),baselineB=state(b);
        String jwt=tokens.issue(a,hash);
        var tx=new TransactionTemplate(transactions);
        tx.executeWithoutResult(s->{change(a,"P01");change(b,"P02");});
        var beforeB=state(b);
        var p=reset.preview(new PreviewInput(Scope.SELECTED,List.of(id(a))));
        assertEquals(1,p.eligibleCount());assertNotNull(p.ticket());
        assertEquals(3350000L,balance(a,"P01"));
        assertThrows(BusinessException.class,()->reset.confirm(new ConfirmInput(p.ticket(),"잘못된 확인")));
        // A의 이미 진행 중인 요청은 기존 preview도 무효화한다. B의 작업은 A의 복원을 막지 않는다.
        try(var work=registry.enter(a)){
            var busy=reset.preview(new PreviewInput(Scope.SELECTED,List.of(id(a))));
            assertNull(busy.ticket());
            assertEquals("WORK_UNRESOLVED",busy.candidates().getFirst().status());
            assertThrows(BusinessException.class,()->reset.confirm(confirm(p.ticket())));
            assertEquals(3350000L,balance(a,"P01"));
        }
        try(var other=registry.enter(b)){
            assertEquals(1,reset.confirm(confirm(p.ticket())).results().size());
        }
        assertEquals(baselineA,state(a));assertEquals(beforeB,state(b));
        assertEquals(1L,scalar("SELECT generation FROM payday_reset.baseline WHERE owner_id=?",a));
        assertEquals(hash,jdbc.queryForObject("SELECT password_hash FROM public.users WHERE id=?",String.class,a));
        assertFalse(tokens.matchesCurrentCredential(tokens.verify(jwt).orElseThrow(),hash));
        assertTrue(tokens.matchesCurrentCredential(tokens.verify(tokens.issue(a,hash)).orElseThrow(),hash));
        assertThrows(BusinessException.class,()->reset.confirm(confirm(p.ticket())));
        verifyOwnerIsolation(tx,a,b,hash);
        // 최초 기준선이 누락된 경우를 격리 트랜잭션에서만 재현. 등록 고객을 ALL에서 몰래 제외하지 않는다.
        tx.executeWithoutResult(s->{
            long fixed=scalar("SELECT id FROM public.users WHERE login_id='PAYDAY'");
            assertEquals(1,jdbc.update("DELETE FROM payday_reset.baseline WHERE owner_id=?",fixed));
            var all=reset.preview(new PreviewInput(Scope.ALL,List.of()));
            assertEquals(7,all.candidates().size());
            assertNull(all.ticket());
            assertTrue(all.candidates().stream().anyMatch(r->id(fixed).equals(r.userId())&&"NO_BASELINE".equals(r.status())));
            s.setRollbackOnly();
        });
        // 두 고객 중 두 번째 복원 실패를 유도하여 첫 번째 변경/저널도 rollback되는지 검증한다.
        tx.executeWithoutResult(s->change(a,"P01"));
        String changedA=state(a),changedB=state(b);
        var both=reset.preview(new PreviewInput(Scope.SELECTED,List.of(id(a),id(b))));
        assertNotNull(both.ticket());
        tx.executeWithoutResult(s->assertEquals(1,jdbc.update("""
                UPDATE payday_reset.baseline SET snapshot=jsonb_set(snapshot,'{bank_account,0,institution_code}','null'::jsonb)
                WHERE owner_id=?
                """,b)));
        assertThrows(BusinessException.class,()->reset.confirm(confirm(both.ticket())));
        assertEquals(changedA,state(a));assertEquals(changedB,state(b));
        assertEquals(0L,scalar("SELECT count(*) FROM payday_reset.journal WHERE operation_id=?",both.operationId()));
        tx.executeWithoutResult(s->assertEquals(1,jdbc.update("UPDATE payday_reset.baseline SET snapshot=CAST(? AS jsonb) WHERE owner_id=?",baselineB,b)));
        assertEquals(2,reset.confirm(confirm(both.ticket())).results().size());
        assertEquals(baselineA,state(a));assertEquals(baselineB,state(b));
        assertEquals(3L,scalar("SELECT count(*) FROM payday_reset.journal WHERE owner_id IN (?,?)",a,b));
        assertEquals(original,jdbc.queryForList("SELECT id,balance,withdrawable_amount FROM public.bank_account WHERE user_id NOT IN (?,?) ORDER BY id",a,b));
        System.out.println("ADMIN_CUSTOMER_RESET_VERIFIED");

        // 기존 승인 Seed 활성화에서 등록한 기준선까지 모두 같은 ALL 경로로 복원.
        tx.executeWithoutResult(s->{
            var accounts=jdbc.queryForList("SELECT id FROM public.users ORDER BY id",Long.class);
            assertEquals(7,accounts.size());
            var initial=new java.util.LinkedHashMap<Long,String>();
            for(long owner:accounts)initial.put(owner,state(owner));
            var shared=jdbc.queryForObject("SELECT md5(coalesce(jsonb_agg(to_jsonb(t) ORDER BY t.id)::text,'')) FROM public.product_terms t",String.class);
            var identities=jdbc.queryForList("SELECT id,login_id,password_hash,name,created_at FROM public.users ORDER BY id");

            for(long owner:accounts){
                assertTrue(jdbc.update("UPDATE public.bank_account SET balance=balance-1,withdrawable_amount=withdrawable_amount-1 WHERE user_id=? AND balance>1 AND withdrawable_amount>1",owner)>0);
            }
            var offer=reset.preview(new PreviewInput(Scope.ALL,List.of()));
            assertEquals(7,offer.eligibleCount());
            assertNotNull(offer.ticket());
            assertEquals(accounts.stream().map(this::id).toList(),offer.candidates().stream().map(r->r.userId()).toList());
            var result=reset.confirm(confirm(offer.ticket()));
            assertEquals(accounts.stream().map(this::id).toList(),result.results().stream().map(r->r.userId()).toList());
            for(long owner:accounts)assertEquals(initial.get(owner),state(owner));
            assertEquals(7L,scalar("SELECT count(*) FROM payday_reset.journal WHERE operation_id=?",offer.operationId()));
            assertEquals(identities,jdbc.queryForList("SELECT id,login_id,password_hash,name,created_at FROM public.users ORDER BY id"));
            assertEquals(shared,jdbc.queryForObject("SELECT md5(coalesce(jsonb_agg(to_jsonb(t) ORDER BY t.id)::text,'')) FROM public.product_terms t",String.class));
            s.setRollbackOnly();
        });
        assertEquals(original,jdbc.queryForList("SELECT id,balance,withdrawable_amount FROM public.bank_account WHERE user_id NOT IN (?,?) ORDER BY id",a,b));
        assertEquals(5L,scalar("SELECT count(*) FROM payday_reset.baseline WHERE generation=0 AND catalog_version='verified-seed-2026-11-25-standard'"));
        System.out.println("ADMIN_CUSTOMER_RESET_ALL_VERIFIED");
    }

    /** 다른 DB 트랜잭션/HTTP 요청에서 A가 잠긴 동안 B는 계속 사용 가능해야 한다. */
    private void verifyOwnerIsolation(TransactionTemplate tx,long a,long b,String hash)throws Exception{
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup(context)
                .apply(org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity()).build();
        String aToken=tokens.issue(a,hash),bToken=tokens.issue(b,hash);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .get("/api/v1/internal/admin/reset/users").secure(true).header("Authorization","Bearer "+ADMIN)
                .header("X-Payday-Admin","1").header("Origin","https://admin.example.invalid"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
        var acquired=new java.util.concurrent.CountDownLatch(1);
        var release=new java.util.concurrent.CountDownLatch(1);
        var worker=java.util.concurrent.Executors.newSingleThreadExecutor();
        var hold=worker.submit(()->tx.executeWithoutResult(s->{
            jdbc.query("SELECT payday_reset.lock_owner(?)",(rs,n)->Boolean.TRUE,a);
            acquired.countDown();
            try {
                if(!release.await(20,java.util.concurrent.TimeUnit.SECONDS))throw new AssertionError("owner fence timeout");
            } catch(InterruptedException interrupted) {
                Thread.currentThread().interrupt();throw new AssertionError(interrupted);
            }
            s.setRollbackOnly();
        }));
        try {
            assertTrue(acquired.await(10,java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(com.won.payday.global.exception.ErrorCode.TEMPORARILY_UNAVAILABLE,
                    assertThrows(BusinessException.class,()->registry.enter(a)).getErrorCode());
            assertThrows(org.springframework.dao.DataAccessException.class,
                    ()->jdbc.query("SELECT payday_reset.guard_writer(?)",(rs,n)->Boolean.TRUE,a));
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v1/auth/session")
                    .header("Authorization","Bearer "+aToken))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isServiceUnavailable());
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v1/auth/session")
                    .header("Authorization","Bearer "+bToken))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
            // B의 실제 다른 금융 행에 쓰기 가능(격리 테스트에서 rollback). A의 DML은 제한 시간 내 실패.
            try(var other=registry.enter(b)){
                tx.executeWithoutResult(s->{change(b,"P02");s.setRollbackOnly();});
            }
            assertThrows(org.springframework.dao.DataAccessException.class,()->tx.executeWithoutResult(s->{
                jdbc.execute("SET LOCAL lock_timeout='250ms'");
                change(a,"P01");
            }));
        } finally {
            release.countDown();
            try{hold.get(10,java.util.concurrent.TimeUnit.SECONDS);}finally{worker.shutdownNow();}
        }
        try(var again=registry.enter(a)){assertNotNull(again);}
        assertEquals(0L,scalar("SELECT count(*) FROM payday_reset.activity"));
        System.out.println("ADMIN_CUSTOMER_RESET_ONLINE_ISOLATION_VERIFIED");
    }
}
