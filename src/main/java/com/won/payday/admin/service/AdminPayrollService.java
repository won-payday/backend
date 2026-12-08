package com.won.payday.admin.service;

import com.won.payday.admin.dto.AdminDtos.*;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.notification.service.PushService;
import com.won.payday.payday.service.DemoPayrollDepositService;
import com.won.payday.payday.service.PendingPayrollSource;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * 운영 권한은 SecurityConfig의 별도 역할로 제한. 승인된 고객/원천만 기존 입금 엔진에 위임한다.
 * 배치 전체에 금융 트랜잭션을 걸지 않으며 고객별 서비스 호출이 끝난 뒤 결과를 조합한다.
 */
@Service
public class AdminPayrollService {
    private static final Logger LOG = LoggerFactory.getLogger(AdminPayrollService.class);
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final AdminAccess access;
    private final JdbcTemplate jdbc;
    private final PendingPayrollSource pending;
    private final DemoPayrollDepositService deposits;
    private final PushService push;
    private final boolean studentTargets;

    @org.springframework.beans.factory.annotation.Autowired
    public AdminPayrollService(AdminAccess access, JdbcTemplate jdbc, PendingPayrollSource pending,
                               DemoPayrollDepositService deposits, PushService push,
                               @org.springframework.beans.factory.annotation.Value("${app.admin.student-targets-enabled:false}") boolean studentTargets) {
        this.access=access;this.jdbc=jdbc;this.pending=pending;this.deposits=deposits;this.push=push;
        this.studentTargets=studentTargets;
    }

    public AdminPayrollService(AdminAccess access,JdbcTemplate jdbc,PendingPayrollSource pending,
                               DemoPayrollDepositService deposits,PushService push) {
        this(access,jdbc,pending,deposits,push,false);
    }

    record Target(long owner, String loginId, String role, String persona, String ref, long amountKrw) {
        @Override public String toString() { return "AdminTarget[REDACTED]"; }
    }
    record Ticket(UUID operationId, String date, long expiresAt, List<Target> targets) {
        @Override public String toString() { return "AdminTicket[REDACTED]"; }
    }
    private record Customer(long owner, String loginId, boolean active, OffsetDateTime seen, boolean online,
                            String setup, Boolean consent, boolean subscribed) {}
    private record Checked(Candidate candidate, Target target) {}

    public Session session() {
        access.requireActive();
        return new Session(true, access.expiresAt());
    }

    private OffsetDateTime stamp() {
        return jdbc.queryForObject("SELECT clock_timestamp()", (rs,n) -> rs.getObject(1,OffsetDateTime.class));
    }

    private static LocalDate day(OffsetDateTime stamp) { return stamp.atZoneSameInstant(KST).toLocalDate(); }
    private static String userId(long owner) { return "user_" + owner; }
    private static long ownerId(String id) {
        if (id == null || !id.matches("user_[1-9][0-9]{0,18}")) throw invalid();
        try { return Long.parseLong(id.substring(5)); }
        catch (NumberFormatException e) { throw invalid(); }
    }

    /** 승인 행사 내 신규 STU의 P01 입금 전 약정·소유 금융 원천을 확인한 경우만 상세/지급 대상으로 포함. */
    private Map<Long,AdminAccess.Approved> approved(LocalDate date) {
        var fixed=access.approved();
        if(!studentTargets)return fixed;
        var combined=new java.util.LinkedHashMap<Long,AdminAccess.Approved>(fixed);
        var from=OffsetDateTime.ofInstant(java.time.Instant.ofEpochSecond(access.startsAt()),KST);
        var until=OffsetDateTime.ofInstant(java.time.Instant.ofEpochSecond(access.expiresAt()),KST);
        String suffix="%-PRECREDIT-V1-"+date.toString().replace("-","");
        var students=jdbc.query("""
                SELECT u.id,u.login_id FROM users u
                WHERE u.login_id ~ '^STU[A-Z0-9]{1,7}
        access.requireActive();
        if (size < 1 || size > 50) throw invalid();
        long after = cursor == null ? 0 : ownerId(cursor);
        OffsetDateTime now = stamp();
        boolean presence = push.inAppEnabled();
        long registered = jdbc.queryForObject("SELECT count(*) FROM users",Long.class);
        Long online = presence ? jdbc.queryForObject("""
                SELECT count(DISTINCT d.user_id) FROM push_device d JOIN push_client c ON c.device_id=d.id
                WHERE c.active AND c.last_seen_at>=? - interval '15 seconds' AND c.last_seen_at<=?
                """,Long.class,now,now) : null;
        // 전체 고객은 위 두 집계에만 포함한다. 상세 조회는 승인된 활성 owner/login 조합만 SQL에서 제한한다.
        // 승인되지 않은 고객의 id/접속/동의/설정/구독을 조회 페이지에 전달하지 않는다.
        var mappings=approved(day(now));
        if(mappings.isEmpty()) return new UserPage(registered,online,presence,now,null,List.of());
        String pairs=String.join(",",java.util.Collections.nCopies(mappings.size(),"(?,?)"));
        var args=new ArrayList<Object>();
        args.add(now);args.add(now);args.add(now);args.add(after);
        for(var approved:mappings.values()){
            args.add(approved.owner());args.add(approved.loginId());
        }
        args.add(size+1);
        // setupEvidence는 최신 완료 증빙의 존재이며 현재 금융 원천 검증을 대신하지 않는다.
        List<Customer> rows = jdbc.query("""
                SELECT u.id,u.login_id,(u.password_hash ~ '^[$]2[aby][$]12[$][./A-Za-z0-9]{53}$') AS active,
                       h.last_seen,coalesce(h.online,false) AS online,
                       CASE WHEN j.id IS NULL THEN 'NOT_RECORDED'
                            WHEN j.payload_json->'completed'='true'::jsonb THEN 'RECORDED_COMPLETE'
                            WHEN j.payload_json->'completed'='false'::jsonb THEN 'RECORDED_INCOMPLETE'
                            ELSE 'UNKNOWN' END AS setup,
                       s.salary_notification_enabled,
                       EXISTS(SELECT 1 FROM push_device p WHERE p.user_id=u.id AND p.sealed_subscription IS NOT NULL
                             AND p.subscribed_at IS NOT NULL AND (p.expires_at IS NULL OR p.expires_at>?)) AS subscribed
                FROM users u
                LEFT JOIN payday_setting s ON s.user_id=u.id
                LEFT JOIN LATERAL (
                  SELECT id,payload_json FROM finance_access_request WHERE user_id=u.id AND operation='ONBOARDING'
                  ORDER BY id DESC LIMIT 1
                ) j ON true
                LEFT JOIN LATERAL (
                  SELECT max(c.last_seen_at) AS last_seen,
                         bool_or(c.active AND c.last_seen_at>=? - interval '15 seconds' AND c.last_seen_at<=?) AS online
                  FROM push_device d JOIN push_client c ON c.device_id=d.id WHERE d.user_id=u.id
                ) h ON true
                WHERE u.id>? AND u.password_hash ~ '^[$]2[aby][$]12[$][./A-Za-z0-9]{53}$'
                  AND (u.id,u.login_id) IN (%s)
                ORDER BY u.id LIMIT ?
                """.formatted(pairs),(rs,n)->new Customer(rs.getLong("id"),rs.getString("login_id"),rs.getBoolean("active"),
                        rs.getObject("last_seen",OffsetDateTime.class),rs.getBoolean("online"),rs.getString("setup"),
                        rs.getObject("salary_notification_enabled",Boolean.class),rs.getBoolean("subscribed")),
                args.toArray());
        LocalDate businessDay=day(now);
        var result=new ArrayList<UserRow>();
        for(Customer row:rows.stream().limit(size).toList()) {
            var approved=mappings.get(row.owner());
            // DB가 예상 승인 조합 외의 결과를 반환하면 전체 조회를 fail closed한다.
            if(approved==null || !row.active() || !approved.loginId().equals(row.loginId()))
                throw new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
            String role=approved.role();
            String persona=approved.persona();
            var plan=source(approved,businessDay);
            String state=plan==null?"NO_APPROVED_SOURCE":"CHECK_REQUIRED";
            Long amount=null;
            String notification="NOT_APPLICABLE";
            if(plan!=null) {
                amount=plan.amountKrw();
                if(recorded(row.owner(),plan)) {
                    state="PAID_RECORDED";
                    notification=notification(row.owner(),plan.depositRef());
                }
            }
            String status=!presence||row.seen()==null||row.seen().isAfter(now)?"UNKNOWN":row.online()?"ONLINE":
                    row.seen().isAfter(now.minusSeconds(60))?"RECENT":"OFFLINE";
            result.add(new UserRow(userId(row.owner()), approved.loginId(),
                    role,persona,row.active(),status,presence?row.seen():null,row.setup(),row.consent(),row.subscribed(),state,amount,notification));
        }
        return new UserPage(registered,online,presence,now,rows.size()>size?result.getLast().userId():null,List.copyOf(result));
    }

    private boolean recorded(long owner,PendingPayrollSource.Pending plan) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM bank_transaction t JOIN bank_account b ON b.id=t.account_id
                WHERE b.user_id=? AND b.source_account_key=? AND t.source_row_key=? AND t.external_txn_id=?
                  AND t.category='SALARY' AND t.amount=? AND t.trans_date=?
                  AND EXISTS(SELECT 1 FROM payroll_event_receipt e WHERE e.salary_ref=? AND e.match_state='MATCHED'))
                """,Boolean.class,owner,plan.accountRef(),plan.depositRef(),plan.depositRef(),plan.amountKrw(),
                plan.date(),plan.depositRef()));
    }

    private PendingPayrollSource.Pending source(AdminAccess.Approved a,LocalDate date) {
        var found=pending.forAdminOwner(date,a.owner(),a.loginId()).stream().filter(p->p.persona().equals(a.persona())
                && Boolean.TRUE.equals(jdbc.queryForObject("""
                        SELECT EXISTS(SELECT 1 FROM bank_account b JOIN users u ON u.id=b.user_id
                        WHERE b.user_id=? AND u.login_id=? AND b.institution_code='0010001' AND b.source_account_key=?
                        AND u.password_hash ~ '^[$]2[aby][$]12[$][./A-Za-z0-9]{53}$')
                        """,Boolean.class,a.owner(),a.loginId(),p.accountRef()))).toList();
        return found.size()==1?found.getFirst():null;
    }

    public Preview preview(PreviewInput request) {
        access.requireActive();
        if(request==null||request.scope()==null||request.userIds()==null||request.userIds().size()>50)throw invalid();
        LocalDate date=day(stamp());
        Map<Long,AdminAccess.Approved> approved=approved(date);
        List<Long> selected=request.userIds().stream().map(AdminPayrollService::ownerId).toList();
        if(new HashSet<>(selected).size()!=selected.size()
                || request.scope()==Scope.ALL&&!selected.isEmpty()
                || request.scope()==Scope.SELECTED&&selected.isEmpty())throw invalid();
        List<Long> owners=request.scope()==Scope.ALL?approved.keySet().stream().sorted().toList():selected;
        var candidates=new ArrayList<Candidate>();
        var targets=new ArrayList<Target>();
        for(long owner:owners) {
            Checked checked=check(owner,approved.get(owner),date);
            candidates.add(checked.candidate());
            if(checked.target()!=null)targets.add(checked.target());
        }
        long expiry=Math.min(access.now()+120,access.expiresAt());
        UUID operation=UUID.randomUUID();
        String ticket=targets.isEmpty()?null:access.seal(JSON.writeValueAsBytes(new Ticket(operation,date.toString(),expiry,List.copyOf(targets))));
        return new Preview(operation,date.toString(),expiry,List.copyOf(candidates),targets.size(),ticket);
    }

    private Checked check(long owner,AdminAccess.Approved a,LocalDate date) {
        if(a==null)return excluded(owner,null,"NOT_APPROVED","NOT_APPROVED",null);
        try {
            var plan=source(a,date);
            if(plan==null)return excluded(owner,a,"NO_APPROVED_SOURCE","NO_APPROVED_SOURCE",null);
            var result=deposits.adminPreview(date,plan.depositRef(),owner,a.loginId());
            if(!"READY".equals(result.state()))
                return excluded(owner,a,"ALREADY_PAID","ALREADY_PAID",result.amountKrw());
            return new Checked(new Candidate(userId(owner),a.role(),a.persona(),"READY",null,result.amountKrw()),
                    new Target(owner,a.loginId(),a.role(),a.persona(),plan.depositRef(),result.amountKrw()));
        } catch(BusinessException rejected) {
            return excluded(owner,a,"BLOCKED",rejected.getErrorCode().getCode(),null);
        } catch(RuntimeException unavailable) {
            return excluded(owner,a,"UNKNOWN","CHECK_UNAVAILABLE",null);
        }
    }

    private static Checked excluded(long owner,AdminAccess.Approved a,String state,String reason,Long amount) {
        return new Checked(new Candidate(userId(owner),a==null?"UNVERIFIED":a.role(),
                a==null?null:a.persona(),state,reason,amount),null);
    }

    public BatchResult confirm(String signed) {
        access.requireActive();
        Ticket ticket;
        try { ticket=JSON.readValue(access.open(signed),Ticket.class); }
        catch(RuntimeException invalid) { throw invalid(); }
        if(ticket==null||ticket.operationId()==null||ticket.targets()==null||ticket.targets().isEmpty()
                ||ticket.targets().size()>50||ticket.expiresAt()<=access.now()||ticket.expiresAt()>access.expiresAt()
                ||!day(stamp()).toString().equals(ticket.date())
                ||ticket.targets().stream().anyMatch(java.util.Objects::isNull)
                ||ticket.targets().stream().map(Target::owner).distinct().count()!=ticket.targets().size())
            throw invalid();
        LocalDate date=LocalDate.parse(ticket.date());
        var results=new ArrayList<Payment>();
        for(Target target:ticket.targets()) {
            Payment result=pay(ticket,date,target);
            results.add(result);
            // 운영 결과와 식별자만 기록. 원문 자격/로그인 ID/회사/잔액/계좌/예외 메시지 미기록.
            LOG.info("PAYDAY_ADMIN_PAYROLL operation={} user={} state={} reason={}",
                    ticket.operationId(),userId(target.owner()),result.state(),result.reason());
        }
        return new BatchResult(ticket.operationId(),ticket.date(),List.copyOf(results));
    }

    private Payment pay(Ticket ticket,LocalDate date,Target target) {
        String id=userId(target.owner());
        if(!access.active()||ticket.expiresAt()<=access.now())
            return new Payment(id,"BLOCKED","PREVIEW_EXPIRED",null,null,null,"NOT_APPLICABLE");
        DemoPayrollDepositService.Deposit result;
        try {
            var a=approved(date).get(target.owner());
            if(a==null||!a.loginId().equals(target.loginId())||!a.persona().equals(target.persona())||!a.role().equals(target.role()))
                return new Payment(id,"BLOCKED","NOT_APPROVED",null,null,null,"NOT_APPLICABLE");
            var plan=source(a,date);
            if(plan==null||!plan.depositRef().equals(target.ref())||plan.amountKrw()!=target.amountKrw())
                return new Payment(id,"BLOCKED","SOURCE_CHANGED",null,null,null,"NOT_APPLICABLE");
            // 각 호출은 Spring 프록시의 독립 트랜잭션. 같은 급여 참조 재시도는 원장/이벤트 키로 멱등 처리.
            result=deposits.adminDeposit(date,target.ref(),target.owner(),target.loginId());
        } catch(BusinessException rejected) {
            return new Payment(id,"BLOCKED",rejected.getErrorCode().getCode(),null,null,null,"NOT_APPLICABLE");
        } catch(RuntimeException uncertain) {
            return new Payment(id,"UNKNOWN","VERIFY_BEFORE_RETRY",null,null,null,"UNKNOWN");
        }
        String status;
        try { status=notification(target.owner(),result.salaryId()); }
        catch(RuntimeException uncertain) { status="UNKNOWN"; }
        return new Payment(id,result.state(),null,result.amountKrw(),result.salaryId(),result.creditedAt(),status);
    }

    private String notification(long owner,String ref) {
        var states=jdbc.queryForList("""
                SELECT CASE
                    WHEN n.id IS NULL THEN CASE WHEN s.salary_notification_enabled IS NOT TRUE THEN 'NOT_OPTED_IN' ELSE 'NOT_CREATED' END
                    WHEN EXISTS(SELECT 1 FROM push_delivery d WHERE d.notification_id=n.id AND d.state='ACKNOWLEDGED') THEN 'APP_ACKNOWLEDGED'
                    WHEN EXISTS(SELECT 1 FROM push_delivery d WHERE d.notification_id=n.id AND d.state='SENT') THEN 'OS_PROVIDER_ACCEPTED'
                    WHEN n.status='PENDING' AND n.created_at<? - interval '5 minutes' THEN 'EXPIRED_UNCONFIRMED'
                    WHEN n.status='PENDING' THEN 'PENDING'
                    WHEN n.status='FAILED' THEN 'FAILED_OR_UNKNOWN'
                    WHEN n.status='SUPPRESSED' THEN 'SUPPRESSED'
                    ELSE 'UNKNOWN' END
                FROM bank_transaction t JOIN bank_account b ON b.id=t.account_id
                LEFT JOIN payday_setting s ON s.user_id=b.user_id
                LEFT JOIN payday_notification n ON n.deposit_txn_id=t.id AND n.user_id=b.user_id
                WHERE b.user_id=? AND t.source_row_key=?
                """,String.class,stamp(),owner,ref);
        return states.size()==1?states.getFirst():"UNKNOWN";
    }

    private static BusinessException invalid() { return new BusinessException(ErrorCode.INVALID_INPUT); }
}

                  AND u.created_at>=? AND u.created_at<?
                  AND u.password_hash ~ '^[$]2[aby][$]12[$][./A-Za-z0-9]{53}
        access.requireActive();
        if (size < 1 || size > 50) throw invalid();
        long after = cursor == null ? 0 : ownerId(cursor);
        OffsetDateTime now = stamp();
        boolean presence = push.inAppEnabled();
        long registered = jdbc.queryForObject("SELECT count(*) FROM users",Long.class);
        Long online = presence ? jdbc.queryForObject("""
                SELECT count(DISTINCT d.user_id) FROM push_device d JOIN push_client c ON c.device_id=d.id
                WHERE c.active AND c.last_seen_at>=? - interval '15 seconds' AND c.last_seen_at<=?
                """,Long.class,now,now) : null;
        // 전체 고객은 위 두 집계에만 포함한다. 상세 조회는 승인된 활성 owner/login 조합만 SQL에서 제한한다.
        // 승인되지 않은 고객의 id/접속/동의/설정/구독을 조회 페이지에 전달하지 않는다.
        var mappings=access.approved();
        if(mappings.isEmpty()) return new UserPage(registered,online,presence,now,null,List.of());
        String pairs=String.join(",",java.util.Collections.nCopies(mappings.size(),"(?,?)"));
        var args=new ArrayList<Object>();
        args.add(now);args.add(now);args.add(now);args.add(after);
        for(var approved:mappings.values()){
            args.add(approved.owner());args.add(approved.loginId());
        }
        args.add(size+1);
        // setupEvidence는 최신 완료 증빙의 존재이며 현재 금융 원천 검증을 대신하지 않는다.
        List<Customer> rows = jdbc.query("""
                SELECT u.id,u.login_id,(u.password_hash ~ '^[$]2[aby][$]12[$][./A-Za-z0-9]{53}$') AS active,
                       h.last_seen,coalesce(h.online,false) AS online,
                       CASE WHEN j.id IS NULL THEN 'NOT_RECORDED'
                            WHEN j.payload_json->'completed'='true'::jsonb THEN 'RECORDED_COMPLETE'
                            WHEN j.payload_json->'completed'='false'::jsonb THEN 'RECORDED_INCOMPLETE'
                            ELSE 'UNKNOWN' END AS setup,
                       s.salary_notification_enabled,
                       EXISTS(SELECT 1 FROM push_device p WHERE p.user_id=u.id AND p.sealed_subscription IS NOT NULL
                             AND p.subscribed_at IS NOT NULL AND (p.expires_at IS NULL OR p.expires_at>?)) AS subscribed
                FROM users u
                LEFT JOIN payday_setting s ON s.user_id=u.id
                LEFT JOIN LATERAL (
                  SELECT id,payload_json FROM finance_access_request WHERE user_id=u.id AND operation='ONBOARDING'
                  ORDER BY id DESC LIMIT 1
                ) j ON true
                LEFT JOIN LATERAL (
                  SELECT max(c.last_seen_at) AS last_seen,
                         bool_or(c.active AND c.last_seen_at>=? - interval '15 seconds' AND c.last_seen_at<=?) AS online
                  FROM push_device d JOIN push_client c ON c.device_id=d.id WHERE d.user_id=u.id
                ) h ON true
                WHERE u.id>? AND u.password_hash ~ '^[$]2[aby][$]12[$][./A-Za-z0-9]{53}$'
                  AND (u.id,u.login_id) IN (%s)
                ORDER BY u.id LIMIT ?
                """.formatted(pairs),(rs,n)->new Customer(rs.getLong("id"),rs.getString("login_id"),rs.getBoolean("active"),
                        rs.getObject("last_seen",OffsetDateTime.class),rs.getBoolean("online"),rs.getString("setup"),
                        rs.getObject("salary_notification_enabled",Boolean.class),rs.getBoolean("subscribed")),
                args.toArray());
        LocalDate businessDay=day(now);
        var result=new ArrayList<UserRow>();
        for(Customer row:rows.stream().limit(size).toList()) {
            var approved=mappings.get(row.owner());
            // DB가 예상 승인 조합 외의 결과를 반환하면 전체 조회를 fail closed한다.
            if(approved==null || !row.active() || !approved.loginId().equals(row.loginId()))
                throw new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
            String role=approved.role();
            String persona=approved.persona();
            var plan=source(approved,businessDay);
            String state=plan==null?"NO_APPROVED_SOURCE":"CHECK_REQUIRED";
            Long amount=null;
            String notification="NOT_APPLICABLE";
            if(plan!=null) {
                amount=plan.amountKrw();
                if(recorded(row.owner(),plan)) {
                    state="PAID_RECORDED";
                    notification=notification(row.owner(),plan.depositRef());
                }
            }
            String status=!presence||row.seen()==null||row.seen().isAfter(now)?"UNKNOWN":row.online()?"ONLINE":
                    row.seen().isAfter(now.minusSeconds(60))?"RECENT":"OFFLINE";
            result.add(new UserRow(userId(row.owner()), approved.loginId(),
                    role,persona,row.active(),status,presence?row.seen():null,row.setup(),row.consent(),row.subscribed(),state,amount,notification));
        }
        return new UserPage(registered,online,presence,now,rows.size()>size?result.getLast().userId():null,List.copyOf(result));
    }

    private boolean recorded(long owner,PendingPayrollSource.Pending plan) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM bank_transaction t JOIN bank_account b ON b.id=t.account_id
                WHERE b.user_id=? AND b.source_account_key=? AND t.source_row_key=? AND t.external_txn_id=?
                  AND t.category='SALARY' AND t.amount=? AND t.trans_date=?
                  AND EXISTS(SELECT 1 FROM payroll_event_receipt e WHERE e.salary_ref=? AND e.match_state='MATCHED'))
                """,Boolean.class,owner,plan.accountRef(),plan.depositRef(),plan.depositRef(),plan.amountKrw(),
                plan.date(),plan.depositRef()));
    }

    private PendingPayrollSource.Pending source(AdminAccess.Approved a,LocalDate date) {
        var found=pending.forAdminOwner(date,a.owner(),a.loginId()).stream().filter(p->p.persona().equals(a.persona())
                && Boolean.TRUE.equals(jdbc.queryForObject("""
                        SELECT EXISTS(SELECT 1 FROM bank_account b JOIN users u ON u.id=b.user_id
                        WHERE b.user_id=? AND u.login_id=? AND b.institution_code='0010001' AND b.source_account_key=?
                        AND u.password_hash ~ '^[$]2[aby][$]12[$][./A-Za-z0-9]{53}$')
                        """,Boolean.class,a.owner(),a.loginId(),p.accountRef()))).toList();
        return found.size()==1?found.getFirst():null;
    }

    public Preview preview(PreviewInput request) {
        access.requireActive();
        if(request==null||request.scope()==null||request.userIds()==null||request.userIds().size()>50)throw invalid();
        Map<Long,AdminAccess.Approved> approved=access.approved();
        List<Long> selected=request.userIds().stream().map(AdminPayrollService::ownerId).toList();
        if(new HashSet<>(selected).size()!=selected.size()
                || request.scope()==Scope.ALL&&!selected.isEmpty()
                || request.scope()==Scope.SELECTED&&selected.isEmpty())throw invalid();
        List<Long> owners=request.scope()==Scope.ALL?approved.keySet().stream().sorted().toList():selected;
        LocalDate date=day(stamp());
        var candidates=new ArrayList<Candidate>();
        var targets=new ArrayList<Target>();
        for(long owner:owners) {
            Checked checked=check(owner,approved.get(owner),date);
            candidates.add(checked.candidate());
            if(checked.target()!=null)targets.add(checked.target());
        }
        long expiry=Math.min(access.now()+120,access.expiresAt());
        UUID operation=UUID.randomUUID();
        String ticket=targets.isEmpty()?null:access.seal(JSON.writeValueAsBytes(new Ticket(operation,date.toString(),expiry,List.copyOf(targets))));
        return new Preview(operation,date.toString(),expiry,List.copyOf(candidates),targets.size(),ticket);
    }

    private Checked check(long owner,AdminAccess.Approved a,LocalDate date) {
        if(a==null)return excluded(owner,null,"NOT_APPROVED","NOT_APPROVED",null);
        try {
            var plan=source(a,date);
            if(plan==null)return excluded(owner,a,"NO_APPROVED_SOURCE","NO_APPROVED_SOURCE",null);
            var result=deposits.adminPreview(date,plan.depositRef(),owner,a.loginId());
            if(!"READY".equals(result.state()))
                return excluded(owner,a,"ALREADY_PAID","ALREADY_PAID",result.amountKrw());
            return new Checked(new Candidate(userId(owner),a.role(),a.persona(),"READY",null,result.amountKrw()),
                    new Target(owner,a.loginId(),a.role(),a.persona(),plan.depositRef(),result.amountKrw()));
        } catch(BusinessException rejected) {
            return excluded(owner,a,"BLOCKED",rejected.getErrorCode().getCode(),null);
        } catch(RuntimeException unavailable) {
            return excluded(owner,a,"UNKNOWN","CHECK_UNAVAILABLE",null);
        }
    }

    private static Checked excluded(long owner,AdminAccess.Approved a,String state,String reason,Long amount) {
        return new Checked(new Candidate(userId(owner),a==null?"UNVERIFIED":a.role(),
                a==null?null:a.persona(),state,reason,amount),null);
    }

    public BatchResult confirm(String signed) {
        access.requireActive();
        Ticket ticket;
        try { ticket=JSON.readValue(access.open(signed),Ticket.class); }
        catch(RuntimeException invalid) { throw invalid(); }
        if(ticket==null||ticket.operationId()==null||ticket.targets()==null||ticket.targets().isEmpty()
                ||ticket.targets().size()>50||ticket.expiresAt()<=access.now()||ticket.expiresAt()>access.expiresAt()
                ||!day(stamp()).toString().equals(ticket.date())
                ||ticket.targets().stream().anyMatch(java.util.Objects::isNull)
                ||ticket.targets().stream().map(Target::owner).distinct().count()!=ticket.targets().size())
            throw invalid();
        LocalDate date=LocalDate.parse(ticket.date());
        var results=new ArrayList<Payment>();
        for(Target target:ticket.targets()) {
            Payment result=pay(ticket,date,target);
            results.add(result);
            // 운영 결과와 식별자만 기록. 원문 자격/로그인 ID/회사/잔액/계좌/예외 메시지 미기록.
            LOG.info("PAYDAY_ADMIN_PAYROLL operation={} user={} state={} reason={}",
                    ticket.operationId(),userId(target.owner()),result.state(),result.reason());
        }
        return new BatchResult(ticket.operationId(),ticket.date(),List.copyOf(results));
    }

    private Payment pay(Ticket ticket,LocalDate date,Target target) {
        String id=userId(target.owner());
        if(!access.active()||ticket.expiresAt()<=access.now())
            return new Payment(id,"BLOCKED","PREVIEW_EXPIRED",null,null,null,"NOT_APPLICABLE");
        DemoPayrollDepositService.Deposit result;
        try {
            var a=access.approved().get(target.owner());
            if(a==null||!a.loginId().equals(target.loginId())||!a.persona().equals(target.persona())||!a.role().equals(target.role()))
                return new Payment(id,"BLOCKED","NOT_APPROVED",null,null,null,"NOT_APPLICABLE");
            var plan=source(a,date);
            if(plan==null||!plan.depositRef().equals(target.ref())||plan.amountKrw()!=target.amountKrw())
                return new Payment(id,"BLOCKED","SOURCE_CHANGED",null,null,null,"NOT_APPLICABLE");
            // 각 호출은 Spring 프록시의 독립 트랜잭션. 같은 급여 참조 재시도는 원장/이벤트 키로 멱등 처리.
            result=deposits.adminDeposit(date,target.ref(),target.owner(),target.loginId());
        } catch(BusinessException rejected) {
            return new Payment(id,"BLOCKED",rejected.getErrorCode().getCode(),null,null,null,"NOT_APPLICABLE");
        } catch(RuntimeException uncertain) {
            return new Payment(id,"UNKNOWN","VERIFY_BEFORE_RETRY",null,null,null,"UNKNOWN");
        }
        String status;
        try { status=notification(target.owner(),result.salaryId()); }
        catch(RuntimeException uncertain) { status="UNKNOWN"; }
        return new Payment(id,result.state(),null,result.amountKrw(),result.salaryId(),result.creditedAt(),status);
    }

    private String notification(long owner,String ref) {
        var states=jdbc.queryForList("""
                SELECT CASE
                    WHEN n.id IS NULL THEN CASE WHEN s.salary_notification_enabled IS NOT TRUE THEN 'NOT_OPTED_IN' ELSE 'NOT_CREATED' END
                    WHEN EXISTS(SELECT 1 FROM push_delivery d WHERE d.notification_id=n.id AND d.state='ACKNOWLEDGED') THEN 'APP_ACKNOWLEDGED'
                    WHEN EXISTS(SELECT 1 FROM push_delivery d WHERE d.notification_id=n.id AND d.state='SENT') THEN 'OS_PROVIDER_ACCEPTED'
                    WHEN n.status='PENDING' AND n.created_at<? - interval '5 minutes' THEN 'EXPIRED_UNCONFIRMED'
                    WHEN n.status='PENDING' THEN 'PENDING'
                    WHEN n.status='FAILED' THEN 'FAILED_OR_UNKNOWN'
                    WHEN n.status='SUPPRESSED' THEN 'SUPPRESSED'
                    ELSE 'UNKNOWN' END
                FROM bank_transaction t JOIN bank_account b ON b.id=t.account_id
                LEFT JOIN payday_setting s ON s.user_id=b.user_id
                LEFT JOIN payday_notification n ON n.deposit_txn_id=t.id AND n.user_id=b.user_id
                WHERE b.user_id=? AND t.source_row_key=?
                """,String.class,stamp(),owner,ref);
        return states.size()==1?states.getFirst():"UNKNOWN";
    }

    private static BusinessException invalid() { return new BusinessException(ErrorCode.INVALID_INPUT); }
}

                  AND EXISTS(SELECT 1 FROM bank_account b WHERE b.user_id=u.id AND b.institution_code='0010001'
                    AND b.source_account_key=concat('SG',u.id,'-P01-B001'))
                  AND EXISTS(SELECT 1 FROM loan l JOIN product_terms t ON t.id=l.applied_terms_id
                    WHERE l.user_id=u.id AND t.terms_version LIKE ? AND t.rules_json->>'source'='MOCK_CONTRACT')
                ORDER BY u.id LIMIT 51
                """,(rs,n)->new AdminAccess.Approved(rs.getLong(1),rs.getString(2),"STUDENT","P01"),from,until,suffix);
        for(var student:students) {
            var existing=combined.putIfAbsent(student.owner(),student);
            if(existing!=null&&!existing.equals(student))throw new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
        }
        // 기존 확인권 및 배치 상한을 넘기면 일부만 전체 지급했다고 표시하지 않는다.
        if(combined.size()>50)throw new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
        return Map.copyOf(combined);
    }

    public UserPage users(String cursor, int size) {
        access.requireActive();
        if (size < 1 || size > 50) throw invalid();
        long after = cursor == null ? 0 : ownerId(cursor);
        OffsetDateTime now = stamp();
        boolean presence = push.inAppEnabled();
        long registered = jdbc.queryForObject("SELECT count(*) FROM users",Long.class);
        Long online = presence ? jdbc.queryForObject("""
                SELECT count(DISTINCT d.user_id) FROM push_device d JOIN push_client c ON c.device_id=d.id
                WHERE c.active AND c.last_seen_at>=? - interval '15 seconds' AND c.last_seen_at<=?
                """,Long.class,now,now) : null;
        // 전체 고객은 위 두 집계에만 포함한다. 상세 조회는 승인된 활성 owner/login 조합만 SQL에서 제한한다.
        // 승인되지 않은 고객의 id/접속/동의/설정/구독을 조회 페이지에 전달하지 않는다.
        var mappings=access.approved();
        if(mappings.isEmpty()) return new UserPage(registered,online,presence,now,null,List.of());
        String pairs=String.join(",",java.util.Collections.nCopies(mappings.size(),"(?,?)"));
        var args=new ArrayList<Object>();
        args.add(now);args.add(now);args.add(now);args.add(after);
        for(var approved:mappings.values()){
            args.add(approved.owner());args.add(approved.loginId());
        }
        args.add(size+1);
        // setupEvidence는 최신 완료 증빙의 존재이며 현재 금융 원천 검증을 대신하지 않는다.
        List<Customer> rows = jdbc.query("""
                SELECT u.id,u.login_id,(u.password_hash ~ '^[$]2[aby][$]12[$][./A-Za-z0-9]{53}$') AS active,
                       h.last_seen,coalesce(h.online,false) AS online,
                       CASE WHEN j.id IS NULL THEN 'NOT_RECORDED'
                            WHEN j.payload_json->'completed'='true'::jsonb THEN 'RECORDED_COMPLETE'
                            WHEN j.payload_json->'completed'='false'::jsonb THEN 'RECORDED_INCOMPLETE'
                            ELSE 'UNKNOWN' END AS setup,
                       s.salary_notification_enabled,
                       EXISTS(SELECT 1 FROM push_device p WHERE p.user_id=u.id AND p.sealed_subscription IS NOT NULL
                             AND p.subscribed_at IS NOT NULL AND (p.expires_at IS NULL OR p.expires_at>?)) AS subscribed
                FROM users u
                LEFT JOIN payday_setting s ON s.user_id=u.id
                LEFT JOIN LATERAL (
                  SELECT id,payload_json FROM finance_access_request WHERE user_id=u.id AND operation='ONBOARDING'
                  ORDER BY id DESC LIMIT 1
                ) j ON true
                LEFT JOIN LATERAL (
                  SELECT max(c.last_seen_at) AS last_seen,
                         bool_or(c.active AND c.last_seen_at>=? - interval '15 seconds' AND c.last_seen_at<=?) AS online
                  FROM push_device d JOIN push_client c ON c.device_id=d.id WHERE d.user_id=u.id
                ) h ON true
                WHERE u.id>? AND u.password_hash ~ '^[$]2[aby][$]12[$][./A-Za-z0-9]{53}$'
                  AND (u.id,u.login_id) IN (%s)
                ORDER BY u.id LIMIT ?
                """.formatted(pairs),(rs,n)->new Customer(rs.getLong("id"),rs.getString("login_id"),rs.getBoolean("active"),
                        rs.getObject("last_seen",OffsetDateTime.class),rs.getBoolean("online"),rs.getString("setup"),
                        rs.getObject("salary_notification_enabled",Boolean.class),rs.getBoolean("subscribed")),
                args.toArray());
        LocalDate businessDay=day(now);
        var result=new ArrayList<UserRow>();
        for(Customer row:rows.stream().limit(size).toList()) {
            var approved=mappings.get(row.owner());
            // DB가 예상 승인 조합 외의 결과를 반환하면 전체 조회를 fail closed한다.
            if(approved==null || !row.active() || !approved.loginId().equals(row.loginId()))
                throw new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
            String role=approved.role();
            String persona=approved.persona();
            var plan=source(approved,businessDay);
            String state=plan==null?"NO_APPROVED_SOURCE":"CHECK_REQUIRED";
            Long amount=null;
            String notification="NOT_APPLICABLE";
            if(plan!=null) {
                amount=plan.amountKrw();
                if(recorded(row.owner(),plan)) {
                    state="PAID_RECORDED";
                    notification=notification(row.owner(),plan.depositRef());
                }
            }
            String status=!presence||row.seen()==null||row.seen().isAfter(now)?"UNKNOWN":row.online()?"ONLINE":
                    row.seen().isAfter(now.minusSeconds(60))?"RECENT":"OFFLINE";
            result.add(new UserRow(userId(row.owner()), approved.loginId(),
                    role,persona,row.active(),status,presence?row.seen():null,row.setup(),row.consent(),row.subscribed(),state,amount,notification));
        }
        return new UserPage(registered,online,presence,now,rows.size()>size?result.getLast().userId():null,List.copyOf(result));
    }

    private boolean recorded(long owner,PendingPayrollSource.Pending plan) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM bank_transaction t JOIN bank_account b ON b.id=t.account_id
                WHERE b.user_id=? AND b.source_account_key=? AND t.source_row_key=? AND t.external_txn_id=?
                  AND t.category='SALARY' AND t.amount=? AND t.trans_date=?
                  AND EXISTS(SELECT 1 FROM payroll_event_receipt e WHERE e.salary_ref=? AND e.match_state='MATCHED'))
                """,Boolean.class,owner,plan.accountRef(),plan.depositRef(),plan.depositRef(),plan.amountKrw(),
                plan.date(),plan.depositRef()));
    }

    private PendingPayrollSource.Pending source(AdminAccess.Approved a,LocalDate date) {
        var found=pending.forAdminOwner(date,a.owner(),a.loginId()).stream().filter(p->p.persona().equals(a.persona())
                && Boolean.TRUE.equals(jdbc.queryForObject("""
                        SELECT EXISTS(SELECT 1 FROM bank_account b JOIN users u ON u.id=b.user_id
                        WHERE b.user_id=? AND u.login_id=? AND b.institution_code='0010001' AND b.source_account_key=?
                        AND u.password_hash ~ '^[$]2[aby][$]12[$][./A-Za-z0-9]{53}$')
                        """,Boolean.class,a.owner(),a.loginId(),p.accountRef()))).toList();
        return found.size()==1?found.getFirst():null;
    }

    public Preview preview(PreviewInput request) {
        access.requireActive();
        if(request==null||request.scope()==null||request.userIds()==null||request.userIds().size()>50)throw invalid();
        Map<Long,AdminAccess.Approved> approved=access.approved();
        List<Long> selected=request.userIds().stream().map(AdminPayrollService::ownerId).toList();
        if(new HashSet<>(selected).size()!=selected.size()
                || request.scope()==Scope.ALL&&!selected.isEmpty()
                || request.scope()==Scope.SELECTED&&selected.isEmpty())throw invalid();
        List<Long> owners=request.scope()==Scope.ALL?approved.keySet().stream().sorted().toList():selected;
        LocalDate date=day(stamp());
        var candidates=new ArrayList<Candidate>();
        var targets=new ArrayList<Target>();
        for(long owner:owners) {
            Checked checked=check(owner,approved.get(owner),date);
            candidates.add(checked.candidate());
            if(checked.target()!=null)targets.add(checked.target());
        }
        long expiry=Math.min(access.now()+120,access.expiresAt());
        UUID operation=UUID.randomUUID();
        String ticket=targets.isEmpty()?null:access.seal(JSON.writeValueAsBytes(new Ticket(operation,date.toString(),expiry,List.copyOf(targets))));
        return new Preview(operation,date.toString(),expiry,List.copyOf(candidates),targets.size(),ticket);
    }

    private Checked check(long owner,AdminAccess.Approved a,LocalDate date) {
        if(a==null)return excluded(owner,null,"NOT_APPROVED","NOT_APPROVED",null);
        try {
            var plan=source(a,date);
            if(plan==null)return excluded(owner,a,"NO_APPROVED_SOURCE","NO_APPROVED_SOURCE",null);
            var result=deposits.adminPreview(date,plan.depositRef(),owner,a.loginId());
            if(!"READY".equals(result.state()))
                return excluded(owner,a,"ALREADY_PAID","ALREADY_PAID",result.amountKrw());
            return new Checked(new Candidate(userId(owner),a.role(),a.persona(),"READY",null,result.amountKrw()),
                    new Target(owner,a.loginId(),a.role(),a.persona(),plan.depositRef(),result.amountKrw()));
        } catch(BusinessException rejected) {
            return excluded(owner,a,"BLOCKED",rejected.getErrorCode().getCode(),null);
        } catch(RuntimeException unavailable) {
            return excluded(owner,a,"UNKNOWN","CHECK_UNAVAILABLE",null);
        }
    }

    private static Checked excluded(long owner,AdminAccess.Approved a,String state,String reason,Long amount) {
        return new Checked(new Candidate(userId(owner),a==null?"UNVERIFIED":a.role(),
                a==null?null:a.persona(),state,reason,amount),null);
    }

    public BatchResult confirm(String signed) {
        access.requireActive();
        Ticket ticket;
        try { ticket=JSON.readValue(access.open(signed),Ticket.class); }
        catch(RuntimeException invalid) { throw invalid(); }
        if(ticket==null||ticket.operationId()==null||ticket.targets()==null||ticket.targets().isEmpty()
                ||ticket.targets().size()>50||ticket.expiresAt()<=access.now()||ticket.expiresAt()>access.expiresAt()
                ||!day(stamp()).toString().equals(ticket.date())
                ||ticket.targets().stream().anyMatch(java.util.Objects::isNull)
                ||ticket.targets().stream().map(Target::owner).distinct().count()!=ticket.targets().size())
            throw invalid();
        LocalDate date=LocalDate.parse(ticket.date());
        var results=new ArrayList<Payment>();
        for(Target target:ticket.targets()) {
            Payment result=pay(ticket,date,target);
            results.add(result);
            // 운영 결과와 식별자만 기록. 원문 자격/로그인 ID/회사/잔액/계좌/예외 메시지 미기록.
            LOG.info("PAYDAY_ADMIN_PAYROLL operation={} user={} state={} reason={}",
                    ticket.operationId(),userId(target.owner()),result.state(),result.reason());
        }
        return new BatchResult(ticket.operationId(),ticket.date(),List.copyOf(results));
    }

    private Payment pay(Ticket ticket,LocalDate date,Target target) {
        String id=userId(target.owner());
        if(!access.active()||ticket.expiresAt()<=access.now())
            return new Payment(id,"BLOCKED","PREVIEW_EXPIRED",null,null,null,"NOT_APPLICABLE");
        DemoPayrollDepositService.Deposit result;
        try {
            var a=access.approved().get(target.owner());
            if(a==null||!a.loginId().equals(target.loginId())||!a.persona().equals(target.persona())||!a.role().equals(target.role()))
                return new Payment(id,"BLOCKED","NOT_APPROVED",null,null,null,"NOT_APPLICABLE");
            var plan=source(a,date);
            if(plan==null||!plan.depositRef().equals(target.ref())||plan.amountKrw()!=target.amountKrw())
                return new Payment(id,"BLOCKED","SOURCE_CHANGED",null,null,null,"NOT_APPLICABLE");
            // 각 호출은 Spring 프록시의 독립 트랜잭션. 같은 급여 참조 재시도는 원장/이벤트 키로 멱등 처리.
            result=deposits.adminDeposit(date,target.ref(),target.owner(),target.loginId());
        } catch(BusinessException rejected) {
            return new Payment(id,"BLOCKED",rejected.getErrorCode().getCode(),null,null,null,"NOT_APPLICABLE");
        } catch(RuntimeException uncertain) {
            return new Payment(id,"UNKNOWN","VERIFY_BEFORE_RETRY",null,null,null,"UNKNOWN");
        }
        String status;
        try { status=notification(target.owner(),result.salaryId()); }
        catch(RuntimeException uncertain) { status="UNKNOWN"; }
        return new Payment(id,result.state(),null,result.amountKrw(),result.salaryId(),result.creditedAt(),status);
    }

    private String notification(long owner,String ref) {
        var states=jdbc.queryForList("""
                SELECT CASE
                    WHEN n.id IS NULL THEN CASE WHEN s.salary_notification_enabled IS NOT TRUE THEN 'NOT_OPTED_IN' ELSE 'NOT_CREATED' END
                    WHEN EXISTS(SELECT 1 FROM push_delivery d WHERE d.notification_id=n.id AND d.state='ACKNOWLEDGED') THEN 'APP_ACKNOWLEDGED'
                    WHEN EXISTS(SELECT 1 FROM push_delivery d WHERE d.notification_id=n.id AND d.state='SENT') THEN 'OS_PROVIDER_ACCEPTED'
                    WHEN n.status='PENDING' AND n.created_at<? - interval '5 minutes' THEN 'EXPIRED_UNCONFIRMED'
                    WHEN n.status='PENDING' THEN 'PENDING'
                    WHEN n.status='FAILED' THEN 'FAILED_OR_UNKNOWN'
                    WHEN n.status='SUPPRESSED' THEN 'SUPPRESSED'
                    ELSE 'UNKNOWN' END
                FROM bank_transaction t JOIN bank_account b ON b.id=t.account_id
                LEFT JOIN payday_setting s ON s.user_id=b.user_id
                LEFT JOIN payday_notification n ON n.deposit_txn_id=t.id AND n.user_id=b.user_id
                WHERE b.user_id=? AND t.source_row_key=?
                """,String.class,stamp(),owner,ref);
        return states.size()==1?states.getFirst():"UNKNOWN";
    }

    private static BusinessException invalid() { return new BusinessException(ErrorCode.INVALID_INPUT); }
}
