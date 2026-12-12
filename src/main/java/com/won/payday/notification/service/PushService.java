package com.won.payday.notification.service;

import com.won.payday.admin.service.AdminRealtimeService;
import org.springframework.beans.factory.ObjectProvider;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.notification.dto.PushDtos.*;
import com.won.payday.mydata.service.MockMydataService;
import com.won.payday.mydata.service.TermsCatalog;
import java.time.DateTimeException;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 선택 기능 전용 DB 경계. 외부 전송은 이 트랜잭션 밖에서만 실행한다. */
@Service
public class PushService {
    // 직접 생성 테스트/슬라이스에서는 선택 기능을 생략할 수 있다.
    private final ObjectProvider<AdminRealtimeService> adminRealtime;
    private static final Logger LOG = LoggerFactory.getLogger(PushService.class);
    private static final int MAX_DEVICES = 20;
    private static final int MAX_CLIENTS = 256;
    private final JdbcTemplate jdbc;
    private final PushTransport transport;
    private final TermsCatalog terms;
    private final MockMydataService mydata;
    private final OffsetDateTime notBefore;
    private final OffsetDateTime appNotBefore;
    private final boolean fixedAppCutoff;

    public PushService(JdbcTemplate jdbc, PushTransport transport, TermsCatalog terms, MockMydataService mydata,
                       String notBefore) {
        this(jdbc,transport,terms,mydata,notBefore,false,"");
    }

    public PushService(JdbcTemplate jdbc, PushTransport transport, TermsCatalog terms, MockMydataService mydata,
                       String notBefore,
                       boolean inApp,
                       String appNotBefore) {
        this(jdbc, transport, terms, mydata, notBefore, inApp, appNotBefore, null);
    }

    @Autowired
    public PushService(JdbcTemplate jdbc, PushTransport transport, TermsCatalog terms, MockMydataService mydata,
                       @Value("${app.push.not-before:}") String notBefore,
                       @Value("${app.push.in-app-enabled:false}") boolean inApp,
                       @Value("${app.push.in-app-not-before:}") String appNotBefore,
            ObjectProvider<AdminRealtimeService> adminRealtime) {
        this.adminRealtime = adminRealtime;
        this.jdbc = jdbc;
        this.transport = transport;
        this.terms = terms;
        this.mydata = mydata;
        OffsetDateTime parsed = null;
        try { if (!notBefore.isBlank()) parsed = OffsetDateTime.parse(notBefore); }
        catch (java.time.DateTimeException ignored) { /* 선택 기능만 비활성 */ }
        this.notBefore = parsed;
        OffsetDateTime appStart=null;
        if(inApp) {
            try {
                appStart=appNotBefore.isBlank()?(parsed==null?OffsetDateTime.parse("1970-01-01T00:00:00Z"):parsed)
                        :OffsetDateTime.parse(appNotBefore);
            } catch(DateTimeException invalid) { LOG.warn("PAYDAY_IN_APP_CONFIG_INVALID"); }
        }
        this.appNotBefore=appStart;
        this.fixedAppCutoff=appStart!=null&&(!appNotBefore.isBlank()||parsed!=null);
        // Transport 설정 오류는 해당 생성자가 이미 기록했다. 정상 OFF는 경고하지 않는다.
        if (transport.enabled() && parsed == null) LOG.warn("PAYDAY_PUSH_CONFIG_INVALID");
    }

    public boolean enabled() { return transport.enabled() && notBefore != null; }
    public boolean inAppEnabled() { return appNotBefore != null; }
    public boolean deliveryEnabled() { return enabled() || inAppEnabled(); }
    public Config config() { return new Config(enabled(), enabled() ? transport.publicKey() : null, inAppEnabled()); }

    private OffsetDateTime deliveryCutoff() {
        if(!inAppEnabled()) return notBefore;
        if(!enabled()) return appNotBefore;
        return appNotBefore.isBefore(notBefore)?appNotBefore:notBefore;
    }

    private static OffsetDateTime later(OffsetDateTime value, OffsetDateTime cutoff) {
        return value==null?null:value.isBefore(cutoff)?cutoff:value;
    }

    record Device(long id, long owner, UUID ref, String sealed, OffsetDateTime subscribedAt, OffsetDateTime expiresAt) {
        boolean subscribed(OffsetDateTime now) {
            return sealed != null && subscribedAt != null && (expiresAt == null || expiresAt.isAfter(now));
        }
    }
    record Claim(long deliveryId, UUID publicId, Device device, OffsetDateTime at) {}
    /** 후보 없음과 잠금 이후 경합으로 건너뛴 경우를 구분한다. */
    record ClaimAttempt(Claim claim, boolean retry) {
        static ClaimAttempt noWork() { return new ClaimAttempt(null,false); }
        static ClaimAttempt skipped() { return new ClaimAttempt(null,true); }
        static ClaimAttempt acquired(Claim claim) { return new ClaimAttempt(Objects.requireNonNull(claim),false); }
    }
    private record Delivery(long id, UUID ref) {}

    private static final RowMapper<Device> DEVICE = (r,n) -> new Device(r.getLong("id"),r.getLong("user_id"),
            r.getObject("device_ref",UUID.class),r.getString("sealed_subscription"),
            r.getObject("subscribed_at",OffsetDateTime.class),r.getObject("expires_at",OffsetDateTime.class));
    private static final RowMapper<Delivery> DELIVERY = (r,n) ->
            new Delivery(r.getLong("id"),r.getObject("public_id",UUID.class));

    private OffsetDateTime now() {
        return jdbc.queryForObject("SELECT clock_timestamp()",(r,n)->r.getObject(1,OffsetDateTime.class));
    }

    private boolean optedIn(long owner) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM payday_setting
                    WHERE user_id=? AND salary_notification_enabled IS TRUE)
                """,Boolean.class,owner));
    }

    /** 신규 계약의 모든 현재 동의를 재사용한다. 구 계약의 기존 알림 동작은 유지한다. */
    private OffsetDateTime notificationSince(long owner, OffsetDateTime stamp, OffsetDateTime cutoff) {
        if (!optedIn(owner)) return null;
        if (!terms.enforced()) return cutoff;
        var status = mydata.consentStatus(owner);
        if (!status.enforced() || !status.ready() || status.consents().size() != 4) return null;
        OffsetDateTime since = cutoff;
        try {
            for (var consent : status.consents()) {
                if (!consent.active() || consent.recordedAt() == null
                        || (consent.expiresAt() != null && !OffsetDateTime.parse(consent.expiresAt()).isAfter(stamp)))
                    return null;
                // PostgreSQL의 마이크로초 정밀도: 마지막 새 동의와 동시각인 과거 원천도 제외한다.
                OffsetDateTime accepted = OffsetDateTime.parse(consent.recordedAt()).plusNanos(1_000);
                if (accepted.isAfter(since)) since = accepted;
            }
            return since;
        } catch (DateTimeException malformed) { return null; }
    }

    /** 동의/설정 변경과 동일 고객 행으로 직렬화한다. 반드시 기기 행 잠금보다 먼저. */
    private void lockConsentOwner(long owner) {
        if (terms.enforced())
            jdbc.queryForObject("SELECT id FROM users WHERE id=? FOR UPDATE",Long.class,owner);
    }

    /** 이전 동의 세대 또는 무효 동의의 후보를 기기별로 종결한다. SENDING/최종 증빙은 보존. */
    private void suppressObsolete(Device device, OffsetDateTime stamp, OffsetDateTime since) {
        if (!terms.enforced()) return;
        jdbc.update("""
                UPDATE push_delivery v SET state='SUPPRESSED',finished_at=?
                FROM payday_notification n
                WHERE v.notification_id=n.id AND v.device_id=? AND n.user_id=?
                    AND v.state IN ('PENDING','OFFERED','CLAIMED')
                    AND (CAST(? AS timestamptz) IS NULL OR n.created_at<?)
                """,stamp,device.id(),device.owner(),since,since);
        // 아직 기기별 행이 없는 과거 알림도 종결하여 무효 고객이 발송권 탐색을 반복하지 않게 한다.
        jdbc.update("""
                INSERT INTO push_delivery(notification_id,device_id,public_id,state,created_at,finished_at)
                SELECT n.id,?,gen_random_uuid(),'SUPPRESSED',?,?
                FROM payday_notification n JOIN push_device d ON d.user_id=n.user_id
                WHERE d.id=? AND n.user_id=? AND n.status='PENDING' AND n.created_at>=d.created_at AND n.created_at>=?
                    AND n.created_at>=? - interval '5 minutes' AND n.created_at<=?
                    AND (CAST(? AS timestamptz) IS NULL OR n.created_at<?)
                ON CONFLICT(notification_id,device_id) DO NOTHING
                """,device.id(),stamp,stamp,device.id(),device.owner(),deliveryCutoff(),stamp,stamp,since,since);
    }

    private Device lockOwned(long owner, UUID ref) {
        return jdbc.query("SELECT * FROM push_device WHERE user_id=? AND device_ref=? FOR UPDATE",
                DEVICE,owner,ref).stream().findFirst().orElse(null);
    }

    private Device lockOrCreate(long owner, UUID ref) {
        Device existing = lockOwned(owner,ref);
        if (existing != null) return existing;
        // 고객 금융 행 잠금 대신 알림 전용 advisory lock으로 기기 등록 한도를 직렬화한다.
        jdbc.queryForList("SELECT pg_advisory_xact_lock(hashtextextended('payday-push-owner:' || CAST(? AS text),0))",owner);
        // 같은 고객의 동시 등록/재전송은 advisory lock 취득 뒤 다시 확인한다.
        existing = lockOwned(owner,ref);
        if (existing != null) return existing;
        Long registered = jdbc.queryForObject("""
                SELECT count(*) FROM push_device p WHERE p.user_id=? AND
                    (p.sealed_subscription IS NOT NULL OR p.created_at>=clock_timestamp()-interval '1 hour'
                     OR EXISTS(SELECT 1 FROM push_client c WHERE c.device_id=p.id
                       AND c.last_seen_at>=clock_timestamp()-interval '1 hour'))
                """,Long.class,owner);
        if (registered == null || registered >= MAX_DEVICES)
            throw new BusinessException(ErrorCode.PUSH_DEVICE_LIMIT_REACHED);
        jdbc.update("""
                INSERT INTO push_device(user_id,device_ref,created_at)
                VALUES (?,?,clock_timestamp())
                ON CONFLICT(device_ref) DO NOTHING
                """,owner,ref);
        existing = lockOwned(owner,ref);
        if (existing == null) throw new BusinessException(ErrorCode.FORBIDDEN);
        return existing;
    }

    private void clearSubscription(Device device) {
        jdbc.update("""
                UPDATE push_device SET endpoint_hash=NULL,sealed_subscription=NULL,
                    subscribed_at=NULL,expires_at=NULL WHERE id=? AND user_id=?
                """,device.id(),device.owner());
    }

    @Transactional
    public Mutation subscribe(long owner, Subscription input) {
        if (!enabled() || !optedIn(owner)) return new Mutation(false);
        OffsetDateTime expiry = input.expirationTime() == null ? null :
                OffsetDateTime.ofInstant(Instant.ofEpochMilli(input.expirationTime()),ZoneOffset.UTC);
        String sealed, hash;
        try {
            sealed = transport.seal(owner,input.deviceId(),input.endpoint(),input.keys().p256dh(),input.keys().auth());
            hash = PushTransport.endpointHash(input.endpoint());
        } catch (GeneralSecurityException | IllegalArgumentException bad) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        lockConsentOwner(owner);
        if (terms.enforced() && notificationSince(owner,now(),notBefore) == null) return new Mutation(false);
        Device device = lockOrCreate(owner,input.deviceId());
        OffsetDateTime stamp = now();
        if (notificationSince(owner,stamp,notBefore) == null || expiry != null && !expiry.isAfter(stamp)) return new Mutation(false);
        try {
            jdbc.update("""
                    UPDATE push_device SET subscribed_at=CASE WHEN endpoint_hash=? THEN subscribed_at ELSE ? END,
                        endpoint_hash=?,sealed_subscription=?,expires_at=? WHERE id=? AND user_id=?
                    """,hash,stamp,hash,sealed,expiry,device.id(),owner);
        } catch (DataIntegrityViolationException conflict) {
            // 다른 고객/기기에 등록된 endpoint를 자동 인수하지 않는다.
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
        AdminRealtimeService.changedFrom(adminRealtime);
        return new Mutation(true);
    }

    @Transactional
    public Mutation unsubscribe(long owner, UUID ref) {
        // OFF 이후에도 이전 구독 해제는 허용한다. 타 고객 기기는 변경/노출하지 않는다.
        Device device = lockOwned(owner,ref);
        if (device != null) {
            clearSubscription(device);
            jdbc.update("UPDATE push_client SET active=false WHERE device_id=?",device.id());
            AdminRealtimeService.changedFrom(adminRealtime);
            // 기기 OS 푸시만 해제한다. 급여 알림 동의 및 앱 내부 알림은 유지한다.
        }
        return new Mutation(true);
    }

    @Transactional
    public HeartbeatResult heartbeat(long owner, Heartbeat input) {
        if (!inAppEnabled()) return new HeartbeatResult(false,false,List.of());
        lockConsentOwner(owner);
        Device device = lockOrCreate(owner,input.deviceId());
        OffsetDateTime stamp = now();
        OffsetDateTime consentSince = notificationSince(owner,stamp,deliveryCutoff());
        OffsetDateTime since = later(consentSince,appNotBefore);
        boolean allowed = since != null;
        if (device.sealed() != null && !device.subscribed(stamp)) clearSubscription(device);
        int accepted = jdbc.update("""
                INSERT INTO push_client(device_id,client_ref,sequence,active,last_seen_at)
                SELECT ?,?,?,?,?
                WHERE EXISTS(SELECT 1 FROM push_client WHERE device_id=? AND client_ref=?)
                   OR (SELECT count(*) FROM push_client WHERE device_id=?
                         AND last_seen_at>=? - interval '24 hours') < ?
                ON CONFLICT(device_id,client_ref) DO UPDATE SET sequence=EXCLUDED.sequence,
                    active=EXCLUDED.active,last_seen_at=EXCLUDED.last_seen_at
                WHERE EXCLUDED.sequence > push_client.sequence
                """,device.id(),input.clientId(),input.sequence(),input.active(),stamp,
                device.id(),input.clientId(),device.id(),stamp,MAX_CLIENTS);
        // ACK는 이미 제시한 동일 고객·기기의 ID만 단조롭게 확정한다. 역순 상태 변경은 금지.
        for (UUID ack : input.acknowledgedNotificationIds().stream().distinct().toList()) {
            int changed=jdbc.update("""
                    UPDATE push_delivery SET state='ACKNOWLEDGED',finished_at=?
                    WHERE device_id=? AND public_id=? AND offered_client_ref IS NOT NULL
                        AND state IN ('OFFERED','CLAIMED')
                    """,stamp,device.id(),ack);
            if(changed>0) AdminRealtimeService.changedFrom(adminRealtime);
        }
        suppressObsolete(device,stamp,consentSince);
        if (!allowed) {
            suppress(device.id(),stamp);
            return new HeartbeatResult(false,device.subscribed(stamp),List.of());
        }
        if (accepted == 0 || !input.active()) return new HeartbeatResult(true,device.subscribed(stamp),List.of());
        materialize(device,stamp,since);
        List<Delivery> available = jdbc.query("""
                SELECT v.id,v.public_id FROM push_delivery v
                JOIN payday_notification n ON n.id=v.notification_id
                WHERE v.device_id=? AND n.user_id=? AND n.status='PENDING'
                    AND n.created_at>=? AND n.created_at>=? - interval '5 minutes' AND n.created_at<=?
                    AND (v.state='PENDING' OR (v.state='OFFERED' AND
                        (v.offered_client_ref=? OR NOT EXISTS(SELECT 1 FROM push_client c
                          WHERE c.device_id=v.device_id AND c.client_ref=v.offered_client_ref
                            AND c.active AND c.last_seen_at>=? - interval '15 seconds'))))
                ORDER BY n.created_at,v.id LIMIT 1
                """,DELIVERY,device.id(),owner,since,stamp,stamp,input.clientId(),stamp);
        if (available.isEmpty()) return new HeartbeatResult(true,device.subscribed(stamp),List.of());
        Delivery item = available.getFirst();
        jdbc.update("""
                UPDATE push_delivery SET state='OFFERED',offered_client_ref=? WHERE id=?
                """,input.clientId(),item.id());
        return new HeartbeatResult(true,device.subscribed(stamp),
                List.of(new SalaryNotification(item.ref(),"SALARY_DEPOSIT")));
    }

    private void materialize(Device device, OffsetDateTime stamp, OffsetDateTime since) {
        jdbc.update("""
                INSERT INTO push_delivery(notification_id,device_id,public_id,state,created_at)
                SELECT n.id,d.id,gen_random_uuid(),'PENDING',?
                FROM payday_notification n JOIN push_device d ON d.user_id=n.user_id
                WHERE d.id=? AND d.user_id=? AND n.status='PENDING'
                    AND n.created_at>=d.created_at AND n.created_at>=?
                    AND n.created_at>=? - interval '5 minutes' AND n.created_at<=?
                ON CONFLICT(notification_id,device_id) DO NOTHING
                """,stamp,device.id(),device.owner(),since,stamp,stamp);
    }

    private void suppress(long device, OffsetDateTime stamp) {
        jdbc.update("""
                UPDATE push_delivery SET state='SUPPRESSED',finished_at=? WHERE device_id=?
                    AND state IN ('PENDING','OFFERED','CLAIMED')
                """,stamp,device);
    }

    /** 한 기기를 잠근 뒤 발송권을 확정한다. 양쪽 WAS에서 동일 행을 동시에 잡지 않는다. */
    @Transactional
    public ClaimAttempt claimNext() {
        if (!enabled()) return ClaimAttempt.noWork();
        OffsetDateTime stamp = now();
        List<Device> devices = jdbc.query("""
                SELECT d.* FROM push_device d JOIN users u ON u.id=d.user_id
                WHERE d.sealed_subscription IS NOT NULL AND d.subscribed_at IS NOT NULL
                    AND (d.expires_at IS NULL OR d.expires_at>?)
                    AND EXISTS(SELECT 1 FROM payday_setting s WHERE s.user_id=d.user_id
                        AND s.salary_notification_enabled IS TRUE)
                    AND NOT EXISTS(SELECT 1 FROM push_client c WHERE c.device_id=d.id
                        AND c.active AND c.last_seen_at>=? - interval '15 seconds')
                    AND EXISTS(SELECT 1 FROM payday_notification n
                        WHERE n.user_id=d.user_id AND n.status='PENDING'
                            AND n.created_at>=d.created_at AND n.created_at>=d.subscribed_at
                            AND n.created_at>=? AND n.created_at>=? - interval '5 minutes'
                            AND n.created_at<=? AND NOT EXISTS(SELECT 1 FROM push_delivery v
                                WHERE v.notification_id=n.id AND v.device_id=d.id
                                  AND v.state NOT IN ('PENDING','OFFERED')))
                ORDER BY d.id LIMIT 1 FOR UPDATE OF
                """ + (terms.enforced() ? " u " : " d ") + "SKIP LOCKED",DEVICE,stamp,stamp,notBefore,stamp,stamp);
        if (devices.isEmpty()) return ClaimAttempt.noWork();
        Device device = devices.getFirst();
        if (terms.enforced()) {
            // 위에서 고객 행을 먼저 잠갔다. OFF의 기존 기기 SKIP LOCKED 경로는 유지한다.
            device = lockOwned(device.owner(),device.ref());
            if (device == null) return ClaimAttempt.skipped();
        }
        stamp = now();
        OffsetDateTime consentSince = notificationSince(device.owner(),stamp,deliveryCutoff());
        OffsetDateTime since = later(consentSince,notBefore);
        suppressObsolete(device,stamp,consentSince);
        if (!device.subscribed(stamp) || since == null || active(device.id(),stamp))
            return ClaimAttempt.skipped();
        materialize(device,stamp,since);
        List<Delivery> pending = jdbc.query("""
                SELECT v.id,v.public_id FROM push_delivery v JOIN payday_notification n ON n.id=v.notification_id
                WHERE v.device_id=? AND n.user_id=? AND v.state IN ('PENDING','OFFERED')
                    AND n.status='PENDING' AND n.created_at>=? AND n.created_at>=?
                    AND n.created_at>=? - interval '5 minutes' AND n.created_at<=?
                ORDER BY n.created_at,v.id LIMIT 1
                """,DELIVERY,device.id(),device.owner(),device.subscribedAt(),since,stamp,stamp);
        if (pending.isEmpty()) return ClaimAttempt.skipped();
        Delivery delivery = pending.getFirst();
        jdbc.update("UPDATE push_delivery SET state='CLAIMED',claimed_at=? WHERE id=?",stamp,delivery.id());
        return ClaimAttempt.acquired(new Claim(delivery.id(),delivery.ref(),device,stamp));
    }

    private boolean active(long device, OffsetDateTime stamp) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM push_client WHERE device_id=? AND active
                    AND last_seen_at>=? - interval '15 seconds')
                """,Boolean.class,device,stamp));
    }

    /** 외부 전송 직전 다시 확인하고 SENDING을 커밋한다. 이후 불명확한 요청은 재전송하지 않는다. */
    @Transactional
    public boolean beginSend(Claim claim) {
        lockConsentOwner(claim.device().owner());
        Device current = lockOwned(claim.device().owner(),claim.device().ref());
        if (current == null) return false;
        OffsetDateTime stamp = now();
        OffsetDateTime since = enabled() ? notificationSince(current.owner(),stamp,notBefore) : null;
        boolean fresh = since != null && Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM push_delivery v JOIN payday_notification n ON n.id=v.notification_id
                    WHERE v.id=? AND v.device_id=? AND n.user_id=? AND n.status='PENDING'
                      AND n.created_at>=? AND n.created_at>=? - interval '5 minutes' AND n.created_at<=?)
                """,Boolean.class,claim.deliveryId(),current.id(),current.owner(),since,stamp,stamp));
        if (!enabled() || !fresh) {
            jdbc.update("""
                    UPDATE push_delivery SET state='SUPPRESSED',finished_at=?
                    WHERE id=? AND device_id=? AND state='CLAIMED' AND claimed_at=?
                    """,stamp,claim.deliveryId(),current.id(),claim.at());
            return false;
        }
        if (active(current.id(),stamp) || !current.subscribed(stamp)
                || !Objects.equals(current.sealed(),claim.device().sealed())) {
            jdbc.update("""
                    UPDATE push_delivery SET state=CASE WHEN offered_client_ref IS NULL THEN 'PENDING' ELSE 'OFFERED' END,
                        claimed_at=NULL WHERE id=? AND device_id=? AND state='CLAIMED' AND claimed_at=?
                    """,claim.deliveryId(),current.id(),claim.at());
            return false;
        }
        return jdbc.update("""
                UPDATE push_delivery SET state='SENDING' WHERE id=? AND device_id=?
                    AND state='CLAIMED' AND claimed_at=?
                """,claim.deliveryId(),current.id(),claim.at()) == 1;
    }

    @Transactional
    public void finish(Claim claim, PushTransport.Outcome outcome) {
        Device current = lockOwned(claim.device().owner(),claim.device().ref());
        if (current == null) return;
        OffsetDateTime stamp = now();
        String state = switch (outcome) {
            case SENT -> "SENT";
            case EXPIRED, FAILED -> "FAILED";
            case UNKNOWN -> "UNKNOWN";
        };
        int changed = jdbc.update("""
                UPDATE push_delivery SET state=?,finished_at=? WHERE id=? AND device_id=?
                    AND state='SENDING' AND claimed_at=?
                """,state,stamp,claim.deliveryId(),current.id(),claim.at());
        if (changed == 1 && outcome == PushTransport.Outcome.EXPIRED
                && Objects.equals(current.sealed(),claim.device().sealed())) clearSubscription(current);
        if(changed>0) AdminRealtimeService.changedFrom(adminRealtime);
    }

    /** 오래된 발송권은 불명 처리한다. 이미 네트워크에 제출됐을 수 있어 재시도하지 않는다. */
    @Transactional
    public void sweep() {
        if (!deliveryEnabled()) return;
        OffsetDateTime stamp = now();
        jdbc.update("""
                UPDATE push_device SET endpoint_hash=NULL,sealed_subscription=NULL,subscribed_at=NULL,expires_at=NULL
                WHERE id IN (SELECT id FROM push_device WHERE expires_at<=? ORDER BY id
                    LIMIT 100 FOR UPDATE SKIP LOCKED)
                """,stamp);
        jdbc.update("""
                UPDATE push_delivery SET state='UNKNOWN',finished_at=?
                WHERE id IN (SELECT id FROM push_delivery WHERE state IN ('CLAIMED','SENDING')
                    AND claimed_at<? - interval '60 seconds' ORDER BY id LIMIT 100 FOR UPDATE SKIP LOCKED)
                """,stamp,stamp);
        jdbc.update("""
                UPDATE push_delivery SET state='SUPPRESSED',finished_at=?
                WHERE id IN (SELECT v.id FROM push_delivery v JOIN payday_notification n ON n.id=v.notification_id
                    WHERE v.state IN ('PENDING','OFFERED') AND n.created_at<? - interval '5 minutes'
                    ORDER BY v.id LIMIT 100 FOR UPDATE OF v SKIP LOCKED)
                """,stamp,stamp);
        // 기존 알림의 요약 상태는 새 알림의 5분 창이 닫힌 후에만 확정한다.
        // 기기별 발송 결과가 원본이며 SENT는 공급자 수락/앱 ACK이지 OS 표시 보장이 아니다.
        jdbc.update("""
                UPDATE payday_notification n SET
                  status=CASE WHEN EXISTS(SELECT 1 FROM push_delivery v WHERE v.notification_id=n.id
                        AND v.state IN ('SENT','ACKNOWLEDGED')) THEN 'SENT'
                    WHEN EXISTS(SELECT 1 FROM push_delivery v WHERE v.notification_id=n.id
                        AND v.state IN ('FAILED','UNKNOWN')) THEN 'FAILED' ELSE 'SUPPRESSED' END,
                  sent_at=(SELECT min(v.finished_at) FROM push_delivery v WHERE v.notification_id=n.id
                        AND v.state IN ('SENT','ACKNOWLEDGED'))
                WHERE n.id IN (SELECT p.id FROM payday_notification p WHERE p.status='PENDING'
                    AND p.created_at>=? AND p.created_at<? - interval '5 minutes'
                    AND (? OR EXISTS(SELECT 1 FROM push_delivery e WHERE e.notification_id=p.id))
                    AND NOT EXISTS(SELECT 1 FROM push_delivery v WHERE v.notification_id=p.id
                        AND v.state IN ('PENDING','OFFERED','CLAIMED','SENDING'))
                    ORDER BY p.id LIMIT 100 FOR UPDATE OF p SKIP LOCKED)
                """,deliveryCutoff(),stamp,enabled()||fixedAppCutoff);
    }
}
