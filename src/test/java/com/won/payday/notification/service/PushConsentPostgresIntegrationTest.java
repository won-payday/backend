package com.won.payday.notification.service;

import com.won.payday.mydata.dto.MydataDtos.Grant;
import com.won.payday.mydata.dto.MydataDtos.Institution;
import com.won.payday.mydata.dto.TermsDtos.ServiceGrant;
import com.won.payday.mydata.dto.TermsDtos.State;
import com.won.payday.mydata.service.MockMydataService;
import com.won.payday.mydata.service.ServiceTermsConsent;
import com.won.payday.mydata.service.TermsCatalog;
import com.won.payday.notification.dto.PushDtos.*;
import com.won.payday.support.ReviewDatabase;
import jakarta.persistence.EntityManager;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 실제 약관/저널/기기/발송권 PostgreSQL 연동. 전송기는 mock, 외부 통신 없음, 테스트별 롤백. */
@SpringBootTest(properties={
    "spring.jpa.hibernate.ddl-auto=validate","spring.sql.init.mode=never",
    "spring.ai.model.chat=none","app.ai.provider=none","app.push.enabled=false",
    "app.mydata.mock.enabled=true","app.mydata.mock.terms-version=demo-v2",
    "app.mydata.mock.terms-contract-enabled=true","app.mydata.mock.consent-validity-seconds=86400"
})
@ActiveProfiles("local")
@EnabledIfEnvironmentVariable(named="PAYDAY_MYDATA_INTEGRATION_TEST",matches="true")
@Transactional
class PushConsentPostgresIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired EntityManager em;
    @Autowired TermsCatalog terms;
    @Autowired MockMydataService mydata;
    @Autowired ServiceTermsConsent serviceTerms;
    private PushService push;
    private long owner;
    private UUID device,client;
    private long sequence;
    private OffsetDateTime cutoff;

    @DynamicPropertySource
    static void isolatedDb(DynamicPropertyRegistry registry) {
        String url=ReviewDatabase.url();
        String user=System.getenv("PAYDAY_JPA_TEST_DB_USERNAME"),password=System.getenv("PAYDAY_JPA_TEST_DB_PASSWORD");
        if(user==null||password==null) throw new IllegalStateException("격리 DB 계정 필요");
        byte[] key=new byte[32]; new SecureRandom().nextBytes(key);
        registry.add("spring.datasource.url",()->url);
        registry.add("spring.datasource.username",()->user);
        registry.add("spring.datasource.password",()->password);
        registry.add("app.jwt.secret",()->Base64.getEncoder().encodeToString(key));
    }

    @BeforeEach void setup() throws Exception {
        assertEquals("payday_seed_review",jdbc.queryForObject("SELECT current_database()",String.class));
        for(String table:List.of("finance_access_request","push_device","push_delivery","payday_notification"))
            assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM "+table,Long.class),table);
        owner=jdbc.queryForObject("SELECT id FROM users WHERE login_id='P01'",Long.class);
        jdbc.update("UPDATE payday_setting SET salary_notification_enabled=true WHERE user_id=?",owner);
        cutoff=now().minusMinutes(1);
        var transport=mock(PushTransport.class);
        when(transport.enabled()).thenReturn(true);
        when(transport.seal(anyLong(),any(UUID.class),anyString(),anyString(),anyString())).thenReturn("test-sealed");
        // 운영 기본 OFF와 독립적으로, 약관/철회 검증은 앱과 OS가 활성화된 조건에서 실행한다.
        push=new PushService(jdbc,transport,terms,mydata,cutoff.toString(),true,"");
        assertTrue(push.inAppEnabled());
        assertTrue(push.enabled());
        device=UUID.randomUUID();client=UUID.randomUUID();sequence=0;
    }

    private OffsetDateTime now() {
        return jdbc.queryForObject("SELECT clock_timestamp()",(r,n)->r.getObject(1,OffsetDateTime.class));
    }
    private void service(boolean accepted) {
        var d=terms.document(TermsCatalog.SERVICE);
        serviceTerms.record(owner,UUID.randomUUID().toString(),new ServiceGrant(d.version(),d.documentHash(),accepted));
    }
    private void institution(Institution institution,boolean accepted) {
        var d=terms.document(institution.name());
        mydata.grant(owner,UUID.randomUUID().toString(),
                new Grant(institution,d.scopes(),accepted,d.version(),d.documentHash()));
    }
    private void connect() {
        service(true);
        for(var institution:Institution.values()) institution(institution,true);
        assertTrue(mydata.consentStatus(owner).ready());
    }
    private HeartbeatResult beat(boolean active,UUID... ack) {
        return push.heartbeat(owner,new Heartbeat(device,client,++sequence,active,List.of(ack)));
    }
    private boolean subscribe() {
        return push.subscribe(owner,new Subscription(device,"https://fcm.googleapis.com/fcm/send/"+device,
                null,new Keys("test","test"))).success();
    }
    private long pending() {
        // 이미 정상 판정된 급여 후보의 전달 경계만 검증. 금융 원장 값 변경 없음.
        Long id=jdbc.queryForObject("""
                INSERT INTO payday_notification(user_id,deposit_txn_id,status,created_at)
                SELECT ?,t.id,'PENDING',clock_timestamp() FROM bank_transaction t JOIN bank_account a ON a.id=t.account_id
                WHERE a.user_id=? AND t.category='SALARY'
                    AND NOT EXISTS(SELECT 1 FROM payday_notification n WHERE n.deposit_txn_id=t.id)
                ORDER BY t.id LIMIT 1 RETURNING id
                """,Long.class,owner,owner);
        assertNotNull(id);
        return id;
    }
    private String state(long n) {
        return jdbc.queryForObject("""
                SELECT v.state FROM push_delivery v JOIN push_device d ON d.id=v.device_id
                WHERE d.device_ref=? AND v.notification_id=?
                """,String.class,device,n);
    }

    @Test @DisplayName("네 동의가 없으면 알림 수신 설정 ON이어도 앱과 구독 차단")
    void missingConsentAndFreshAfterAccept() {
        assertFalse(beat(true).notificationsEnabled());
        assertFalse(subscribe());
        long old=pending();
        connect();
        assertTrue(subscribe());
        assertTrue(beat(true).notifications().isEmpty());
        assertEquals("SUPPRESSED",state(old));
        long fresh=pending();
        assertEquals(1,beat(true).notifications().size());
        assertEquals("OFFERED",state(fresh));
    }

    @Test @DisplayName("서비스 철회 후 제시된 알림과 미제시 알림은 재동의해도 되살아나지 않는다")
    void revokeServiceAndReaccept() {
        connect(); assertTrue(subscribe());
        long offered=pending();
        UUID oldRef=beat(true).notifications().getFirst().notificationId();
        long unseen=pending();
        service(false);
        assertFalse(beat(true).notificationsEnabled());
        assertEquals("SUPPRESSED",state(offered));
        connect();
        assertTrue(beat(true,oldRef).notifications().isEmpty());
        assertEquals("SUPPRESSED",state(offered));
        assertEquals("SUPPRESSED",state(unseen));
        long fresh=pending();
        assertEquals(1,beat(true).notifications().size());
        assertEquals("OFFERED",state(fresh));
    }

    @Test @DisplayName("기관 철회 후 새 동의까지 끝나도 이전 발송권은 사용하지 못한다")
    void revokedInstitutionClaimCannotRevive() {
        connect(); assertTrue(subscribe());
        long old=pending();
        var claim=push.claimNext().claim();
        assertNotNull(claim);
        long unseen=pending();
        institution(Institution.BANK,false);
        assertFalse(mydata.consentStatus(owner).ready());
        institution(Institution.BANK,true);
        assertTrue(mydata.consentStatus(owner).ready());
        assertFalse(push.beginSend(claim));
        assertEquals("SUPPRESSED",state(old));
        assertNull(push.claimNext().claim());
        assertEquals("SUPPRESSED",state(unseen));
        assertNull(push.claimNext().claim());
        long fresh=pending();
        var next=push.claimNext().claim();
        assertNotNull(next);
        assertTrue(push.beginSend(next));
        service(false);
        // 이미 SENDING인 결과는 회수/재전송하지 않고 원래 결과를 보존한다.
        push.finish(next,PushTransport.Outcome.SENT);
        assertEquals("SENT",state(fresh));
        assertFalse(beat(true).notificationsEnabled());
    }

    @Test @DisplayName("기관 동의 만료와 문서 불일치를 모두 발송 전에 차단한다")
    void expirationAndChangedDocument() {
        connect(); assertTrue(subscribe());
        long n=pending();
        OffsetDateTime accepted=now().minusDays(2),expires=now().minusDays(1);
        jdbc.update("UPDATE finance_connection SET consented_at=?,consent_expires_at=? WHERE user_id=? AND institution_code='0010001'",
                accepted,expires,owner);
        jdbc.update("""
                UPDATE finance_access_request SET created_at=?,payload_json=jsonb_set(payload_json,'{receipt,expiresAt}',to_jsonb(CAST(? AS text)))
                WHERE user_id=? AND operation='CONSENT' AND institution_code='0010001'
                """,accepted,expires.toString(),owner);
        em.clear();
        assertTrue(mydata.consentStatus(owner).consents().stream().anyMatch(c->c.state()==State.EXPIRED));
        assertFalse(beat(true).notificationsEnabled());
        assertEquals("SUPPRESSED",state(n));
        institution(Institution.BANK,true);
        long newer=pending();
        jdbc.update("""
                UPDATE finance_access_request SET payload_json=jsonb_set(payload_json,'{receipt,documentHash}',to_jsonb(repeat('0',64)))
                WHERE user_id=? AND id=(SELECT max(id) FROM finance_access_request
                    WHERE user_id=? AND operation='CONSENT' AND institution_code='0010001')
                """,owner,owner);
        em.clear();
        assertTrue(mydata.consentStatus(owner).consents().stream().anyMatch(c->c.state()==State.VERSION_CHANGED));
        assertFalse(beat(true).notificationsEnabled());
        assertEquals("SUPPRESSED",state(newer));
    }
}
