package com.won.payday.execution.service;

import com.won.payday.allocation.repository.AllocationItemRepository;
import com.won.payday.allocation.service.AllocationPlanReference;
import com.won.payday.dashboard.dto.DashboardDtos.Receipt;
import com.won.payday.execution.domain.AllocationExecution;
import com.won.payday.execution.dto.ExecutionRequest;
import com.won.payday.execution.repository.AllocationExecutionRepository;
import com.won.payday.execution.repository.ExecutionCheckRepository;
import com.won.payday.global.domain.FinanceEnums.*;
import com.won.payday.global.domain.WonAmount;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.global.validation.IdempotencyKey;
import com.won.payday.member.service.OnboardingService;
import com.won.payday.mydata.service.MockMydataService;
import com.won.payday.mydata.service.MockSourceReplay;
import jakarta.persistence.EntityManager;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** 접수·금융 실행·실패 기록의 독립 커밋. 성공 결과를 추정하거나 재실행하지 않는다. */
@Service
@Slf4j
public class MockExecutionService {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private static final ZoneId KST=ZoneId.of("Asia/Seoul");
    private final Duration deadline;
    private final PlatformTransactionManager manager;
    private final JdbcTemplate jdbc;
    private final EntityManager em;
    private final ApprovalExecutionService approvalService;
    private final AllocationExecutionRepository executions;
    private final ExecutionCheckRepository checks;
    private final AllocationItemRepository items;
    private final MockMydataService mydata;
    private final MockExecutionLedger ledger;
    private final OnboardingService onboarding;

    public MockExecutionService(PlatformTransactionManager manager, JdbcTemplate jdbc, EntityManager em,
            ApprovalExecutionService approvalService, AllocationExecutionRepository executions,
            ExecutionCheckRepository checks, AllocationItemRepository items, MockMydataService mydata,
            MockExecutionLedger ledger, OnboardingService onboarding,
            @Value("${payday.execution.accept-timeout:PT2M}") Duration deadline) {
        if (deadline == null || deadline.compareTo(Duration.ofSeconds(30)) <= 0) {
            throw new IllegalStateException("execution accept timeout must exceed transaction timeout");
        }
        this.manager = manager;
        this.jdbc = jdbc;
        this.em = em;
        this.approvalService = approvalService;
        this.executions = executions;
        this.checks = checks;
        this.items = items;
        this.mydata = mydata;
        this.ledger = ledger;
        this.onboarding = onboarding;
        this.deadline = deadline;
    }

    public record Accepted(Receipt receipt,boolean replayed) {}
    private record Intake(Accepted result,Long id) {}
    private record Snapshot(String format,String planRef,String lineRef,String approvalRef,String checkId,
                            ApprovalExecutionService.CheckedSnapshot checked,OffsetDateTime expiresAt) {}
    private record Pending(long owner,long id) {}
    private static final class RolledBack extends RuntimeException {
        final boolean deferred;
        final String code;
        RolledBack(boolean deferred,String code) { this.deferred=deferred;this.code=code; }
    }

    public Accepted execute(long owner,String planRef,String lineRef,String key,ExecutionRequest request) {
        IdempotencyKey.requireValid(key);
        String keyHash=MockSourceReplay.sha256(key);
        String fingerprint=MockSourceReplay.sha256(JSON.writeValueAsString(List.of("execution-v1",owner,planRef,lineRef,
                request.approvalId(),request.planVersion(),MockSourceReplay.sha256(request.checkRef()),request.requestedKrw(),true)));
        Intake intake;
        try { intake=tx(()->accept(owner,planRef,lineRef,keyHash,fingerprint,request),false); }
        catch(DataIntegrityViolationException e) {
            // 다른 고객이 같은 키를 동시에 사용해도 UNIQUE 위반에서 내부 정보 반환 금지.
            if(Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM allocation_execution WHERE idempotency_key=?)",
                    Boolean.class,keyHash)))throw error(ErrorCode.IDEMPOTENCY_CONFLICT);
            throw e;
        } catch(DataAccessException|TransactionException e) { throw error(ErrorCode.TEMPORARILY_UNAVAILABLE); }
        if(intake.id()!=null) process(owner,intake.id());
        // 새로운 요청의 202는 접수 시점의 불변 PENDING 영수증이다. 완료 여부는 API-23에서 읽는다.
        // 단일 DB 모의 작업은 요청 스레드에서 짧게 처리하되 서로 다른 트랜잭션으로 커밋한다.
        return intake.result();
    }

    public Receipt result(long owner,String ref) {
        try { return tx(()->{
            var e=executions.findAllOwnedByUserId(owner).stream()
                    .filter(x->AllocationPlanReference.execution(owner,x.getId()).equals(ref)).findFirst()
                    .orElseThrow(()->error(ErrorCode.NOT_FOUND));
            return receipt(owner,e);
        },true); }
        catch(DataAccessException|TransactionException e){throw error(ErrorCode.TEMPORARILY_UNAVAILABLE);}
    }

    private Intake accept(long owner,String planRef,String lineRef,String keyHash,String fingerprint,ExecutionRequest request) {
        var plan=approvalService.lockExecutionPlan(owner,planRef);
        var line=items.findOwnedByPlanIds(owner,List.of(plan.getId())).stream()
                .filter(i->AllocationPlanReference.line(owner,i.getId()).equals(lineRef)).findFirst()
                .orElseThrow(()->error(ErrorCode.NOT_FOUND));
        var all=executions.findAllOwnedByUserId(owner);
        var old=all.stream().filter(e->keyHash.equals(e.getIdempotencyKey())).findFirst().orElse(null);
        if(old!=null) {
            if(!fingerprint.equals(old.getRequestFingerprint())||!Objects.equals(old.getPlanId(),plan.getId())
                    ||!Objects.equals(old.getItemId(),line.getId()))throw error(ErrorCode.IDEMPOTENCY_CONFLICT);
            return new Intake(new Accepted(receipt(owner,old),true),null);
        }
        if(Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM allocation_execution WHERE idempotency_key=?)",
                Boolean.class,keyHash)))throw error(ErrorCode.IDEMPOTENCY_CONFLICT);
        for(var e:all)if(Objects.equals(e.getItemId(),line.getId())&&e.getStatus()==ExecutionStatus.PENDING)
            throw new ExecutionInProgressException(AllocationPlanReference.execution(owner,e.getId()));
        if(!Objects.equals(plan.getPlanVersion(),request.planVersion())||!Objects.equals(line.getPlanVersion(),request.planVersion()))
            throw error(ErrorCode.STALE_VERSION);
        if(line.getStatus()==ItemStatus.EXECUTED)throw error(ErrorCode.ALREADY_EXECUTED);
        var found=checks.findAllOwnedByUserId(owner).stream().filter(c->Objects.equals(c.getItemId(),line.getId())
                &&Objects.equals(c.getPlanId(),plan.getId())
                &&c.tokenHashForVerification().equals(MockSourceReplay.sha256(request.checkRef()))).findFirst()
                .orElseThrow(()->error(ErrorCode.CHECK_EXPIRED));
        // 만료 청소와 경합할 수 있으므로 잠금 및 유효 확인을 DB에서 다시 한다.
        var locked=jdbc.query("SELECT id FROM execution_check WHERE id=? AND plan_id=? AND token_hash=? FOR UPDATE",
                (rs,n)->rs.getObject(1,UUID.class),found.getId(),plan.getId(),found.tokenHashForVerification());
        OffsetDateTime now=now();
        if(locked.size()!=1||!now.isBefore(found.getExpiresAt())||found.getIssuedAt().isAfter(now))
            throw error(ErrorCode.CHECK_EXPIRED);
        var checked=JSON.readValue(found.getCheckedSnapshotJson(),ApprovalExecutionService.CheckedSnapshot.class);
        if(checked==null||checked.requestedKrw()!=request.requestedKrw()||found.getRequestedAmount()!=request.requestedKrw()
                ||checked.planVersion()!=request.planVersion()||!Objects.equals(found.getApprovalId(),checked.approvalId()))
            throw error(ErrorCode.QUOTE_CHANGED);
        var valid=approvalService.validateExecution(owner,planRef,lineRef,request.approvalId(),checked,null);
        OffsetDateTime accepted=now();
        if(!accepted.isBefore(found.getExpiresAt()))throw error(ErrorCode.CHECK_EXPIRED);
        var snapshot=new Snapshot("execution-accepted-v1",planRef,lineRef,request.approvalId(),found.getId().toString(),checked,found.getExpiresAt());
        // DELETE와 접수 INSERT는 같은 트랜잭션이다. 원문 확인값은 저장하지 않는다.
        if(checks.deleteOwnedForItem(owner,plan.getId(),line.getId())!=1)throw error(ErrorCode.CHECK_EXPIRED);
        var e=executions.saveAndFlush(AllocationExecution.pending(plan.getId(),plan.getPlanVersion(),line.getId(),
                valid.approval().getId(),line.getQuoteId(),keyHash,fingerprint,found.getId().toString(),
                JSON.writeValueAsString(snapshot),accepted,valid.approval().getApprovedAt(),found.getIssuedAt(),
                request.requestedKrw(),valid.available()));
        return new Intake(new Accepted(receipt(owner,e),false),e.getId());
    }

    private void process(long owner,long id) {
        try {
            tx(()->{
                try { perform(owner,id); return null; }
                catch(BusinessException e){throw new RolledBack(true,e.getErrorCode().getCode());}
                catch(RuntimeException e){
                    log.warn("모의 금융 작업 롤백 요청: {}",e.getClass().getSimpleName());
                    throw new RolledBack(false,"EXECUTION_FAILED");
                }
            },false);
        } catch(RolledBack e) {
            // 콜백 예외가 롤백 후 전파된 경우에만 독립 트랜잭션에서 실패/보류 기록.
            try { tx(()->{finishFailure(owner,id,e.deferred?ExecutionStatus.DEFERRED:ExecutionStatus.FAILED,e.code);return null;},false); }
            catch(RuntimeException unavailable){log.warn("모의 실행 실패 기록 미확인: {}",unavailable.getClass().getSimpleName());}
        } catch(RuntimeException uncertain) {
            // COMMIT 결과를 확인할 수 없는 경우 실패로 추정하지 않는다. 기존 ID 조회/복구만 허용한다.
            log.warn("모의 실행 커밋 결과 미확인: {}",uncertain.getClass().getSimpleName());
        }
    }

    private void perform(long owner,long id) {
        var e=lockExecution(owner,id);
        if(e.getStatus()!=ExecutionStatus.PENDING)return;
        var snapshot=JSON.readValue(e.getAcceptedSnapshotJson(),Snapshot.class);
        OffsetDateTime now=now();
        if(snapshot==null||!"execution-accepted-v1".equals(snapshot.format())||snapshot.checked()==null
                ||!Objects.equals(snapshot.checkId(),e.getCheckRef())
                ||!now.isBefore(e.getAcceptedAt().plus(deadline))||!now.isBefore(snapshot.expiresAt()))
            throw error(ErrorCode.CHECK_EXPIRED);
        var c=snapshot.checked();
        if(c.owner()!=owner||c.planId()!=e.getPlanId()||c.itemId()!=e.getItemId()||c.approvalId()!=e.getApprovalId()
                ||c.planVersion()!=e.getPlanVersion()||c.requestedKrw()!=e.getRequestedAmount()
                ||e.getExecutionKind()!=ExecutionKind.MOCK_APPROVED)throw error(ErrorCode.SYNC_CONFLICT);
        String ref=AllocationPlanReference.execution(owner,id);
        var v=approvalService.validateExecution(owner,snapshot.planRef(),snapshot.lineRef(),snapshot.approvalRef(),c,ref);
        boolean completed=onboarding.entry(owner).completed();
        OffsetDateTime stamp=now();
        if(!stamp.isBefore(snapshot.expiresAt())||!stamp.isBefore(e.getAcceptedAt().plus(deadline))
                ||v.condition().quote()!=null&&!stamp.isBefore(v.condition().quote().validUntil()))throw error(ErrorCode.CHECK_EXPIRED);
        long amount=e.getRequestedAmount();
        String key="mock-execution-"+id;
        var movement=ledger.transfer(owner,v,amount,key,stamp);
        // 내부 금융 엔티티는 JDBC 변경과 JPA 변경을 혼합하지 않는다. 영구 실행/항목만 JPA로 갱신.
        var item=v.item(); var plan=v.plan();
        if(item.getReservedAmount()<amount||v.remaining()<amount)throw error(ErrorCode.SYNC_CONFLICT);
        item.setReservedAmount(item.getReservedAmount()-amount);
        item.setStatus(v.remaining()==amount?ItemStatus.EXECUTED:ItemStatus.PARTIALLY_EXECUTED);
        // KEEP/예정 기관 지급을 실행 완료로 만들지 않는다.
        boolean done=items.findOwnedByPlanIds(owner,List.of(plan.getId())).stream()
                .filter(i->Objects.equals(i.getPlanVersion(),plan.getPlanVersion()))
                .allMatch(i->i.getStatus()==ItemStatus.EXECUTED||i.getStatus()==ItemStatus.CANCELLED);
        plan.setStatus(done?PlanStatus.COMPLETED:PlanStatus.PARTIALLY_EXECUTED);
        e.setExecutedAmount(amount); e.setStatus(ExecutionStatus.EXECUTED);e.setExecutedAt(stamp);
        e.setMockTransactionId(movement.bankTransactionId());e.setMockResultKey(key);
        e.setPrincipalAmount(movement.principal());e.setFeeAmount(movement.fee());
        e.setSettlementInterestAmount(movement.interest());e.setOtherSettlementAmount(movement.other());
        em.flush();
        // 원천 갱신에서 JPA 캐시를 비우고 새 지문/건수를 다시 대조한다. 실패하면 금융 변경과 함께 롤백.
        var fresh=mydata.refreshAfterMockExecution(v.proof(),stamp,movement.countIncrements(),ref);
        onboarding.preserveAfterMockExecution(owner,completed,fresh,ref);
        // 기존 사용자의 다른 확인값은 이전 원천에 바인딩되어 있으므로 폐기한다.
        jdbc.update("DELETE FROM execution_check c USING allocation_plan p WHERE c.plan_id=p.id AND p.user_id=?",owner);
    }

    private AllocationExecution lockExecution(long owner,long id) {
        var refs=jdbc.query("""
                SELECT p.id,p.deposit_txn_id FROM allocation_execution e JOIN allocation_plan p ON p.id=e.plan_id
                WHERE e.id=? AND p.user_id=?
                """,(rs,n)->new long[]{rs.getLong(1),rs.getLong(2)},id,owner);
        if(refs.size()!=1)throw error(ErrorCode.NOT_FOUND);
        var plan=approvalService.lockExecutionPlan(owner,AllocationPlanReference.of(refs.getFirst()[0],refs.getFirst()[1]));
        if(jdbc.query("SELECT id FROM allocation_execution WHERE id=? AND plan_id=? FOR UPDATE",(rs,n)->rs.getLong(1),id,plan.getId()).size()!=1)
            throw error(ErrorCode.NOT_FOUND);
        var initial=executions.findOwnedById(id,owner).orElseThrow(()->error(ErrorCode.NOT_FOUND));
        em.refresh(initial);
        return initial;
    }

    private void finishFailure(long owner,long id,ExecutionStatus status,String code) {
        var e=lockExecution(owner,id);
        if(e.getExecutionKind()!=ExecutionKind.MOCK_APPROVED||e.getStatus()!=ExecutionStatus.PENDING
                ||e.getMockTransactionId()!=null||e.getExecutedAmount()!=null||e.getMockResultKey()!=null
                ||e.getExecutedAt()!=null||e.getPrincipalAmount()!=null||e.getFeeAmount()!=null
                ||e.getSettlementInterestAmount()!=null||e.getOtherSettlementAmount()!=null)return;
        // 성공 상태와 거래가 한 DB에서 같이 커밋된다. 비정상 거래 흔적이 있으면 UNKNOWN으로 보존한다.
        String key="mock-execution-"+id;
        if(Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(
                    SELECT 1 FROM bank_transaction b JOIN bank_account a ON a.id=b.account_id
                    WHERE a.user_id=? AND b.source_row_key=?
                    UNION ALL
                    SELECT 1 FROM securities_transaction t JOIN securities_account a ON a.id=t.account_id
                    WHERE a.user_id=? AND t.source_row_key=?
                    UNION ALL
                    SELECT 1 FROM savings_deposit t JOIN savings_contract a ON a.id=t.contract_id
                    WHERE a.user_id=? AND t.source_row_key=?
                    UNION ALL
                    SELECT 1 FROM loan_repayment t JOIN loan a ON a.id=t.loan_id
                    WHERE a.user_id=? AND t.source_row_key=?)
                """,Boolean.class,owner,key,owner,key,owner,key,owner,key)))return;
        e.setStatus(status);e.setFailureCode(code);
    }

    /** 장시간 PENDING을 재실행하지 않고, 동일 잠금 획득 후 커밋 흔적이 없는 건만 실패 처리. */
    public void recoverExpired() {
        List<Pending> candidates;
        try { candidates=jdbc.query("""
                SELECT p.user_id,e.id FROM allocation_execution e JOIN allocation_plan p ON p.id=e.plan_id
                WHERE e.execution_kind='MOCK_APPROVED' AND e.status='PENDING'
                AND e.accepted_at<=? ORDER BY e.accepted_at LIMIT 100
                """,(rs,n)->new Pending(rs.getLong(1),rs.getLong(2)),now().minus(deadline)); }
        catch(DataAccessException unavailable){return;}
        for(var p:candidates)try {
            tx(()->{var e=lockExecution(p.owner(),p.id());
                if(e.getStatus()==ExecutionStatus.PENDING&&!now().isBefore(e.getAcceptedAt().plus(deadline)))
                    finishFailure(p.owner(),p.id(),ExecutionStatus.FAILED,"EXECUTION_INTERRUPTED");
                return null;},false);
        } catch(RuntimeException unavailable){ /* 잠금/DB 미확인: 다음 주기에서 확인, 재실행 없음. */ }
    }

    private Receipt receipt(long owner,AllocationExecution e) {
        var item=items.findOwnedById(e.getItemId(),owner).orElseThrow(()->error(ErrorCode.SYNC_CONFLICT));
        if(!Objects.equals(e.getPlanId(),item.getPlanId())||!Objects.equals(e.getPlanVersion(),item.getPlanVersion())
                ||!WonAmount.isValid(e.getRequestedAmount())||e.getRequestedAmount()<=0||e.getAcceptedAt()==null)
            throw error(ErrorCode.SYNC_CONFLICT);
        long total=0;
        Set<Long> seenDebits=new HashSet<>();
        for(var row:executions.findOwnedByPlanIds(owner,List.of(e.getPlanId()))) {
            if(!Objects.equals(row.getItemId(),item.getId())||!success(row))continue;
            if(!WonAmount.isValid(row.getExecutedAmount())||row.getExecutedAmount()<=0||row.getMockTransactionId()==null
                    ||row.getMockResultKey()==null||row.getExecutedAt()==null||row.getExecutedAmount()>row.getRequestedAmount()
                    ||total>item.getPlannedAmount()-row.getExecutedAmount())throw error(ErrorCode.SYNC_CONFLICT);
            if(!seenDebits.add(row.getMockTransactionId())||!Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS(SELECT 1 FROM bank_transaction b JOIN bank_account a ON a.id=b.account_id
                        WHERE b.id=? AND a.user_id=? AND b.account_id=? AND b.direction='OUT'
                        AND b.amount=? AND b.reversal_of_id IS NULL
                        AND b.trans_date=(?::timestamptz AT TIME ZONE 'Asia/Seoul')::date)
                    """,Boolean.class,row.getMockTransactionId(),owner,item.getPaymentAccountId(),
                    row.getExecutedAmount(),row.getExecutedAt())))throw error(ErrorCode.SYNC_CONFLICT);
            total+=row.getExecutedAmount();
        }
        String status=switch(e.getStatus()) {
            case EXECUTED -> "SUCCEEDED";case PARTIALLY_EXECUTED -> "PARTIALLY_SUCCEEDED";
            case FAILED -> "FAILED";case DEFERRED -> "DEFERRED";
            case PENDING -> now().isBefore(e.getAcceptedAt().plus(deadline))?"PENDING":"UNKNOWN";
        };
        return new Receipt(AllocationPlanReference.execution(owner,e.getId()),AllocationPlanReference.line(owner,item.getId()),status,
                e.getRequestedAmount(),success(e)?e.getExecutedAmount():null,"UNKNOWN".equals(status)?null:item.getPlannedAmount()-total,
                e.getExecutedAt()==null?e.getAcceptedAt():e.getExecutedAt(),e.getFailureCode(),
                success(e)&&item.getPurpose()==AllocationPurpose.SECURITIES_DEPOSIT);
    }
    private static boolean success(AllocationExecution e){return e.getStatus()==ExecutionStatus.EXECUTED||e.getStatus()==ExecutionStatus.PARTIALLY_EXECUTED;}
    private <T> T tx(Supplier<T> work,boolean readOnly) {
        var t=new TransactionTemplate(manager);
        t.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);t.setTimeout(30);t.setReadOnly(readOnly);
        if(readOnly)t.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        return t.execute(status->{if(!readOnly)jdbc.execute("SET LOCAL lock_timeout='2s'");
            return work.get();});
    }
    private OffsetDateTime now() { var time=jdbc.queryForObject("SELECT clock_timestamp()",(rs,n)->rs.getObject(1,OffsetDateTime.class));
        if(time==null)throw error(ErrorCode.TEMPORARILY_UNAVAILABLE);return time.atZoneSameInstant(KST).toOffsetDateTime();}
    private static BusinessException error(ErrorCode code){return new BusinessException(code);}
}
