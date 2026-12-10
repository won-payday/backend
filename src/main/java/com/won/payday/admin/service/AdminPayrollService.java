package com.won.payday.admin.service;

import com.won.payday.admin.dto.AdminDtos.*;
import static com.won.payday.admin.dto.AdminDtos.MAX_PAYROLL_TARGETS;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.member.service.JudgeAccessService;
import com.won.payday.notification.service.PushService;
import com.won.payday.payday.service.DemoPayrollDepositService;
import com.won.payday.payday.service.PendingPayrollSource;
import com.won.payday.payday.service.GeneratedMockPayroll;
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
 * 운영 권한은 SecurityConfig의 별도 역할로 제한. 기존 자동 승인 또는 명시 선택한 검증 합성 고객만 기존 입금 엔진에 위임한다.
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
    private final JudgeAccessService judges;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private AdminResetRegistry resetRegistry;

    private AdminResetRegistry.Activity activity(long owner){
        return resetRegistry==null?null:resetRegistry.enter(owner);
    }
    private Long generation(long owner){
        return resetRegistry!=null&&resetRegistry.active()?resetRegistry.generation(owner):null;
    }

    @org.springframework.beans.factory.annotation.Autowired
    public AdminPayrollService(AdminAccess access, JdbcTemplate jdbc, PendingPayrollSource pending,
                               DemoPayrollDepositService deposits, PushService push,
                               @org.springframework.beans.factory.annotation.Value("${app.admin.student-targets-enabled:false}") boolean studentTargets,
                               JudgeAccessService judges) {
        this.access=access;this.jdbc=jdbc;this.pending=pending;this.deposits=deposits;this.push=push;
        this.studentTargets=studentTargets;this.judges=judges;
    }

    public AdminPayrollService(AdminAccess access,JdbcTemplate jdbc,PendingPayrollSource pending,
                               DemoPayrollDepositService deposits,PushService push,boolean studentTargets) {
        this(access,jdbc,pending,deposits,push,studentTargets,null);
    }

    public AdminPayrollService(AdminAccess access,JdbcTemplate jdbc,PendingPayrollSource pending,
                               DemoPayrollDepositService deposits,PushService push) {
        this(access,jdbc,pending,deposits,push,false);
    }

    record Target(long owner, String loginId, String role, String persona, String ref, long amountKrw,Long generation,boolean manualMock) {
        Target(long owner,String loginId,String role,String persona,String ref,long amountKrw){
            this(owner,loginId,role,persona,ref,amountKrw,null,false);
        }
        Target(long owner,String loginId,String role,String persona,String ref,long amountKrw,Long generation){
            this(owner,loginId,role,persona,ref,amountKrw,generation,false);
        }
        @Override public String toString() { return "AdminTarget[REDACTED]"; }
    }
    record Ticket(UUID operationId, String date, long expiresAt, List<Target> targets) {
        @Override public String toString() { return "AdminTicket[REDACTED]"; }
    }
    private record Customer(long owner, String loginId, boolean active, OffsetDateTime seen, boolean online,
                            String setup, Boolean consent, boolean subscribed, String mockPersona,
                            String alias, OffsetDateTime createdAt, boolean verifiedMock) {}
    private record Checked(Candidate candidate, Target target) {}
    private record ManualIdentity(String loginId,String alias,String persona) {}
    private record ManualTarget(AdminAccess.Approved approval,PendingPayrollSource.Pending plan) {}
    private record GeneratedHint(long amount,boolean paid) {}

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

    /**
     * selected가 null이면 전체 승인 후보, 그 외에는 요청된 소유자만 조회한다.
     * 조회 총수와 SELECTED/확인권의 최대 100명, ALL 후보 상한을 분리한다.
     */
    private Map<Long,AdminAccess.Approved> approved(LocalDate date,List<Long> selected,boolean enforceAllCap) {
        var fixed=access.approved();
        var combined=new java.util.LinkedHashMap<Long,AdminAccess.Approved>();
        // 승인 pack 도입 전에는 기존 고정 매핑/기존 비-SG 원천만 보존한다.
        // pack이 존재하는 순간(미승인/손상 포함) J9는 동적 승인만 허용한다.
        fixed.forEach((owner,target)->{if(!usesJudgePack(target.loginId())
                &&(selected==null||selected.contains(owner)))combined.put(owner,target);});
        if(selected!=null&&selected.isEmpty())return Map.copyOf(combined);
        if(studentTargets){
            String selectedClause=selected==null?"":" AND u.id IN ("+
                    String.join(",",java.util.Collections.nCopies(selected.size(),"?"))+")";
            var from=OffsetDateTime.ofInstant(java.time.Instant.ofEpochSecond(access.startsAt()),KST);
            var until=OffsetDateTime.ofInstant(java.time.Instant.ofEpochSecond(access.expiresAt()),KST);
            String suffix="%-PRECREDIT-V1-"+date.toString().replace("-","");
            var args=new ArrayList<Object>();
            args.add(from);args.add(until);args.add(suffix);
            if(selected!=null)args.addAll(selected);
            var students=jdbc.query("""
                    SELECT u.id,u.login_id FROM users u
                    WHERE u.login_id ~ '^STU[A-Z0-9]{1,7}$'
                      AND u.created_at>=? AND u.created_at<?
                      AND u.password_hash ~ '^[$]2[aby][$]12[$][./A-Za-z0-9]{53}$'
                      AND EXISTS(SELECT 1 FROM bank_account b WHERE b.user_id=u.id AND b.institution_code='0010001'
                        AND b.source_account_key=concat('SG',u.id,'-P01-B001'))
                      AND EXISTS(SELECT 1 FROM loan l JOIN product_terms t ON t.id=l.applied_terms_id
                        WHERE l.user_id=u.id AND t.terms_version LIKE ? AND t.rules_json->>'source'='MOCK_CONTRACT')
                    """+selectedClause+" ORDER BY u.id"+(enforceAllCap?" LIMIT "+(MAX_PAYROLL_TARGETS+1):""),
                    (rs,n)->new AdminAccess.Approved(rs.getLong(1),rs.getString(2),"STUDENT","P01"),args.toArray());
            for(var student:students) {
                var existing=combined.putIfAbsent(student.owner(),student);
                if(existing!=null&&!existing.equals(student))throw new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
            }
        }
        addJudgeTargets(date,selected,enforceAllCap,combined);
        if(enforceAllCap&&combined.size()>MAX_PAYROLL_TARGETS)throw new BusinessException(ErrorCode.ADMIN_BATCH_LIMIT);
        return Map.copyOf(combined);
    }

    private void addJudgeTargets(LocalDate date,List<Long> selected,boolean enforceAllCap,
                                 Map<Long,AdminAccess.Approved> combined) {
        if(judges==null)return;
        var window=judges.adminWindow();
        var personas=judges.approvedPayrollPersonas(date);
        if(window==null||personas.isEmpty())return;
        var from=OffsetDateTime.ofInstant(java.time.Instant.ofEpochSecond(access.startsAt()),KST);
        var until=OffsetDateTime.ofInstant(java.time.Instant.ofEpochSecond(access.expiresAt()),KST);
        if(window.startsAt().isAfter(from))from=window.startsAt();
        if(window.endsAt().isBefore(until))until=window.endsAt();
        var dayStart=date.atStartOfDay(KST).toOffsetDateTime();
        var dayEnd=date.plusDays(1).atStartOfDay(KST).toOffsetDateTime();
        if(dayStart.isAfter(from))from=dayStart;
        if(dayEnd.isBefore(until))until=dayEnd;
        if(!until.isAfter(from))return;
        String slots=String.join(",",java.util.Collections.nCopies(personas.size(),"?"));
        String selectedClause=selected==null?"":" AND u.id IN ("+
                String.join(",",java.util.Collections.nCopies(selected.size(),"?"))+")";
        var args=new ArrayList<Object>();
        args.addAll(personas);args.add(from);args.add(until);
        args.add("%-PRECREDIT-V1-"+date.toString().replace("-",""));
        if(selected!=null)args.addAll(selected);
        var rows=jdbc.query("""
                SELECT u.id,u.login_id,substring(b.source_account_key from '(P0[1-5])-B001$') AS persona
                FROM users u JOIN bank_account b ON b.user_id=u.id AND b.institution_code='0010001'
                WHERE substring(b.source_account_key from '(P0[1-5])-B001$') IN (%s)
                  AND b.source_account_key=concat('SG',u.id,'-',substring(b.source_account_key from '(P0[1-5])-B001$'),'-B001')
                  AND NOT EXISTS(SELECT 1 FROM bank_account other WHERE other.user_id=u.id
                    AND other.institution_code='0010001'
                    AND other.source_account_key ~ ('^SG'||u.id||'-P0[1-5]-B001$')
                    AND other.source_account_key<>b.source_account_key)
                  AND u.login_id ~ '^J9[A-F0-9]{8}$' AND u.name ~ '^심사위원[0-9]{2}$'
                  AND u.created_at>=? AND u.created_at<?
                  AND u.password_hash ~ '^[$]2[aby][$]12[$][./A-Za-z0-9]{53}$'
                  AND EXISTS(SELECT 1 FROM finance_sync f WHERE f.user_id=u.id
                    AND f.source_system='MOCK_MYDATA' AND f.endpoint_code='BANK-001'
                    AND f.scope_key=concat(substring(b.source_account_key from '(P0[1-5])-B001$'),':MOCK_AGGREGATED'))
                  AND NOT EXISTS(SELECT 1 FROM finance_sync f WHERE f.user_id=u.id
                    AND f.source_system='MOCK_MYDATA' AND f.endpoint_code='BANK-001'
                    AND f.scope_key ~ '^P0[1-5]:MOCK_AGGREGATED$'
                    AND f.scope_key<>concat(substring(b.source_account_key from '(P0[1-5])-B001$'),':MOCK_AGGREGATED'))
                  AND EXISTS(SELECT 1 FROM product_terms t
                    WHERE t.terms_version LIKE ? AND t.rules_json->>'source'='MOCK_CONTRACT'
                      AND (EXISTS(SELECT 1 FROM loan l WHERE l.user_id=u.id AND l.applied_terms_id=t.id)
                        OR EXISTS(SELECT 1 FROM savings_contract s WHERE s.user_id=u.id AND s.applied_terms_id=t.id)))
                """.formatted(slots)+selectedClause+" ORDER BY u.id"+(enforceAllCap?" LIMIT "+(MAX_PAYROLL_TARGETS+1):""),
                (rs,n)->new AdminAccess.Approved(rs.getLong(1),rs.getString(2),"JUDGE",rs.getString("persona")),args.toArray());
        for(var row:rows){
            var existing=combined.putIfAbsent(row.owner(),row);
            if(existing!=null&&!existing.equals(row))throw new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
        }
    }

    public UserPage users(String cursor, int size) {
        access.requireActive();
        if (size < 1 || size > 50) throw invalid();
        long after = cursor == null ? 0 : ownerId(cursor);
        OffsetDateTime now = stamp();
        boolean presence = push.inAppEnabled();
        var judgeWindow=judges==null?null:judges.adminWindow();
        JudgeEvent judgeEvent=cursor==null&&judgeWindow!=null?judgeEvent(judgeWindow):null;
        long registered = jdbc.queryForObject("SELECT count(*) FROM users",Long.class);
        Long online = presence ? jdbc.queryForObject("""
                SELECT count(DISTINCT d.user_id) FROM push_device d JOIN push_client c ON c.device_id=d.id
                WHERE c.active AND c.last_seen_at>=? - interval '15 seconds' AND c.last_seen_at<=?
                """,Long.class,now,now) : null;
        // 조회 대상과 지급 승인 대상은 분리한다. 활성 합성 가입 고객도 목록에 포함하되,
        // 서버 발급 소유 원천 키와 모의 조회 증빙이 없는 미승인 고객은 상세 노출하지 않는다.
        var mappings=approved(day(now),null,false);
        String pairs=mappings.isEmpty()?"FALSE":"(u.id,u.login_id) IN ("+
                String.join(",",java.util.Collections.nCopies(mappings.size(),"(?,?)"))+")";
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
                       s.salary_notification_enabled,mock.persona AS mock_persona,
                       u.name AS stored_name,u.created_at,verified.valid AS verified_mock,
                       EXISTS(SELECT 1 FROM push_device p WHERE p.user_id=u.id AND p.sealed_subscription IS NOT NULL
                             AND p.subscribed_at IS NOT NULL AND (p.expires_at IS NULL OR p.expires_at>?)) AS subscribed
                FROM users u
                LEFT JOIN LATERAL (
                  SELECT min(substring(b.source_account_key from '(P0[1-5])-B001$')) AS persona
                  FROM bank_account b
                  WHERE b.user_id=u.id AND b.institution_code='0010001'
                    AND (b.source_account_key ~ concat('^SG',u.id,'-P0[1-5]-B001$')
                      OR b.source_account_key=CASE u.login_id
                        WHEN 'PAYDAY' THEN 'P01-B001' WHEN 'PAYDAY02' THEN 'P02-B001'
                        WHEN 'PAYDAY03' THEN 'P03-B001' WHEN 'PAYDAY04' THEN 'P04-B001'
                        WHEN 'PAYDAY05' THEN 'P05-B001' END)
                  HAVING count(*)=1
                ) mock ON true
                LEFT JOIN LATERAL (
                  SELECT (mock.persona IS NOT NULL
                    AND EXISTS(SELECT 1 FROM finance_sync f WHERE f.user_id=u.id
                      AND f.source_system='MOCK_MYDATA' AND f.endpoint_code='BANK-001'
                      AND f.scope_key=concat(mock.persona,':MOCK_AGGREGATED'))
                    AND NOT EXISTS(SELECT 1 FROM finance_sync f WHERE f.user_id=u.id
                      AND f.source_system='MOCK_MYDATA' AND f.endpoint_code='BANK-001'
                      AND f.scope_key ~ '^P0[1-5]:MOCK_AGGREGATED$'
                      AND f.scope_key<>concat(mock.persona,':MOCK_AGGREGATED'))) AS valid
                ) verified ON true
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
                  AND ((%s) OR verified.valid)
                ORDER BY u.id LIMIT ?
                """.formatted(pairs),(rs,n)->new Customer(rs.getLong("id"),rs.getString("login_id"),rs.getBoolean("active"),
                        rs.getObject("last_seen",OffsetDateTime.class),rs.getBoolean("online"),rs.getString("setup"),
                        rs.getObject("salary_notification_enabled",Boolean.class),rs.getBoolean("subscribed"),
                        rs.getString("mock_persona"),rs.getString("stored_name"),
                        rs.getObject("created_at",OffsetDateTime.class),rs.getBoolean("verified_mock")),
                args.toArray());
        LocalDate businessDay=day(now);
        var result=new ArrayList<UserRow>();
        var pageRows=rows.stream().limit(size).toList();
        var details=judgeDetails(pageRows,judgeWindow,now);
        for(Customer row:pageRows) {
            var approved=mappings.get(row.owner());
            // 오래된 승인 배정이 다른 로그인에 권한을 부여하지 않도록 한다.
            if(approved!=null&&!approved.loginId().equals(row.loginId())) approved=null;
            if(!row.active() || (approved==null&&row.mockPersona()==null))
                throw new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
            String persona=approved==null?row.mockPersona():approved.persona();
            // 학생 표시는 조회용 분류이며 현재 행사 참여/지급/실AI 권한의 증거가 아니다.
            String role=approved!=null?approved.role():
                    ("P01".equals(persona)&&row.loginId().matches("STU[A-Z0-9]{1,7}$")?"STUDENT":"MEMBER");
            // 행사 예약 ID·발급 시간·생성 별칭·소유 모의 원천을 함께 확인한다.
            // 이 분류는 현황 조회용이며 지급/AI 승인을 새로 부여하지 않는다.
            JudgeDetail judge=details.get(row.owner());
            boolean commonJudge=judge!=null;
            if(commonJudge){role="JUDGE";persona=row.mockPersona();}
            var manual=approved==null&&row.verifiedMock()
                    ?manualTarget(row.owner(),new ManualIdentity(row.loginId(),row.alias(),row.mockPersona()),businessDay):null;
            var plan=approved!=null?source(approved,businessDay):manual==null?null:manual.plan();
            var hint=plan==null&&approved==null&&row.verifiedMock()&&"RECORDED_COMPLETE".equals(row.setup())
                    ?generatedHint(row.owner(),row.loginId(),row.mockPersona(),businessDay):null;
            String state=plan!=null||hint!=null?"CHECK_REQUIRED":"NO_APPROVED_SOURCE";
            Long amount=hint==null?null:hint.amount();
            String notification="NOT_APPLICABLE";
            if(hint!=null&&hint.paid()){
                state="PAID_RECORDED";
                // 생성 원천의 확인된 실제 지급 상태 및 알림만 표시한다.
                var ref=jdbc.queryForObject("""
                        SELECT t.source_row_key FROM bank_transaction t JOIN bank_account b ON b.id=t.account_id
                        WHERE b.user_id=? AND t.raw_trans_class=? AND t.trans_date>=? AND t.trans_date<=?
                        """,String.class,row.owner(),GeneratedMockPayroll.MARKER,businessDay.withDayOfMonth(1),businessDay);
                notification=notification(row.owner(),ref);
            }
            if(plan!=null) {
                amount=plan.amountKrw();
                if(recorded(row.owner(),plan)) {
                    state="PAID_RECORDED";
                    notification=notification(row.owner(),plan.depositRef());
                }
            }
            String status=!presence||row.seen()==null||row.seen().isAfter(now)?"UNKNOWN":row.online()?"ONLINE":
                    row.seen().isAfter(now.minusSeconds(60))?"RECENT":"OFFLINE";
            result.add(new UserRow(userId(row.owner()), commonJudge?row.alias():row.loginId(),
                    role,persona,row.active(),status,presence?row.seen():null,row.setup(),row.consent(),row.subscribed(),state,amount,notification,judge));
        }
        return new UserPage(registered,online,presence,now,rows.size()>size?result.getLast().userId():null,List.copyOf(result),judgeEvent);
    }

    private JudgeEvent judgeEvent(JudgeAccessService.AdminWindow window) {
        // 기존 공통 QR 발급 한도와 동일한 예약 ID/행사 시간 범위. 상세가 없는 기록도 한도에는 포함한다.
        long count=jdbc.queryForObject("""
                SELECT count(*) FROM users WHERE login_id ~ '^J9[A-F0-9]{8}$'
                  AND created_at>=? AND created_at<?
                """,Long.class,window.startsAt(),window.endsAt());
        return new JudgeEvent(count,window.maxAccounts(),window.startsAt(),window.endsAt());
    }

    private Map<Long,JudgeDetail> judgeDetails(List<Customer> page,JudgeAccessService.AdminWindow window,OffsetDateTime now) {
        if(window==null)return Map.of();
        var ids=page.stream().filter(row->JudgeAccessService.reserved(row.loginId())
                &&row.verifiedMock()&&row.alias()!=null&&row.alias().matches("심사위원[0-9]{2}")
                &&!row.createdAt().isBefore(window.startsAt())&&row.createdAt().isBefore(window.endsAt()))
                .map(Customer::owner).toList();
        if(ids.isEmpty())return Map.of();
        // 페이지의 확인된 행사 계정만 한 SQL에서 조회한다. 일반 고객과 학생은 추가 쿼리가 없다.
        var args=new ArrayList<Object>();
        args.add(now);args.add(window.startsAt());args.add(window.endsAt());
        args.add(window.startsAt());args.add(window.endsAt());args.addAll(ids);
        String placeholders=String.join(",",java.util.Collections.nCopies(ids.size(),"?"));
        var details=new java.util.HashMap<Long,JudgeDetail>();
        jdbc.query("""
                SELECT u.id,u.created_at,
                  coalesce((SELECT CASE WHEN a.expires_at<=? THEN 'EXPIRED' ELSE a.status END
                    FROM analysis_session a WHERE a.user_id=u.id AND a.created_at>=? AND a.created_at<?
                    ORDER BY a.created_at DESC,a.id DESC LIMIT 1),'NOT_RECORDED') AS analysis_status,
                  EXISTS(SELECT 1 FROM allocation_plan p WHERE p.user_id=u.id
                    AND p.confirmed_at>=? AND p.confirmed_at<?) AS confirmed
                FROM users u WHERE u.id IN (%s)
                """.formatted(placeholders),(org.springframework.jdbc.core.RowCallbackHandler) rs->
                details.put(rs.getLong("id"),new JudgeDetail(rs.getObject("created_at",OffsetDateTime.class),
                        rs.getString("analysis_status"),rs.getBoolean("confirmed"))),args.toArray());
        if(details.size()!=ids.size())throw new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
        return Map.copyOf(details);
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

    private boolean usesJudgePack(String loginId) {
        return JudgeAccessService.reserved(loginId)&&judges!=null&&judges.payrollPackConfigured();
    }

    private java.time.Instant judgeDeadline(long ticketExpiry) {
        var window=judges.adminWindow();
        if(window==null)throw new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
        var deadline=java.time.Instant.ofEpochSecond(Math.min(access.expiresAt(),ticketExpiry));
        return window.endsAt().toInstant().isBefore(deadline)?window.endsAt().toInstant():deadline;
    }

    private boolean legacyJudge(String loginId) {
        return JudgeAccessService.reserved(loginId)&&!usesJudgePack(loginId);
    }

    private PendingPayrollSource.Pending source(AdminAccess.Approved a,LocalDate date) {
        var sources=legacyJudge(a.loginId())?pending.forLegacyJudge(date,a.owner(),a.loginId())
                :pending.forAdminOwner(date,a.owner(),a.loginId());
        var found=sources.stream().filter(p->p.persona().equals(a.persona())
                && Boolean.TRUE.equals(jdbc.queryForObject("""
                        SELECT EXISTS(SELECT 1 FROM bank_account b JOIN users u ON u.id=b.user_id
                        WHERE b.user_id=? AND u.login_id=? AND b.institution_code='0010001' AND b.source_account_key=?
                        AND u.password_hash ~ '^[$]2[aby][$]12[$][./A-Za-z0-9]{53}$')
                        """,Boolean.class,a.owner(),a.loginId(),p.accountRef()))).toList();
        return found.size()==1?found.getFirst():null;
    }

    /**
     * 수동 선택의 신규 권한은 관리자 확인권에만 한정된다. 활성 모의 계정/고유 소유 계좌/
     * BANK-001 원천 및 당일 승인 manifest의 정확한 입금 전 BANK-004 증빙을 확인한다.
     * ALL이나 기존 계정 로그인·실AI 권한은 확대하지 않는다.
     */
    private ManualIdentity verifiedManualIdentity(long owner) {
        var rows=jdbc.query("""
                SELECT u.login_id,u.name,substring(b.source_account_key from '(P0[1-5])-B001$') AS persona
                FROM users u JOIN bank_account b ON b.user_id=u.id AND b.institution_code='0010001'
                WHERE u.id=? AND u.password_hash ~ '^[$]2[aby][$]12[$][./A-Za-z0-9]{53}$'
                  AND (b.source_account_key ~ concat('^SG',u.id,'-P0[1-5]-B001$')
                    OR b.source_account_key=CASE u.login_id
                      WHEN 'PAYDAY' THEN 'P01-B001' WHEN 'PAYDAY02' THEN 'P02-B001'
                      WHEN 'PAYDAY03' THEN 'P03-B001' WHEN 'PAYDAY04' THEN 'P04-B001'
                      WHEN 'PAYDAY05' THEN 'P05-B001' END)
                """,(rs,n)->new ManualIdentity(rs.getString(1),rs.getString(2),rs.getString(3)),owner);
        if(rows.size()!=1)return null;
        var row=rows.getFirst();
        if(!Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM finance_sync f WHERE f.user_id=? AND f.source_system='MOCK_MYDATA'
                   AND f.endpoint_code='BANK-001' AND f.scope_key=?)
                   AND NOT EXISTS(SELECT 1 FROM finance_sync f WHERE f.user_id=? AND f.source_system='MOCK_MYDATA'
                   AND f.endpoint_code='BANK-001' AND f.scope_key ~ '^P0[1-5]:MOCK_AGGREGATED$' AND f.scope_key<>?)
                """,Boolean.class,owner,row.persona()+":MOCK_AGGREGATED",owner,row.persona()+":MOCK_AGGREGATED")))return null;
        return row;
    }

    private ManualTarget manualTarget(long owner,LocalDate date) {
        var row=verifiedManualIdentity(owner);
        return row==null?null:manualTarget(owner,row,date);
    }

    /** 목록의 후보만 표시하는 경량 조회. 실제 지급 승인·잠금·금액 검증은 preview/confirm에서 수행한다. */
    private GeneratedHint generatedHint(long owner,String login,String persona,LocalDate date){
        String account=GeneratedMockPayroll.accountRef(owner,login,persona);
        if(account==null)return null;
        var rows=jdbc.query("""
                SELECT t.amount,t.trans_date,t.raw_trans_class,t.source_row_key,t.external_txn_id,
                       s.company_match_token,b.id AS account_id,
                       EXISTS(SELECT 1 FROM payroll_event_receipt e WHERE e.salary_ref=t.source_row_key
                              AND e.match_state='MATCHED') AS paid
                FROM payday_setting s JOIN bank_account b ON b.id=s.salary_account_id AND b.user_id=s.user_id
                JOIN LATERAL (
                    SELECT * FROM bank_transaction t WHERE t.account_id=b.id
                    AND t.category='SALARY' AND t.direction='IN' AND t.dedup_status='CONFIRMED'
                    AND t.classification_status='CONFIRMED' AND t.reversal_of_id IS NULL
                    AND NOT EXISTS(SELECT 1 FROM bank_transaction r WHERE r.reversal_of_id=t.id)
                    ORDER BY t.trans_date DESC,t.trans_at DESC NULLS LAST,t.id DESC LIMIT 1
                ) t ON true
                WHERE s.user_id=? AND b.institution_code='0010001' AND b.source_account_key=?
                    AND s.company_match_token=t.counterparty_token
                    AND t.amount>=200000 AND t.trans_date BETWEEN ? AND ?
                """,(rs,n)->{
                    var paidDate=rs.getObject("trans_date",LocalDate.class);
                    String key=rs.getString("source_row_key");
                    if(GeneratedMockPayroll.MARKER.equals(rs.getString("raw_trans_class"))){
                        boolean valid=paidDate.withDayOfMonth(1).equals(date.withDayOfMonth(1))
                                &&GeneratedMockPayroll.reference(owner,rs.getLong("account_id"),paidDate,rs.getString("company_match_token")).equals(key)
                                &&key.equals(rs.getString("external_txn_id"))&&rs.getBoolean("paid");
                        return valid?new GeneratedHint(rs.getLong("amount"),true):null;
                    }
                    return paidDate.isBefore(date)?new GeneratedHint(rs.getLong("amount"),false):null;
                },owner,account,date.minusMonths(2),date);
        return rows.size()==1?rows.getFirst():null;
    }

    private ManualTarget manualTarget(long owner,ManualIdentity row,LocalDate date) {
        String login=row.loginId(),persona=row.persona();
        if(login==null||!login.matches("[A-Z0-9]{1,10}")||persona==null
                ||login.matches("D194[A-Z0-9]{5}[1-6]"))return null;
        String role="MEMBER";
        if(login.matches("STU[A-Z0-9]{1,7}")){
            if(!studentTargets||!"P01".equals(persona))return null;
            role="STUDENT";
        } else if(JudgeAccessService.reserved(login)){
            // 손상/미승인 pack 또는 비활성 행사에서 기존 고정 J9 승인 경계를 우회하지 않는다.
            if(judges==null||row.alias()==null||!row.alias().matches("심사위원[0-9]{2}")
                    ||!judges.approvedPayrollPersonas(date).contains(persona))return null;
            role="JUDGE";
        }
        var plans=pending.forManualMockOwner(date,owner,login).stream()
                .filter(plan->persona.equals(plan.persona()))
                .filter(plan->Boolean.TRUE.equals(jdbc.queryForObject("""
                        SELECT EXISTS(SELECT 1 FROM bank_account b JOIN finance_sync f ON f.user_id=b.user_id
                            WHERE b.user_id=? AND b.institution_code='0010001' AND b.source_account_key=?
                            AND b.balance=? AND b.withdrawable_amount=? AND b.balance_as_of=?
                            AND f.source_system='MOCK_MYDATA' AND f.endpoint_code='BANK-004' AND f.scope_key=?
                            AND f.data_as_of=? AND f.result_count=?)
                        """,Boolean.class,owner,plan.accountRef(),plan.beforeBalanceKrw(),plan.beforeWithdrawableKrw(),
                        plan.sourceAsOf(),plan.sourceScope(),plan.sourceAsOf(),plan.beforeSourceCount()))
                        ||recorded(owner,plan)).toList();
        if(plans.size()!=1)return null;
        return new ManualTarget(new AdminAccess.Approved(owner,login,role,persona),plans.getFirst());
    }

    private java.time.Instant manualDeadline(String login,long expiry){
        if(JudgeAccessService.reserved(login))return judgeDeadline(expiry);
        return java.time.Instant.ofEpochSecond(Math.min(access.expiresAt(),expiry));
    }

    public Preview preview(PreviewInput request) {
        access.requireActive();
        if(request==null||request.scope()==null||request.userIds()==null||request.userIds().size()>MAX_PAYROLL_TARGETS)throw invalid();
        LocalDate date=day(stamp());
        List<Long> selected=request.userIds().stream().map(AdminPayrollService::ownerId).toList();
        if(new HashSet<>(selected).size()!=selected.size()
                || request.scope()==Scope.ALL&&!selected.isEmpty()
                || request.scope()==Scope.SELECTED&&selected.isEmpty())throw invalid();
        boolean all=request.scope()==Scope.ALL;
        Map<Long,AdminAccess.Approved> approved=approved(date,all?null:selected,all);
        List<Long> owners=all?approved.keySet().stream().sorted().toList():selected;
        var candidates=new ArrayList<Candidate>();
        var targets=new ArrayList<Target>();
        for(long owner:owners) {
            Checked checked=check(owner,approved.get(owner),date,!all);
            candidates.add(checked.candidate());
            if(checked.target()!=null)targets.add(checked.target());
        }
        long expiry=Math.min(access.now()+120,access.expiresAt());
        UUID operation=UUID.randomUUID();
        String ticket=targets.isEmpty()?null:access.seal(JSON.writeValueAsBytes(new Ticket(operation,date.toString(),expiry,List.copyOf(targets))));
        return new Preview(operation,date.toString(),expiry,List.copyOf(candidates),targets.size(),ticket);
    }

    private Checked check(long owner,AdminAccess.Approved a,LocalDate date,boolean allowManual) {
        ManualTarget manual=null;
        if(a==null&&allowManual){
            try {manual=manualTarget(owner,date);}
            catch(RuntimeException unavailable){return excluded(owner,null,"UNKNOWN","CHECK_UNAVAILABLE",null);}
            if(manual!=null)a=manual.approval();
        }
        if(a==null&&allowManual){
            try(var work=activity(owner)){
                var row=verifiedManualIdentity(owner);
                if(row!=null&&GeneratedMockPayroll.allowedLogin(row.loginId())){
                    var hint=generatedHint(owner,row.loginId(),row.persona(),date);
                    if(hint!=null){
                        a=new AdminAccess.Approved(owner,row.loginId(),"MEMBER",row.persona());
                        var result=deposits.adminPreviewGeneratedMock(date,owner,row.loginId(),row.persona(),
                                manualDeadline(row.loginId(),access.expiresAt()));
                        if(!"READY".equals(result.state()))return excluded(owner,a,"ALREADY_PAID","ALREADY_PAID",result.amountKrw());
                        return new Checked(new Candidate(userId(owner),a.role(),a.persona(),"READY",null,result.amountKrw()),
                                new Target(owner,a.loginId(),a.role(),a.persona(),result.salaryId(),result.amountKrw(),generation(owner),true));
                    }
                }
            }catch(BusinessException rejected){return excluded(owner,a,"BLOCKED",rejected.getErrorCode().getCode(),null);}
            catch(RuntimeException unavailable){return excluded(owner,a,"UNKNOWN","CHECK_UNAVAILABLE",null);}
        }
        if(a==null)return excluded(owner,null,"NOT_APPROVED","NOT_APPROVED",null);
        try(var work=activity(owner)) {
            var plan=manual==null?source(a,date):manual.plan();
            if(plan==null)return excluded(owner,a,"NO_APPROVED_SOURCE","NO_APPROVED_SOURCE",null);
            var result=manual!=null
                    ?deposits.adminPreviewManualMock(date,plan.depositRef(),owner,a.loginId(),manualDeadline(a.loginId(),access.expiresAt()))
                    :legacyJudge(a.loginId())
                        ?deposits.adminPreviewLegacyJudge(date,plan.depositRef(),owner,a.loginId())
                        :usesJudgePack(a.loginId())
                            ?deposits.adminPreviewJudge(date,plan.depositRef(),owner,a.loginId(),judgeDeadline(access.expiresAt()))
                            :deposits.adminPreview(date,plan.depositRef(),owner,a.loginId());
            if(!"READY".equals(result.state()))
                return excluded(owner,a,"ALREADY_PAID","ALREADY_PAID",result.amountKrw());
            return new Checked(new Candidate(userId(owner),a.role(),a.persona(),"READY",null,result.amountKrw()),
                    new Target(owner,a.loginId(),a.role(),a.persona(),plan.depositRef(),result.amountKrw(),generation(owner),manual!=null));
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
                ||ticket.targets().size()>MAX_PAYROLL_TARGETS||ticket.expiresAt()<=access.now()||ticket.expiresAt()>access.expiresAt()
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
        try(var work=activity(target.owner())) {
            if(!java.util.Objects.equals(target.generation(),generation(target.owner())))
                return new Payment(id,"BLOCKED","PREVIEW_EXPIRED",null,null,null,"NOT_APPLICABLE");
            var a=approved(date,List.of(target.owner()),false).get(target.owner());
            ManualTarget manual=null;
            if(target.manualMock()&&GeneratedMockPayroll.isReference(target.ref())){
                var row=verifiedManualIdentity(target.owner());
                if(a!=null||row==null||!"MEMBER".equals(target.role())
                        ||!GeneratedMockPayroll.allowedLogin(row.loginId())||!row.loginId().equals(target.loginId())
                        ||!row.persona().equals(target.persona())||manualTarget(target.owner(),row,date)!=null)
                    return new Payment(id,"BLOCKED","SOURCE_CHANGED",null,null,null,"NOT_APPLICABLE");
                result=deposits.adminDepositGeneratedMock(date,target.owner(),target.loginId(),target.persona(),
                        manualDeadline(target.loginId(),ticket.expiresAt()),target.ref(),target.amountKrw());
                String status;
                try{status=notification(target.owner(),result.salaryId());}
                catch(RuntimeException uncertain){status="UNKNOWN";}
                return new Payment(id,result.state(),null,result.amountKrw(),result.salaryId(),result.creditedAt(),status);
            }
            if(target.manualMock()){
                if(a!=null)return new Payment(id,"BLOCKED","SOURCE_CHANGED",null,null,null,"NOT_APPLICABLE");
                manual=manualTarget(target.owner(),date);
                if(manual!=null)a=manual.approval();
            }
            if(a==null||!a.loginId().equals(target.loginId())||!a.persona().equals(target.persona())||!a.role().equals(target.role()))
                return new Payment(id,"BLOCKED","NOT_APPROVED",null,null,null,"NOT_APPLICABLE");
            var plan=manual==null?source(a,date):manual.plan();
            if(plan==null||!plan.depositRef().equals(target.ref())||plan.amountKrw()!=target.amountKrw())
                return new Payment(id,"BLOCKED","SOURCE_CHANGED",null,null,null,"NOT_APPLICABLE");
            // 각 호출은 Spring 프록시의 독립 트랜잭션. 같은 급여 참조 재시도는 원장/이벤트 키로 멱등 처리.
            result=manual!=null
                    ?deposits.adminDepositManualMock(date,target.ref(),target.owner(),target.loginId(),manualDeadline(target.loginId(),ticket.expiresAt()))
                    :legacyJudge(target.loginId())
                        ?deposits.adminDepositLegacyJudge(date,target.ref(),target.owner(),target.loginId())
                        :usesJudgePack(target.loginId())
                            ?deposits.adminDepositJudge(date,target.ref(),target.owner(),target.loginId(),judgeDeadline(ticket.expiresAt()))
                            :deposits.adminDeposit(date,target.ref(),target.owner(),target.loginId());
            String status;
            try { status=notification(target.owner(),result.salaryId()); }
            catch(RuntimeException uncertain) { status="UNKNOWN"; }
            return new Payment(id,result.state(),null,result.amountKrw(),result.salaryId(),result.creditedAt(),status);
        } catch(BusinessException rejected) {
            return new Payment(id,"BLOCKED",rejected.getErrorCode().getCode(),null,null,null,"NOT_APPLICABLE");
        } catch(RuntimeException uncertain) {
            return new Payment(id,"UNKNOWN","VERIFY_BEFORE_RETRY",null,null,null,"UNKNOWN");
        }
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
