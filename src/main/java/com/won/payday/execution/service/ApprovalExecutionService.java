package com.won.payday.execution.service;

import com.won.payday.admin.service.AdminRealtimeService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import com.won.payday.account.domain.BankAccount;
import com.won.payday.account.repository.BankAccountRepository;
import com.won.payday.allocation.domain.*;
import com.won.payday.allocation.repository.*;
import com.won.payday.allocation.service.AllocationPlanReference;
import com.won.payday.dashboard.dto.DashboardDtos.*;
import com.won.payday.dashboard.dto.DashboardDtos.Certainty;
import com.won.payday.dashboard.service.AppliedPlanReadService;
import com.won.payday.execution.domain.ExecutionCheck;
import com.won.payday.execution.dto.ApprovalDtos.*;
import com.won.payday.execution.repository.ExecutionCheckRepository;
import com.won.payday.global.domain.FinanceEnums.*;
import com.won.payday.global.domain.WonAmount;
import com.won.payday.global.exception.*;
import com.won.payday.global.validation.IdempotencyKey;
import com.won.payday.member.repository.PaydayUserRepository;
import com.won.payday.mydata.service.MockMydataService;
import com.won.payday.mydata.service.MockMydataService.VerifiedSync;
import com.won.payday.mydata.service.MockSourceReplay;
import com.won.payday.transaction.repository.BankTransactionRepository;
import java.security.SecureRandom;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** 승인/확인값의 영구 증빙. 실제 금융 실행은 #92에서 별도 수행한다. */
@Service
public class ApprovalExecutionService {
    // 직접 생성 테스트/슬라이스에서는 선택 기능을 생략할 수 있다.
    private final ObjectProvider<AdminRealtimeService> adminRealtime;
    private static final ZoneId KST=ZoneId.of("Asia/Seoul");
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private static final SecureRandom RANDOM=new SecureRandom();
    private final PaydayUserRepository users;
    private final BankAccountRepository accounts;
    private final AllocationPlanRepository plans;
    private final AllocationItemRepository items;
    private final AllocationApprovalRepository approvals;
    private final ExecutionCheckRepository checks;
    private final BankTransactionRepository transactions;
    private final AppliedPlanReadService reads;
    private final MockMydataService mydata;
    private final ExecutionConditionVerifier conditions;
    private final JdbcTemplate jdbc;

    public ApprovalExecutionService(PaydayUserRepository users, BankAccountRepository accounts, AllocationPlanRepository plans, AllocationItemRepository items, AllocationApprovalRepository approvals, ExecutionCheckRepository checks, BankTransactionRepository transactions, AppliedPlanReadService reads, MockMydataService mydata, ExecutionConditionVerifier conditions, JdbcTemplate jdbc) {
        this(users, accounts, plans, items, approvals, checks, transactions, reads, mydata, conditions, jdbc, null);
    }

    @Autowired
    public ApprovalExecutionService(PaydayUserRepository users, BankAccountRepository accounts, AllocationPlanRepository plans, AllocationItemRepository items, AllocationApprovalRepository approvals, ExecutionCheckRepository checks, BankTransactionRepository transactions, AppliedPlanReadService reads, MockMydataService mydata, ExecutionConditionVerifier conditions, JdbcTemplate jdbc,
            ObjectProvider<AdminRealtimeService> adminRealtime) {
        this.adminRealtime = adminRealtime;
        this.users = users;
        this.accounts = accounts;
        this.plans = plans;
        this.items = items;
        this.approvals = approvals;
        this.checks = checks;
        this.transactions = transactions;
        this.reads = reads;
        this.mydata = mydata;
        this.conditions = conditions;
        this.jdbc = jdbc;
    }

    // 승인 응답과 고객이 확인한 조건/요청 지문을 기존 불변 JSONB에 저장한다. #92가 재검증에 사용한다.
    public record ApprovedItem(long itemId,long remainingKrw,String conditionFingerprint,QuoteView quote) {}
    public record ApprovedSnapshot(String format,String keyHash,String requestFingerprint,Approval response,
                                   List<ApprovedItem> directItems) {}
    public record CheckedSnapshot(String format,long owner,long planId,long planVersion,long itemId,long approvalId,
            long paymentAccountId,Long loanId,Long savingsContractId,Long securitiesAccountId,
            long requestedKrw,Long requestedPrincipalKrw,long remainingKrw,long availableKrw,long currentlyExecutableKrw,
            LocalDate executionDate,String purpose,String conditionFingerprint,QuoteView quote,
            OffsetDateTime sourceAsOf,String sourceSyncId) {}
    private record Locked(AllocationPlan plan,List<AllocationItem> current,Map<Long,BankAccount> accounts,
                          long salaryAccountId) {}
    private record State(Locked locked,Detail detail,Map<String,Line> lines,Map<String,Long> succeeded,
                         Map<String,String> pending,Map<String,QuoteView> quotes) {
        String line(long owner,AllocationItem i) { return AllocationPlanReference.line(owner,i.getId()); }
        long remaining(long owner,AllocationItem i) {
            long done=succeeded.getOrDefault(line(owner,i),0L);
            if(done<0||done>i.getPlannedAmount())throw error(ErrorCode.SYNC_CONFLICT);
            return i.getPlannedAmount()-done;
        }
    }

    @Transactional
    public ApprovalResult approve(long owner,String planRef,String key,Approve request) {
        IdempotencyKey.requireValid(key);
        var locked=lock(owner,planRef);
        var plan=locked.plan();
        String keyHash=MockSourceReplay.sha256(key);
        String requestHash=MockSourceReplay.sha256(JSON.writeValueAsString(List.of(planRef,request.planVersion(),request.confirmedQuotes())));
        // 기존 요청을 신규 버전/견적/유효시각 검증보다 먼저 재사용한다. 소유 고객 범위를 벗어나지 않는다.
        for(var old:approvals.findAllOwnedByUserId(owner)) {
            var snap=snapshot(old);
            if(snap!=null && keyHash.equals(snap.keyHash())) {
                if(!requestHash.equals(snap.requestFingerprint())||!Objects.equals(old.getPlanId(),plan.getId()))
                    throw error(ErrorCode.IDEMPOTENCY_CONFLICT);
                return new ApprovalResult(snap.response(),true);
            }
        }
        version(plan,request.planVersion());
        var state=state(owner,locked);
        OffsetDateTime now=now();
        requirePlan(plan,now);
        if(!state.pending().isEmpty())throw error(ErrorCode.PLAN_NOT_EXECUTABLE);
        var proof=mydata.requireVerifiedSync(owner);
        if(proof.sourceAsOf().isBefore(plan.getAppliedSourceAsOf()))throw error(ErrorCode.SYNC_CONFLICT);
        var supplied=request.confirmedQuotes().stream().collect(Collectors.toMap(ConfirmedQuote::lineId,ConfirmedQuote::quoteRef));
        var expected=new TreeMap<String,String>();
        var checked=new ArrayList<ApprovedItem>();
        for(var item:locked.current()) {
            if(!direct(item) || state.remaining(owner,item)==0)continue;
            if(item.getStatus()==ItemStatus.CANCELLED || item.getStatus()==ItemStatus.EXECUTED)
                throw error(ErrorCode.PLAN_NOT_EXECUTABLE);
            String line=state.line(owner,item);
            long remaining=state.remaining(owner,item);
            var a=locked.accounts().get(item.getPaymentAccountId());
            var c=conditions.verify(owner,item,a,proof,now,remaining,state.quotes().get(line));
            if(c.quote()!=null)expected.put(line,c.quote().quoteRef());
            if(c.capacity()==null || c.capacity()<remaining || available(owner,state,item,a,proof)<remaining)
                throw error(ErrorCode.PLAN_NOT_EXECUTABLE);
            checked.add(new ApprovedItem(item.getId(),remaining,c.fingerprint(),c.quote()));
        }
        if(!expected.equals(supplied))throw error(ErrorCode.QUOTE_CHANGED);
        if(!proof.equals(mydata.requireVerifiedSync(owner)))throw error(ErrorCode.SYNC_CONFLICT);
        OffsetDateTime commitTime=now();
        for(var i:checked) if(i.quote()!=null && !commitTime.isBefore(i.quote().validUntil()))throw error(ErrorCode.QUOTE_CHANGED);
        var active=approvals.findOwnedByPlanId(owner,plan.getId()).stream().filter(a->a.getRevokedAt()==null).toList();
        if(active.size()>1)throw error(ErrorCode.SYNC_CONFLICT);
        // 기존 증빙은 보존하고, 현재 승인만 종료한다. PENDING에서는 위에서 차단했다.
        for(var a:active) {
            a.setRevokedAt(commitTime); a.setRevocationReason("SUPERSEDED"); approvals.saveAndFlush(a);
        }
        checks.deleteOwnedForPlan(owner,plan.getId());
        var response=new Approval(planRef,plan.getPlanVersion(),"approval-"+UUID.randomUUID(),state.detail().latest());
        var snapshot=new ApprovedSnapshot("approval-v1",keyHash,requestHash,response,List.copyOf(checked));
        approvals.saveAndFlush(AllocationApproval.approve(plan,response.approvalId(),commitTime,JSON.writeValueAsString(snapshot)));
        if(plan.getConfirmedAt()==null)plan.setConfirmedAt(commitTime);
        AdminRealtimeService.changedFrom(adminRealtime);
        if(plan.getStatus()==PlanStatus.READY_FOR_CONFIRMATION)plan.setStatus(PlanStatus.CONFIRMED);
        return new ApprovalResult(response,false);
    }

    @Transactional
    public ExecutionCheckData check(long owner,String planRef,String lineRef,CheckInput request) {
        var locked=lock(owner,planRef);
        var plan=locked.plan();
        version(plan,request.planVersion());
        var item=locked.current().stream().filter(i->AllocationPlanReference.line(owner,i.getId()).equals(lineRef))
                .findFirst().orElseThrow(()->error(ErrorCode.NOT_FOUND));
        var state=state(owner,locked);
        long remaining=state.remaining(owner,item);
        OffsetDateTime now=now();
        var active=approvals.findOwnedByPlanId(owner,plan.getId()).stream()
                .filter(a->a.getRevokedAt()==null&&Objects.equals(a.getPlanVersion(),plan.getPlanVersion())).toList();
        if(active.size()>1)throw error(ErrorCode.SYNC_CONFLICT);
        var approval=active.isEmpty()?null:active.getFirst();
        // 요청한 승인 참조가 본인 현재 계획에 있는지 확인하며 타 고객의 정보는 반환하지 않는다.
        var matching=approvals.findOwnedByPlanId(owner,plan.getId()).stream()
                .filter(a->request.approvalId().equals(a.getApprovalRef())).findFirst().orElse(null);
        if(matching==null)throw error(ErrorCode.PLAN_NOT_EXECUTABLE);
        String pending=state.pending().get(lineRef);
        if(pending!=null)return blocked(owner,state,item,request,now,remaining,null,null,null,false,"EXECUTION_IN_PROGRESS",
                "처리 중인 실행 결과부터 확인해 주세요.",pending);
        if(approval==null || !Objects.equals(approval.getId(),matching.getId()))
            return blocked(owner,state,item,request,now,remaining,null,null,null,true,"APPROVAL_CHANGED","현재 유효한 승인으로 다시 확인해 주세요.",null);
        if(!direct(item) || remaining==0 || item.getStatus()==ItemStatus.CANCELLED || item.getStatus()==ItemStatus.EXECUTED
                || plan.getStatus()==PlanStatus.CANCELLED || plan.getStatus()==PlanStatus.COMPLETED
                || plan.getStatus()==PlanStatus.READY_FOR_CONFIRMATION)
            return blocked(owner,state,item,request,now,remaining,0L,null,null,false,"PLAN_NOT_EXECUTABLE","직접 실행 대상이 아닙니다.",null);
        var approved=snapshot(approval);
        var prior=approved==null?null:approved.directItems().stream().filter(x->x.itemId()==item.getId()).findFirst().orElse(null);
        if(prior==null || remaining>prior.remainingKrw())
            return blocked(owner,state,item,request,now,remaining,null,null,null,true,"APPROVAL_CHANGED","최신 조건을 확인하고 승인해 주세요.",null);
        if(item.getScheduledDate()==null || plan.getAppliedSourceAsOf()==null || !item.getScheduledDate().equals(now.atZoneSameInstant(KST).toLocalDate())
                || !now.atZoneSameInstant(KST).toLocalDate().isBefore(plan.getNextPayday()))
            return blocked(owner,state,item,request,now,remaining,0L,null,null,false,"EXECUTION_DATE_NOT_READY","계획의 실행일 및 급여 주기를 확인해 주세요.",null);
        var proof=mydata.requireVerifiedSync(owner);
        if(proof.sourceAsOf().isBefore(plan.getAppliedSourceAsOf()))throw error(ErrorCode.SYNC_CONFLICT);
        var account=locked.accounts().get(item.getPaymentAccountId());
        ExecutionConditionVerifier.Condition condition;
        try { condition=conditions.verify(owner,item,account,proof,now,remaining,state.quotes().get(lineRef)); }
        catch(BusinessException e) {
            if(e.getErrorCode()!=ErrorCode.PLAN_NOT_EXECUTABLE && e.getErrorCode()!=ErrorCode.QUOTE_CHANGED)throw e;
            boolean quoteChanged=e.getErrorCode()==ErrorCode.QUOTE_CHANGED;
            return blocked(owner,state,item,request,now,remaining,null,null,state.quotes().get(lineRef),quoteChanged,
                    e.getErrorCode().getCode(),"최신 금융 조건을 확인해 주세요.",null);
        }
        if(!prior.conditionFingerprint().equals(condition.fingerprint()))
            return blocked(owner,state,item,request,now,remaining,null,null,condition.quote(),true,"QUOTE_CHANGED","승인 당시 조건이 변경되었습니다.",null);
        long available;
        try { available=available(owner,state,item,account,proof); }
        catch(BusinessException e) {
            if(e.getErrorCode()!=ErrorCode.PLAN_NOT_EXECUTABLE)throw e;
            return blocked(owner,state,item,request,now,remaining,null,null,condition.quote(),false,
                    e.getErrorCode().getCode(),"출금 계좌와 재원 확인이 필요합니다.",null);
        }
        long executable=Math.min(remaining,Math.min(available,condition.capacity()));
        if(request.requestedKrw()>executable)
            return blocked(owner,state,item,request,now,remaining,executable,available,condition.quote(),false,
                    "INSUFFICIENT_FUNDS","요청액이 현재 실행 가능한 금액을 초과합니다.",null);
        if(condition.quote()!=null && (condition.quote().certainty()!=Certainty.CONFIRMED
                || !Objects.equals(condition.quote().totalDebitKrw(),request.requestedKrw())
                || request.requestedPrincipalKrw()!=null && request.requestedPrincipalKrw()!=condition.quote().principalKrw())
                || condition.quote()==null && request.requestedPrincipalKrw()!=null
                    && request.requestedPrincipalKrw()!=request.requestedKrw())
            return blocked(owner,state,item,request,now,remaining,executable,available,condition.quote(),false,
                    "QUOTE_CHANGED","원금 및 총출금액에 맞는 견적이 필요합니다.",null);
        if(!proof.equals(mydata.requireVerifiedSync(owner)))throw error(ErrorCode.SYNC_CONFLICT);
        OffsetDateTime issued=now();
        OffsetDateTime expires=issued.plusMinutes(5);
        OffsetDateTime midnight=issued.atZoneSameInstant(KST).toLocalDate().plusDays(1).atStartOfDay(KST).toOffsetDateTime();
        if(midnight.isBefore(expires))expires=midnight;
        if(condition.quote()!=null && condition.quote().validUntil().isBefore(expires))expires=condition.quote().validUntil();
        if(!issued.isBefore(expires) || !issued.atZoneSameInstant(KST).toLocalDate().equals(item.getScheduledDate()))
            return blocked(owner,state,item,request,issued,remaining,0L,available,condition.quote(),true,"QUOTE_CHANGED","실행일 또는 견적이 만료되었습니다.",null);
        byte[] random=new byte[32]; RANDOM.nextBytes(random);
        String token=Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        var checked=new CheckedSnapshot("execution-check-v1",owner,plan.getId(),plan.getPlanVersion(),item.getId(),approval.getId(),
                item.getPaymentAccountId(),item.getLoanId(),item.getSavingsContractId(),item.getSecuritiesAccountId(),
                request.requestedKrw(),condition.quote()==null?request.requestedPrincipalKrw():Long.valueOf(condition.quote().principalKrw()),
                remaining,available,executable,item.getScheduledDate(),item.getPurpose().name(),condition.fingerprint(),condition.quote(),
                proof.sourceAsOf(),proof.syncId());
        checks.deleteOwnedForItem(owner,plan.getId(),item.getId());
        checks.saveAndFlush(ExecutionCheck.issue(plan,item,approval,MockSourceReplay.sha256(token),request.requestedKrw(),
                JSON.writeValueAsString(checked),issued,expires));
        return new ExecutionCheckData(token,"READY",lineRef,request.approvalId(),plan.getPlanVersion(),request.requestedKrw(),
                remaining,executable,available,condition.quote(),issued,expires,false,List.of(),null);
    }

    private ExecutionCheckData blocked(long owner,State s,AllocationItem item,CheckInput input,OffsetDateTime now,long remaining,
            Long executable,Long available,QuoteView quote,boolean reapproval,String code,String message,String existing) {
        // 새 확인 요청이 차단된 경우도 이전 확인값을 남기지 않는다.
        checks.deleteOwnedForItem(owner,s.locked().plan().getId(),item.getId());
        return new ExecutionCheckData(null,reapproval?"NEEDS_REVIEW":"BLOCKED",s.line(owner,item),input.approvalId(),
                input.planVersion(),input.requestedKrw(),remaining,executable,available,quote,now,null,reapproval,
                List.of(new Issue(code,message,false)),existing);
    }

    // #92: 동일한 승인/실행 조건을 접수와 금융 커밋 직전에 재검증한다.
    record ExecutionValidation(AllocationPlan plan,AllocationItem item,BankAccount account,
            AllocationApproval approval,VerifiedSync proof,long remaining,long available,
            ExecutionConditionVerifier.Condition condition) {}

    ExecutionValidation validateExecution(long owner,String planRef,String lineRef,String approvalRef,
            CheckedSnapshot checked,String ownPending) {
        var locked=lock(owner,planRef);
        var plan=locked.plan();
        version(plan,checked.planVersion());
        var item=locked.current().stream().filter(i->AllocationPlanReference.line(owner,i.getId()).equals(lineRef))
                .findFirst().orElseThrow(()->error(ErrorCode.NOT_FOUND));
        var state=state(owner,locked);
        String pending=state.pending().get(lineRef);
        if(pending!=null&&!Objects.equals(pending,ownPending))throw new ExecutionInProgressException(pending);
        OffsetDateTime now=now();
        requirePlan(plan,now);
        long remaining=state.remaining(owner,item);
        if(remaining==0||item.getStatus()==ItemStatus.EXECUTED)throw error(ErrorCode.ALREADY_EXECUTED);
        if(!direct(item)||item.getStatus()==ItemStatus.CANCELLED||plan.getStatus()==PlanStatus.READY_FOR_CONFIRMATION
                ||!Objects.equals(item.getScheduledDate(),now.atZoneSameInstant(KST).toLocalDate()))
            throw error(ErrorCode.PLAN_NOT_EXECUTABLE);
        var active=approvals.findOwnedByPlanId(owner,plan.getId()).stream()
                .filter(a->a.getRevokedAt()==null&&Objects.equals(a.getPlanVersion(),plan.getPlanVersion())).toList();
        if(active.size()!=1||!Objects.equals(active.getFirst().getApprovalRef(),approvalRef))
            throw error(ErrorCode.QUOTE_CHANGED);
        var approval=active.getFirst();
        var approved=snapshot(approval);
        var prior=approved==null?null:approved.directItems().stream().filter(x->x.itemId()==item.getId()).findFirst().orElse(null);
        if(prior==null||remaining>prior.remainingKrw()||!"execution-check-v1".equals(checked.format())
                ||checked.owner()!=owner||checked.planId()!=plan.getId()||checked.itemId()!=item.getId()
                ||checked.approvalId()!=approval.getId()||!Objects.equals(checked.paymentAccountId(),item.getPaymentAccountId())
                ||!Objects.equals(checked.loanId(),item.getLoanId())||!Objects.equals(checked.savingsContractId(),item.getSavingsContractId())
                ||!Objects.equals(checked.securitiesAccountId(),item.getSecuritiesAccountId())
                ||!Objects.equals(checked.executionDate(),item.getScheduledDate())||!item.getPurpose().name().equals(checked.purpose())
                ||checked.remainingKrw()!=remaining||checked.requestedKrw()<=0||checked.requestedKrw()>remaining
                ||checked.requestedKrw()>checked.currentlyExecutableKrw()||checked.requestedKrw()>checked.availableKrw())
            throw error(ErrorCode.QUOTE_CHANGED);
        var proof=mydata.requireVerifiedSync(owner);
        if(!Objects.equals(checked.sourceSyncId(),proof.syncId())||checked.sourceAsOf()==null
                ||!checked.sourceAsOf().isEqual(proof.sourceAsOf())||proof.sourceAsOf().isBefore(plan.getAppliedSourceAsOf()))
            throw error(ErrorCode.SYNC_CONFLICT);
        var account=locked.accounts().get(item.getPaymentAccountId());
        var condition=conditions.verify(owner,item,account,proof,now,remaining,state.quotes().get(lineRef));
        if(!Objects.equals(prior.conditionFingerprint(),condition.fingerprint())
                ||!Objects.equals(checked.conditionFingerprint(),condition.fingerprint())
                ||!sameQuote(checked.quote(),condition.quote())
                ||!sameQuote(prior.quote(),condition.quote()))
            throw error(ErrorCode.QUOTE_CHANGED);
        long available=available(owner,state,item,account,proof);
        if(condition.capacity()==null||checked.requestedKrw()>Math.min(available,condition.capacity()))
            throw error(ErrorCode.INSUFFICIENT_FUNDS);
        if(condition.quote()!=null&&(condition.quote().certainty()!=Certainty.CONFIRMED
                ||!Objects.equals(condition.quote().totalDebitKrw(),checked.requestedKrw())
                ||!Objects.equals(checked.requestedPrincipalKrw(),condition.quote().principalKrw())
                ||!now.isBefore(condition.quote().validUntil())))
            throw error(ErrorCode.QUOTE_CHANGED);
        if(condition.quote()==null&&checked.requestedPrincipalKrw()!=null&&checked.requestedPrincipalKrw()!=checked.requestedKrw())
            throw error(ErrorCode.QUOTE_CHANGED);
        if(!proof.equals(mydata.requireVerifiedSync(owner)))throw error(ErrorCode.SYNC_CONFLICT);
        return new ExecutionValidation(plan,item,account,approval,proof,remaining,available,condition);
    }

    // TIMESTAMPTZ의 표시 offset과 실제 시각을 구분한다.
    private static boolean sameQuote(QuoteView a,QuoteView b) {
        if(a==null||b==null)return a==b;
        return Objects.equals(a.quoteRef(),b.quoteRef())&&a.principalKrw()==b.principalKrw()
                &&Objects.equals(a.feeKrw(),b.feeKrw())&&Objects.equals(a.settlementInterestKrw(),b.settlementInterestKrw())
                &&Objects.equals(a.otherCostKrw(),b.otherCostKrw())&&Objects.equals(a.totalDebitKrw(),b.totalDebitKrw())
                &&Objects.equals(a.executionDate(),b.executionDate())&&a.validUntil()!=null&&b.validUntil()!=null
                &&a.validUntil().isEqual(b.validUntil())&&Objects.equals(a.source(),b.source());
    }

    // 이전 버전의 동일 멱등 요청도 먼저 읽을 수 있도록 고객/계좌/계획 잠금만 얻는다.
    AllocationPlan lockExecutionPlan(long owner,String planRef) { return lock(owner,planRef).plan(); }

    private Locked lock(long owner,String planRef) {
        if(!AllocationPlanReference.isPlanRef(planRef))throw error(ErrorCode.NOT_FOUND);
        users.lockAuthenticatedCustomer(owner).orElseThrow(()->error(ErrorCode.UNAUTHORIZED));
        var bank=accounts.lockAllOwnedByUserId(owner).stream().collect(Collectors.toMap(BankAccount::getId,a->a));
        var key=plans.findOwnedCursorKeys(owner).stream().filter(k->AllocationPlanReference.of(k.getId(),k.getDepositTxnId()).equals(planRef))
                .findFirst().orElseThrow(()->error(ErrorCode.NOT_FOUND));
        var plan=plans.lockOwnedById(key.getId(),owner).orElseThrow(()->error(ErrorCode.NOT_FOUND));
        var current=items.lockOwnedCurrent(owner,plan.getId(),plan.getPlanVersion());
        var salary=transactions.findOwnedById(plan.getDepositTxnId(),owner).orElseThrow(()->error(ErrorCode.SYNC_CONFLICT));
        if(!bank.containsKey(salary.getAccountId()))throw error(ErrorCode.SYNC_CONFLICT);
        return new Locked(plan,current,bank,salary.getAccountId());
    }

    private State state(long owner,Locked locked) {
        var detail=reads.detail(owner,AllocationPlanReference.of(locked.plan()));
        var lines=detail.latest().stream().collect(Collectors.toMap(Line::lineId,v->v));
        var done=new HashMap<String,Long>();
        var pending=new HashMap<String,String>();
        var ids=locked.current().stream().map(i->AllocationPlanReference.line(owner,i.getId())).collect(Collectors.toSet());
        if(!ids.equals(lines.keySet()))throw error(ErrorCode.SYNC_CONFLICT);
        for(var r:detail.executions()) {
            if(!ids.contains(r.lineId()))continue;
            if(Set.of("SUCCEEDED","PARTIALLY_SUCCEEDED").contains(r.status())) {
                if(!WonAmount.isValid(r.executedKrw())||r.executedKrw()<=0)throw error(ErrorCode.SYNC_CONFLICT);
                done.merge(r.lineId(),r.executedKrw(),ApprovalExecutionService::add);
            } else if(Set.of("PENDING","UNKNOWN").contains(r.status())) {
                if(r.executionId()==null || pending.putIfAbsent(r.lineId(),r.executionId())!=null)throw error(ErrorCode.SYNC_CONFLICT);
            }
        }
        var quoteMap=detail.approvalQuotes().stream().collect(Collectors.toMap(ApprovalQuote::lineId,ApprovalQuote::quote));
        return new State(locked,detail,lines,done,pending,quoteMap);
    }

    private long available(long owner,State state,AllocationItem item,BankAccount account,VerifiedSync proof) {
        if(account==null || !ExecutionConditionVerifier.bankVerified(account,proof)
                || !Objects.equals(item.getPaymentAccountId(),state.locked().salaryAccountId()))
            throw error(ErrorCode.PLAN_NOT_EXECUTABLE);
        long other=0;
        for(var i:state.locked().current()) {
            if(Objects.equals(i.getId(),item.getId())||!Objects.equals(i.getPaymentAccountId(),account.getId())
                    || i.getStatus()==ItemStatus.CANCELLED||i.getStatus()==ItemStatus.EXECUTED)continue;
            if(!WonAmount.isValid(i.getReservedAmount()))throw error(ErrorCode.SYNC_CONFLICT);
            other=add(other,Math.min(i.getReservedAmount(),state.remaining(owner,i)));
        }
        // 같은 계좌의 다른 계획에 남아 있는 예약 금액은 신규 출금 재원으로 사용하지 않는다.
        var versions=plans.findAllOwnedByUserId(owner).stream()
                .filter(p->!Objects.equals(p.getId(),state.locked().plan().getId()))
                .filter(p->p.getStatus()!=PlanStatus.CANCELLED && p.getStatus()!=PlanStatus.COMPLETED)
                .collect(Collectors.toMap(AllocationPlan::getId,AllocationPlan::getPlanVersion));
        if(!versions.isEmpty())for(var i:items.findOwnedByPlanIds(owner,versions.keySet())) {
            if(!Objects.equals(i.getPlanVersion(),versions.get(i.getPlanId()))
                    || !Objects.equals(i.getPaymentAccountId(),account.getId())
                    || i.getStatus()==ItemStatus.CANCELLED || i.getStatus()==ItemStatus.EXECUTED)continue;
            if(!WonAmount.isValid(i.getReservedAmount()))throw error(ErrorCode.SYNC_CONFLICT);
            other=add(other,i.getReservedAmount());
        }
        if(!WonAmount.isValid(item.getReservedAmount()))throw error(ErrorCode.SYNC_CONFLICT);
        long cash=Math.min(account.getBalance(),account.getWithdrawableAmount());
        return Math.min(item.getReservedAmount(),Math.max(0,cash-other));
    }
    private static boolean direct(AllocationItem i) {
        return i.getExecutionTiming()!=ExecutionTiming.KEEP && i.getPlannedCashflowId()==null
                && Set.of(AllocationPurpose.EXTRA_REPAYMENT,AllocationPurpose.SAVING_DEPOSIT,AllocationPurpose.SECURITIES_DEPOSIT).contains(i.getPurpose());
    }
    private static void version(AllocationPlan p,long v) { if(!Objects.equals(p.getPlanVersion(),v))throw error(ErrorCode.STALE_VERSION); }
    private static void requirePlan(AllocationPlan p,OffsetDateTime now) {
        if(!Set.of(PlanStatus.READY_FOR_CONFIRMATION,PlanStatus.CONFIRMED,PlanStatus.PARTIALLY_EXECUTED).contains(p.getStatus())
                || p.getAppliedSourceAsOf()==null||p.getAppliedAt()==null||p.getAppliedAt().isAfter(now)
                || !now.atZoneSameInstant(KST).toLocalDate().isBefore(p.getNextPayday()))
            throw error(ErrorCode.PLAN_NOT_EXECUTABLE);
    }
    private static ApprovedSnapshot snapshot(AllocationApproval a) {
        try {
            var s=JSON.readValue(a.getApprovedSnapshotJson(),ApprovedSnapshot.class);
            return s!=null&&"approval-v1".equals(s.format())&&s.response()!=null&&s.directItems()!=null
                    &&s.response().planVersion()==a.getPlanVersion()
                    &&Objects.equals(s.response().approvalId(),a.getApprovalRef())
                    &&s.keyHash()!=null&&s.keyHash().matches("[0-9a-f]{64}")
                    &&s.requestFingerprint()!=null&&s.requestFingerprint().matches("[0-9a-f]{64}")?s:null;
        } catch(RuntimeException malformed) { return null; }
    }
    private OffsetDateTime now() {
        var v=jdbc.queryForObject("SELECT clock_timestamp()",(rs,n)->rs.getObject(1,OffsetDateTime.class));
        if(v==null)throw error(ErrorCode.TEMPORARILY_UNAVAILABLE);
        return v.atZoneSameInstant(KST).toOffsetDateTime();
    }
    private static long add(long a,long b) {
        if(a<0||b<0||a>WonAmount.MAX_KRW-b)throw error(ErrorCode.SYNC_CONFLICT);
        return a+b;
    }
    private static BusinessException error(ErrorCode code) { return new BusinessException(code); }
}
