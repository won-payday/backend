package com.won.payday.notification.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.notification.dto.PushDtos.*;
import com.won.payday.mydata.service.TermsCatalog;
import com.won.payday.mydata.service.MockMydataService;
import com.won.payday.mydata.dto.TermsDtos.*;
import static org.mockito.Mockito.*;
import com.won.payday.support.ReviewDatabase;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPrivateKey;
import java.security.spec.ECGenParameterSpec;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.*;

/** 실제 PostgreSQL 두 연결 및 커밋 경계. 외부 푸시/모델 호출은 하지 않는다. */
@EnabledIfEnvironmentVariable(named="PAYDAY_PUSH_POSTGRES_TEST",matches="true")
class PushPostgresIntegrationTest {
    private JdbcTemplate jdbc, secondJdbc;
    private TransactionTemplate firstTx, secondTx;
    private PushService first,second;
    private PushTransport transport;
    private TermsCatalog terms;
    private MockMydataService mydata;
    private long owner,other;
    private Boolean originalOwner,originalOther;
    private boolean prepared;
    private final Set<UUID> devices = new HashSet<>();
    private final List<Long> notifications = new ArrayList<>();
    private String publicKey;
    private OffsetDateTime cutoff;

    private DriverManagerDataSource dataSource() {
        String username=System.getenv("PAYDAY_JPA_TEST_DB_USERNAME");
        String password=System.getenv("PAYDAY_JPA_TEST_DB_PASSWORD");
        if(username==null||password==null)throw new IllegalStateException("격리 DB 계정 필요");
        return new DriverManagerDataSource(ReviewDatabase.url(),username,password);
    }

    @BeforeEach void prepare() throws Exception {
        var ds=dataSource();
        var secondDs=dataSource();
        jdbc=new JdbcTemplate(ds);
        secondJdbc=new JdbcTemplate(secondDs);
        firstTx=new TransactionTemplate(new DataSourceTransactionManager(ds));
        secondTx=new TransactionTemplate(new DataSourceTransactionManager(secondDs));
        assertEquals("payday_seed_review",jdbc.queryForObject("SELECT current_database()",String.class));
        assertEquals(5L,jdbc.queryForObject("""
                SELECT count(*) FROM users WHERE password_hash='!MOCK_FIXTURE_LOGIN_DISABLED!'
                    AND login_id IN ('P01','P02','P03','P04','P05')
                """,Long.class));
        for(String table:List.of("push_device","push_client","push_delivery","payday_notification"))
            assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM "+table,Long.class),table);
        owner=jdbc.queryForObject("SELECT id FROM users WHERE login_id='P01'",Long.class);
        other=jdbc.queryForObject("SELECT id FROM users WHERE login_id='P02'",Long.class);
        originalOwner=jdbc.queryForObject("SELECT salary_notification_enabled FROM payday_setting WHERE user_id=?",Boolean.class,owner);
        originalOther=jdbc.queryForObject("SELECT salary_notification_enabled FROM payday_setting WHERE user_id=?",Boolean.class,other);
        prepared=true;
        setConsent(owner,true);
        setConsent(other,true);
        var generator=KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        var pair=generator.generateKeyPair();
        byte[] raw=((ECPrivateKey)pair.getPrivate()).getS().toByteArray(),scalar=new byte[32];
        int n=Math.min(raw.length,32);
        System.arraycopy(raw,raw.length-n,scalar,32-n,n);
        publicKey=PushCrypto.b64(PushCrypto.rawPublic(pair.getPublic()));
        transport=new PushTransport(true,publicKey,PushCrypto.b64(scalar),
                "mailto:team@example.invalid",PushCrypto.b64(PushCrypto.random(32)));
        assertTrue(transport.enabled());
        cutoff=now().minusMinutes(1);
        terms=mock(TermsCatalog.class);
        mydata=mock(MockMydataService.class);
        first=new PushService(jdbc,transport,terms,mydata,cutoff.toString(),true,"");
        second=new PushService(secondJdbc,transport,terms,mydata,cutoff.toString(),true,"");
    }

    @AfterEach void restore() {
        if(!prepared)return;
        firstTx.executeWithoutResult(status -> {
            for(UUID device:devices) {
                jdbc.update("DELETE FROM push_delivery WHERE device_id IN (SELECT id FROM push_device WHERE device_ref=?)",device);
                jdbc.update("DELETE FROM push_client WHERE device_id IN (SELECT id FROM push_device WHERE device_ref=?)",device);
                jdbc.update("DELETE FROM push_device WHERE device_ref=?",device);
            }
            for(long id:notifications)jdbc.update("DELETE FROM payday_notification WHERE id=?",id);
            setConsent(owner,originalOwner);
            setConsent(other,originalOther);
        });
    }

    private OffsetDateTime now() {
        return jdbc.queryForObject("SELECT clock_timestamp()",(r,n)->r.getObject(1,OffsetDateTime.class));
    }
    private void setConsent(long user,Boolean value) {
        assertEquals(1,jdbc.update("UPDATE payday_setting SET salary_notification_enabled=? WHERE user_id=?",value,user));
    }
    private UUID device() { UUID ref=UUID.randomUUID();devices.add(ref);return ref; }
    private <T>T one(Supplier<T> work) { return firstTx.execute(s->work.get()); }
    private <T>T two(Supplier<T> work) { return secondTx.execute(s->work.get()); }
    private Heartbeat beat(UUID d,UUID c,long seq,boolean active,UUID... ack) {
        return new Heartbeat(d,c,seq,active,List.of(ack));
    }
    private Subscription subscription(UUID d,String endpoint,Long expiry) {
        return new Subscription(d,endpoint,expiry,new Keys(publicKey,PushCrypto.b64(PushCrypto.random(16))));
    }
    private void subscribe(UUID d) {
        assertTrue(one(()->first.subscribe(owner,subscription(d,"https://fcm.googleapis.com/fcm/send/"+d,null))).success());
    }
    // 기존 급여 이벤트 저장 이후의 전달만 검증한다. 실제 급여 판정·원장 변경은 기존 회귀의 범위.
    private long insertPending(long user,OffsetDateTime at) {
        Long id=jdbc.queryForObject("""
                INSERT INTO payday_notification(user_id,deposit_txn_id,status,created_at)
                SELECT ?,t.id,'PENDING',? FROM bank_transaction t JOIN bank_account a ON a.id=t.account_id
                WHERE a.user_id=? AND t.category='SALARY'
                    AND NOT EXISTS(SELECT 1 FROM payday_notification n WHERE n.deposit_txn_id=t.id)
                ORDER BY t.id LIMIT 1 RETURNING id
                """,Long.class,user,at,user);
        assertNotNull(id);
        notifications.add(id);
        return id;
    }
    private long fresh() { return insertPending(owner,now()); }
    private String state(UUID d,long notification) {
        return jdbc.queryForObject("""
                SELECT v.state FROM push_delivery v JOIN push_device p ON p.id=v.device_id
                WHERE p.device_ref=? AND v.notification_id=?
                """,String.class,d,notification);
    }

    @Test @DisplayName("활성 앱 제시와 ACK, 역순 Heartbeat, 다른 탭 및 과거 기록을 구분한다")
    void activeAckSequenceAndCutoff() {
        UUID d=device(),a=UUID.randomUUID(),b=UUID.randomUUID();
        assertTrue(one(()->first.heartbeat(owner,beat(d,a,1,true))).notificationsEnabled());
        subscribe(d);
        jdbc.update("UPDATE push_device SET created_at=?,subscribed_at=? WHERE device_ref=?",cutoff.minusMinutes(2),cutoff.minusMinutes(2),d);
        long historical=insertPending(owner,cutoff.minusSeconds(30));
        assertTrue(two(()->second.heartbeat(owner,beat(d,a,2,true))).notifications().isEmpty());
        long n=fresh();
        var toast=one(()->first.heartbeat(owner,beat(d,a,3,true))).notifications().getFirst();
        assertEquals("SALARY_DEPOSIT",toast.type());
        assertTrue(two(()->second.heartbeat(owner,beat(d,b,1,true))).notifications().isEmpty());
        assertTrue(two(()->second.heartbeat(owner,beat(d,a,2,false,toast.notificationId()))).notifications().isEmpty());
        assertEquals(3L,jdbc.queryForObject("SELECT sequence FROM push_client WHERE client_ref=?",Long.class,a));
        assertEquals(true,jdbc.queryForObject("SELECT active FROM push_client WHERE client_ref=?",Boolean.class,a));
        assertEquals("ACKNOWLEDGED",state(d,n));
        one(()->first.heartbeat(owner,beat(d,a,4,false)));
        two(()->second.heartbeat(owner,beat(d,b,2,false)));
        assertNull(two(()->second.claimNext().claim()));
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM push_delivery WHERE notification_id=?",Long.class,historical));
        assertEquals("PENDING",jdbc.queryForObject("SELECT status FROM payday_notification WHERE id=?",String.class,historical));
    }

    @Test @DisplayName("미확인 알림은 모든 탭 비활성 이후에만 한 번 발송된다")
    void fallbackAfterInactive() {
        UUID d=device(),a=UUID.randomUUID(),b=UUID.randomUUID();
        one(()->first.heartbeat(owner,beat(d,a,1,true)));
        subscribe(d);
        long n=fresh();
        assertEquals(1,one(()->first.heartbeat(owner,beat(d,a,2,true))).notifications().size());
        two(()->second.heartbeat(owner,beat(d,b,1,true)));
        one(()->first.heartbeat(owner,beat(d,a,3,false)));
        assertNull(two(()->second.claimNext().claim()));
        jdbc.update("UPDATE push_client SET last_seen_at=clock_timestamp()-interval '16 seconds' WHERE client_ref=?",b);
        var claim=two(()->second.claimNext().claim());
        assertNotNull(claim);
        assertTrue(one(()->first.beginSend(claim)));
        assertFalse(two(()->second.beginSend(claim)));
        one(()->{first.finish(claim,PushTransport.Outcome.SENT);return true;});
        assertEquals("SENT",state(d,n));
        assertNull(two(()->second.claimNext().claim()));
        assertTrue(one(()->first.heartbeat(owner,beat(d,a,4,true))).notifications().isEmpty());
    }

    @Test @DisplayName("급여 트랜잭션 롤백은 보이지 않고 두 WAS가 같은 기기 발송권을 얻지 않는다")
    void committedOnlyAndTwoWas() throws Exception {
        UUID d=device();
        subscribe(d);
        firstTx.executeWithoutResult(status->{
            insertPending(owner,now());
            assertNull(two(()->second.claimNext().claim()));
            status.setRollbackOnly();
        });
        assertNull(two(()->second.claimNext().claim()));
        long n=fresh();
        CountDownLatch locked=new CountDownLatch(1),release=new CountDownLatch(1);
        try(var executor=Executors.newFixedThreadPool(2)){
            Future<PushService.Claim> task=executor.submit(()->one(()->{
                var claim=first.claimNext().claim();
                assertNotNull(claim);
                locked.countDown();
                try{assertTrue(release.await(5,TimeUnit.SECONDS));}
                catch(InterruptedException e){Thread.currentThread().interrupt();throw new AssertionError(e);}
                return claim;
            }));
            try{
                assertTrue(locked.await(5,TimeUnit.SECONDS));
                assertNull(two(()->second.claimNext().claim()));
            }finally{release.countDown();}
            var claim=task.get(5,TimeUnit.SECONDS);
            assertTrue(two(()->second.beginSend(claim)));
            two(()->{second.finish(claim,PushTransport.Outcome.UNKNOWN);return true;});
        }
        assertEquals("UNKNOWN",state(d,n));
        assertNull(one(()->first.claimNext().claim()));
    }

    @Test @DisplayName("타 고객의 기기·endpoint 접근과 OFF 전송을 차단하고 정상 해제한다")
    void ownerConsentAndUnsubscribe() {
        UUID d=device(),a=UUID.randomUUID(),foreign=device();
        String endpoint="https://fcm.googleapis.com/fcm/send/"+d;
        assertTrue(one(()->first.subscribe(owner,subscription(d,endpoint,null))).success());
        assertThrows(BusinessException.class,()->two(()->second.heartbeat(other,beat(d,a,1,true))));
        assertThrows(BusinessException.class,()->two(()->second.subscribe(other,subscription(foreign,endpoint,null))));
        assertTrue(two(()->second.unsubscribe(other,d)).success());
        assertTrue(one(()->first.heartbeat(owner,beat(d,a,1,true))).subscribed());
        long n=fresh();
        assertEquals(1,one(()->first.heartbeat(owner,beat(d,a,2,true))).notifications().size());
        setConsent(owner,false);
        var off=two(()->second.heartbeat(owner,beat(d,a,3,false)));
        assertFalse(off.notificationsEnabled());assertTrue(off.notifications().isEmpty());
        assertEquals("SUPPRESSED",state(d,n));
        assertNull(two(()->second.claimNext().claim()));
        assertTrue(one(()->first.unsubscribe(owner,d)).success());
        setConsent(owner,true);
        assertFalse(one(()->first.heartbeat(owner,beat(d,a,4,true))).subscribed());
        assertNull(jdbc.queryForObject("SELECT sealed_subscription FROM push_device WHERE device_ref=?",String.class,d));
    }

    @Test @DisplayName("발송 직전 다시 활성화하면 발송권을 반환하고 410은 구독을 정리한다")
    void preflightAndExpiredSubscription() {
        UUID d=device(),a=UUID.randomUUID();
        subscribe(d);
        long n=fresh();
        var claim=one(()->first.claimNext().claim());
        assertNotNull(claim);
        two(()->second.heartbeat(owner,beat(d,a,1,true)));
        assertFalse(one(()->first.beginSend(claim)));
        assertEquals("PENDING",state(d,n));
        assertEquals(1,two(()->second.heartbeat(owner,beat(d,a,2,true))).notifications().size());
        two(()->second.heartbeat(owner,beat(d,a,3,false)));
        var next=one(()->first.claimNext().claim());
        assertNotNull(next);
        assertTrue(two(()->second.beginSend(next)));
        two(()->{second.finish(next,PushTransport.Outcome.EXPIRED);return true;});
        assertEquals("FAILED",state(d,n));
        assertFalse(one(()->first.heartbeat(owner,beat(d,a,4,true))).subscribed());
        assertNull(jdbc.queryForObject("SELECT endpoint_hash FROM push_device WHERE device_ref=?",String.class,d));
    }

    @Test @DisplayName("과거 해제·휴면 기기가 반복 로그인 등록 한도를 영구 소진하지 않는다")
    void historicalDevicesDoNotExhaustLimit() {
        for(int i=0;i<20;i++) {
            UUID historical=device();
            jdbc.update("""
                    INSERT INTO push_device(user_id,device_ref,created_at)
                    VALUES (?,?,clock_timestamp()-interval '2 hours')
                    """,owner,historical);
        }
        UUID d=device();
        assertTrue(one(()->first.heartbeat(owner,beat(d,UUID.randomUUID(),1,true))).notificationsEnabled());
        assertEquals(21L,jdbc.queryForObject("SELECT count(*) FROM push_device WHERE user_id=?",Long.class,owner));
    }

    @Test @DisplayName("기기 등록 한도는 429, 다른 고객 소유 기기는 권한 오류로 구분한다")
    void deviceLimitAndOwnershipErrors() {
        UUID foreign=device();
        assertTrue(two(()->second.heartbeat(other,beat(foreign,UUID.randomUUID(),1,true))).notificationsEnabled());
        var forbidden=assertThrows(BusinessException.class,
                ()->one(()->first.heartbeat(owner,beat(foreign,UUID.randomUUID(),1,true))));
        assertEquals(ErrorCode.FORBIDDEN,forbidden.getErrorCode());
        UUID existing=device(), client=UUID.randomUUID();
        assertTrue(one(()->first.heartbeat(owner,beat(existing,client,1,true))).notificationsEnabled());
        for(int i=0;i<19;i++){
            UUID d=device();
            jdbc.update("INSERT INTO push_device(user_id,device_ref,created_at) VALUES (?,?,clock_timestamp())",owner,d);
        }
        UUID next=device();
        var limited=assertThrows(BusinessException.class,
                ()->two(()->second.heartbeat(owner,beat(next,UUID.randomUUID(),1,true))));
        assertEquals(ErrorCode.PUSH_DEVICE_LIMIT_REACHED,limited.getErrorCode());
        assertEquals(429,limited.getErrorCode().getStatus().value());
        assertTrue(one(()->first.heartbeat(owner,beat(existing,client,2,true))).notificationsEnabled());
        assertEquals(20L,jdbc.queryForObject("SELECT count(*) FROM push_device WHERE user_id=?",Long.class,owner));
    }


    @Test @DisplayName("신규 약관 고객 잠금과 앱 알림·발송권 획득은 두 DB 연결에서 직렬화된다")
    void termsOwnerLockAcrossWas() {
        UUID d=device();
        subscribe(d);
        when(terms.enforced()).thenReturn(true);
        var recorded=cutoff.toString();
        var expires=now().plusDays(1).toString();
        var valid=List.of(
                new ConsentStatus("SERVICE_TERMS",State.ACTIVE,true,"s","demo-v2","hash",recorded,null,List.of()),
                new ConsentStatus("BANK",State.ACTIVE,true,"b","demo-v2","hash",recorded,expires,List.of()),
                new ConsentStatus("CARD",State.ACTIVE,true,"c","demo-v2","hash",recorded,expires,List.of()),
                new ConsentStatus("SECURITIES",State.ACTIVE,true,"i","demo-v2","hash",recorded,expires,List.of()));
        when(mydata.consentStatus(owner)).thenReturn(new Status(true,true,valid));
        long n=fresh();
        UUID client=UUID.randomUUID();
        firstTx.executeWithoutResult(status -> {
            jdbc.queryForObject("SELECT id FROM users WHERE id=? FOR UPDATE",Long.class,owner);
            var skipped=two(()->second.claimNext());
            assertNull(skipped.claim());
            assertFalse(skipped.retry());
            // 고정 sleep 대신 PostgreSQL의 테스트 전용 잠금 시간 제한으로 경합을 재현한다.
            // 다른 연결의 heartbeat는 고객 잠금을 우회하여 알림을 제시할 수 없다.
            var blocked=assertThrows(DataAccessException.class,()->two(()->{
                secondJdbc.execute("SET LOCAL lock_timeout='500ms'");
                return second.heartbeat(owner,beat(d,client,1,true));
            }));
            assertInstanceOf(java.sql.SQLException.class,blocked.getMostSpecificCause());
            assertEquals("55P03",((java.sql.SQLException)blocked.getMostSpecificCause()).getSQLState());
            assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM push_delivery WHERE notification_id=?",Long.class,n));
        });
        var claim=two(()->second.claimNext().claim());
        assertNotNull(claim);
        when(mydata.consentStatus(owner)).thenReturn(new Status(true,false,List.of()));
        assertFalse(one(()->first.beginSend(claim)));
        assertEquals("SUPPRESSED",state(d,n));
        var revoked=two(()->second.heartbeat(owner,beat(d,client,2,true)));
        assertFalse(revoked.notificationsEnabled());
        assertTrue(revoked.notifications().isEmpty());
        assertNull(two(()->second.claimNext().claim()));
    }

    @Test @DisplayName("설정 미승인과 새 알림 시작시각 누락 시 선택 기능만 OFF")
    void disabledConfiguration() {
        var disabled=new PushService(jdbc,transport,terms,mydata,"",false,"");
        UUID d=device();
        assertFalse(disabled.config().enabled());
        assertNull(disabled.config().vapidPublicKey());
        assertFalse(one(()->disabled.subscribe(owner,subscription(d,"https://fcm.googleapis.com/fcm/send/"+d,null))).success());
        assertFalse(one(()->disabled.heartbeat(owner,beat(d,UUID.randomUUID(),1,true))).notificationsEnabled());
        assertNull(one(()->disabled.claimNext().claim()));
        assertEquals(0L,jdbc.queryForObject("SELECT count(*) FROM push_device",Long.class));
    }

    @Test @DisplayName("OS 키 없이 접속 및 앱 알림을 유지하고 미동의 고객도 관측하되 알림은 전달하지 않는다")
    void appOnlyWithoutVapid() {
        var off=new PushTransport(false,"","","","");
        var app=new PushService(jdbc,off,terms,mydata,"",true,"");
        assertFalse(app.config().enabled());
        assertTrue(app.config().inAppEnabled());
        UUID d=device(),c=UUID.randomUUID();
        assertTrue(one(()->app.heartbeat(owner,beat(d,c,1,true))).notificationsEnabled());
        long n=fresh();
        var notice=one(()->app.heartbeat(owner,beat(d,c,2,true))).notifications().getFirst();
        assertEquals("SALARY_DEPOSIT",notice.type());
        assertNull(one(()->app.claimNext().claim()));
        one(()->app.heartbeat(owner,beat(d,c,3,true,notice.notificationId())));
        assertEquals("ACKNOWLEDGED",state(d,n));
        setConsent(other,false);
        UUID otherDevice=device(),otherClient=UUID.randomUUID();
        var denied=one(()->app.heartbeat(other,beat(otherDevice,otherClient,1,true)));
        assertFalse(denied.notificationsEnabled());
        assertTrue(denied.notifications().isEmpty());
        assertEquals(1L,jdbc.queryForObject("SELECT count(*) FROM push_client WHERE client_ref=? AND active",Long.class,otherClient));
    }
}
