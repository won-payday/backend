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
        "app.admin.reset-registry-active=true","app.admin.reset-enabled=true","app.admin.reset-maintenance=true",
        "app.admin.reset-drained-and-backup-approved=true","app.push.enabled=false","app.push.in-app-enabled=false",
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
    @Test void restoresOneAndSelectedWithRollbackAndRejectsUnprovenAll() throws java.io.IOException {
        assertEquals("payday_seed_review",jdbc.queryForObject("SELECT current_database()",String.class));
        clock.set(TIME.toInstant());
        doReturn(TIME).when(jdbc).queryForObject(eq("SELECT clock_timestamp()"),org.mockito.ArgumentMatchers.<RowMapper<OffsetDateTime>>any());
        var catalog=SignupCatalog.read("mock/signup/review-catalog.json");
        String raw="synthetic-"+UUID.randomUUID(),hash=passwords.encodeForSignup(raw);
        var original=jdbc.queryForList("SELECT id,balance,withdrawable_amount FROM public.bank_account ORDER BY id");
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
        assertEquals(1,reset.confirm(confirm(p.ticket())).results().size());
        assertEquals(baselineA,state(a));assertEquals(beforeB,state(b));
        assertEquals(1L,scalar("SELECT generation FROM payday_reset.baseline WHERE owner_id=?",a));
        assertEquals(hash,jdbc.queryForObject("SELECT password_hash FROM public.users WHERE id=?",String.class,a));
        assertFalse(tokens.matchesCurrentCredential(tokens.verify(jwt).orElseThrow(),hash));
        assertTrue(tokens.matchesCurrentCredential(tokens.verify(tokens.issue(a,hash)).orElseThrow(),hash));
        assertThrows(BusinessException.class,()->reset.confirm(confirm(p.ticket())));
        // 대상을 전체 등록 기준으로 확인한다. 최초 기준선이 없는 기존 Seed를 몰래 제외하지 않는다.
        var all=reset.preview(new PreviewInput(Scope.ALL,List.of()));
        assertNull(all.ticket());assertTrue(all.candidates().stream().anyMatch(r->"NO_BASELINE".equals(r.status())));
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
    }
}
