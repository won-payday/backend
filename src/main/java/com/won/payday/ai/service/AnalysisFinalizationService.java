package com.won.payday.ai.service;

import static com.won.payday.ai.service.AnalysisCandidateVerifier.*;
import static com.won.payday.ai.service.V5RequestAssembler.object;

import com.won.payday.account.repository.*;
import com.won.payday.ai.contract.V5WireGuard;
import com.won.payday.ai.dto.AnalysisFinalizationDtos.ApplyInput;
import com.won.payday.ai.dto.AnalysisFinalizationDtos.Source;
import com.won.payday.allocation.domain.AllocationItem;
import com.won.payday.allocation.domain.AllocationPlan;
import com.won.payday.allocation.repository.*;
import com.won.payday.allocation.service.AllocationPlanReference;
import com.won.payday.dashboard.dto.DashboardDtos.Plan;
import com.won.payday.expense.repository.PlannedCashflowRepository;
import com.won.payday.global.domain.FinanceEnums.*;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.member.repository.PaydayUserRepository;
import com.won.payday.member.service.SetupReceipts;
import com.won.payday.mydata.service.MockMydataService;
import com.won.payday.transaction.repository.BankTransactionRepository;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 최종 적용은 Java 검산과 저장만 수행한다. 고객 승인·모의 거래 실행과 분리한다. */
@Service
@RequiredArgsConstructor
public class AnalysisFinalizationService {
    private final AnalysisRunStore runs;
    private final AnalysisFinancialInputs financial;
    private final V5RequestAssembler assembler;
    private final V5WireGuard guard;
    private final AnalysisCandidateVerifier verifier;
    private final PaydayUserRepository users;
    private final BankAccountRepository accounts;
    private final BankTransactionRepository transactions;
    private final AllocationPlanRepository plans;
    private final AllocationItemRepository items;
    private final AllocationApprovalRepository approvals;
    private final LoanRepository loans;
    private final LoanScheduleRepository loanSchedules;
    private final LoanRepaymentQuoteRepository quotes;
    private final SavingsContractRepository savings;
    private final SecuritiesAccountRepository securities;
    private final PlannedCashflowRepository flows;
    private final MockMydataService mydata;
    private final JdbcTemplate jdbc;

    @Transactional
    public Plan apply(long owner, UUID runId, ApplyInput request) {
        users.lockAuthenticatedCustomer(owner).orElseThrow(() -> error(ErrorCode.UNAUTHORIZED));
        String fingerprint = SetupReceipts.hash(List.of(runId.toString(), request));
        var previous = plans.findByAppliedSessionIdAndUserId(runId, owner);
        if (previous.isPresent()) {
            var plan = previous.get();
            if (!fingerprint.equals(plan.getApplyRequestFingerprint())) throw error(ErrorCode.APPLY_CONFLICT);
            return response(owner, plan, request.salaryId());
        }

        // 고객 → 계좌(id 순서) → 분석 세션. 같은 급여의 동시 적용/취소는 고객 잠금으로 직렬화한다.
        var lockedAccounts = accounts.lockAllOwnedByUserId(owner);
        var accountIds = new HashSet<Long>();
        lockedAccounts.forEach(a -> accountIds.add(a.getId()));
        try {
            var work = runs.prepareApply(owner, runId, request);
            if (plans.findByDepositTxnIdAndUserId(work.principal().depositTxnId(), owner).isPresent())
                throw error(ErrorCode.PLAN_REAPPLY_BLOCKED);
            var loaded = financial.load(work.revisionWork().work());
            var input = loaded.prepared();
            if (input == null || !Objects.equals(loaded.syncId(), work.syncId())
                    || !input.scope().asOf().isEqual(work.sourceAsOf())) throw invalid();

            // API-20의 검산기를 그대로 재사용하며 모델 호출·공개 문장 생성은 하지 않는다.
            var revision = new AnalysisRevisionWorkflow(assembler, guard, verifier);
            var checked = request.source() == Source.CANDIDATE
                    ? revision.revalidateOriginal(input, work.revisionWork())
                    : revision.compare(input, work.revisionWork(), () -> false,
                            ignored -> { throw new IllegalStateException("최종 적용 중 AI 호출 금지"); });
            if (!checked.impact().executable() || checked.checked() == null
                    || !AnalysisRunStore.sameJson(checked.impact().edited(), work.targetLines())) throw invalid();
            var candidate = object(checked.checked().get("candidate"));
            var expected = object(work.target().get("candidate"));
            // 공개 필드 외에도 영구 FK/금융조건의 원천이 바뀌지 않았는지 확인한다.
            if (!stableCandidate(expected, candidate)) throw invalid();

            var principal = work.principal();
            var context = object(candidate.get("context"));
            LocalDate day = input.scope().asOf().atZoneSameInstant(AnalysisWorkflow.SEOUL).toLocalDate();
            LocalDate next = day.plusDays(amount(context.get("next_payday")));
            var latest = runs.prepareApply(owner, runId, request);
            if (!latest.principal().equals(principal) || !Objects.equals(latest.syncId(), loaded.syncId())
                    || !latest.sourceAsOf().isEqual(input.scope().asOf())) throw invalid();
            var proof = mydata.requireVerifiedSync(owner);
            if (!Objects.equals(proof.syncId(), loaded.syncId()) || !proof.sourceAsOf().isEqual(input.scope().asOf()))
                throw invalid();

            OffsetDateTime time = jdbc.queryForObject("SELECT clock_timestamp()", (rs,n) -> rs.getObject(1, OffsetDateTime.class));
            if (!next.isAfter(principal.creditedDate())) throw invalid();
            var plan = AllocationPlan.firstApplication(owner, principal.depositTxnId(), principal.depositKrw(),
                    principal.selectedKrw(), principal.creditedDate(), next, (String) candidate.get("agent_type"),
                    time, input.scope().asOf(), input.scope().dataVersion(), (String)context.get("calculation_policy_version"),
                    (String)context.get("score_policy_version"), runId, fingerprint);
            plans.saveAndFlush(plan);
            var byId = new HashMap<String,Map<String,Object>>();
            for (var line : checked.impact().edited())
                if (byId.put((String)line.get("lineId"), line) != null) throw invalid();
            var savedItems = new ArrayList<AllocationItem>();
            long total = 0;
            for (var item : rows(candidate.get("items"))) {
                var line = byId.remove(item.get("item_ref"));
                if (line == null) throw invalid();
                var saved = mapItem(owner, plan, item, line, loaded.aliases(), accountIds, time);
                total = Math.addExact(total, saved.getPlannedAmount());
                savedItems.add(saved);
            }
            if (!byId.isEmpty() || savedItems.isEmpty() || total != principal.selectedKrw()) throw invalid();
            items.saveAllAndFlush(savedItems);
            // 저장·삭제·반환은 같은 DB 트랜잭션이며, 실패하면 모두 롤백된다.
            runs.deleteApplied(work.session());
            return response(owner, plan, request.salaryId());
        } catch (AnalysisFinancialInputs.MissingComparisonDate e) {
            throw invalid();
        } catch (BusinessException e) {
            throw switch (e.getErrorCode()) {
                case DUPLICATE_PLAN, SALARY_ALREADY_PLANNED -> error(ErrorCode.PLAN_REAPPLY_BLOCKED);
                case STALE_VERSION, INVALID_CANDIDATE -> error(ErrorCode.APPLY_CONFLICT);
                case RUN_NOT_READY, SELECTION_LOCKED, INVALID_EDIT, INVALID_ANSWER, INVALID_INPUT,
                     EXCEEDS_AVAILABLE, INSUFFICIENT_FUNDS, SALARY_LIMIT_UNCONFIRMED, SETUP_INCOMPLETE,
                     SYNC_CONFLICT, CONSENT_REQUIRED, NOT_FOUND -> invalid();
                default -> e;
            };
        }
    }

    private Plan response(long owner, AllocationPlan plan, String salaryId) {
        var salary = transactions.findOwnedById(plan.getDepositTxnId(), owner)
                .orElseThrow(() -> error(ErrorCode.APPLY_CONFLICT));
        if (!salaryId.equals(salary.getSourceRowKey())) throw error(ErrorCode.APPLY_CONFLICT);
        var active = approvals.findOwnedByPlanId(owner, plan.getId()).stream()
                .filter(a -> Objects.equals(a.getPlanVersion(), plan.getPlanVersion()) && a.getRevokedAt() == null).toList();
        if (active.size() > 1) throw new IllegalStateException("활성 승인 중복");
        return new Plan(AllocationPlanReference.of(plan), salaryId, plan.getPrincipalAmount(),
                plan.getDepositAmount() - plan.getPrincipalAmount(), plan.getPlanVersion(),
                plan.getStatus() == PlanStatus.CONFIRMED ? "APPROVED" : plan.getStatus().name(),
                active.isEmpty() ? null : active.getFirst().getApprovalRef());
    }

    private static boolean stableCandidate(Map<String,Object> old, Map<String,Object> current) {
        for (String key : List.of("agent_type", "scenario_id", "context", "total_new_allocation_krw"))
            if (!AnalysisRunStore.sameJson(java.util.Arrays.asList(old.get(key)), java.util.Arrays.asList(current.get(key)))) return false;
        var expected = new HashMap<Object,Map<String,Object>>();
        for (var row : rows(old.get("items"))) if (expected.put(row.get("item_ref"), row) != null) return false;
        for (var row : rows(current.get("items"))) {
            var original = expected.remove(row.get("item_ref"));
            if (original == null) return false;
            for (String key : List.of("item_ref", "purpose", "account_ref", "target_ref", "obligation_ref",
                    "quote_ref", "new_allocation_krw", "execution_total_krw", "execution_day", "existing_funding", "deadline_day"))
                if (!AnalysisRunStore.sameJson(java.util.Arrays.asList(original.get(key)), java.util.Arrays.asList(row.get(key))))
                    return false;
        }
        return expected.isEmpty();
    }

    private AllocationItem mapItem(long owner, AllocationPlan plan, Map<String,Object> row, Map<String,Object> line,
                                   V5References.Saved aliases, Set<Long> accountIds, OffsetDateTime time) {
        var item = AllocationItem.forPlan(plan);
        long account = resolve(aliases, "bank", row.get("account_ref"));
        if (!accountIds.contains(account)) throw invalid();
        long value = amount(row.get("new_allocation_krw"));
        if (value <= 0 || !List.of().equals(row.get("existing_funding"))) throw invalid();
        item.setPaymentAccountId(account);
        item.setPurpose(AllocationPurpose.valueOf((String)row.get("purpose")));
        item.setCategory(switch (item.getPurpose()) {
            case LIVING_RESERVE -> AllocationCategory.LIVING;
            case EXTRA_CASH_RESERVE -> AllocationCategory.CASH_BUFFER;
            case REQUIRED_PAYMENT, EXTRA_REPAYMENT -> AllocationCategory.DEBT;
            case SAVING_DEPOSIT -> AllocationCategory.SAVING;
            case SECURITIES_DEPOSIT -> AllocationCategory.INVESTMENT;
            default -> throw invalid();
        });
        item.setPlannedAmount(value);
        item.setReservedAmount(value);
        item.setExecutionTotalAmount(value);
        item.setExecutionTiming(ExecutionTiming.valueOf((String)line.get("timing")));
        String date = (String)line.get("executionDate");
        LocalDate scheduled = date == null ? null : LocalDate.parse(date);
        item.setScheduledDate(scheduled);
        item.setEffectStatus(EffectStatus.valueOf((String)line.get("certainty")));

        boolean hold = Set.of("LIVING_RESERVE", "EXTRA_CASH_RESERVE").contains(row.get("purpose"));
        boolean institutional = item.getExecutionTiming() == ExecutionTiming.KEEP && !hold;
        if (hold && (scheduled != null || item.getExecutionTiming() != ExecutionTiming.KEEP)
                || !hold && scheduled == null) throw invalid();
        if (!hold && !institutional && scheduled.isBefore(time.atZoneSameInstant(AnalysisWorkflow.SEOUL).toLocalDate()))
            throw invalid();
        if (institutional) {
            Object ref = isScheduledSecurities(row)
                    ? ((String)row.get("option_id")).substring(SCHEDULED_SECURITIES_PREFIX.length())
                    : row.get("obligation_ref");
            long flowId = resolve(aliases, "flow", ref);
            var flow = flows.findOwnedById(flowId, owner).orElseThrow(AnalysisFinalizationService::invalid);
            if (!Objects.equals(flow.getPaymentAccountId(), account)
                    || !Objects.equals(flow.getExpectedProcessingDate(), scheduled)
                    || !"OUT".equals(flow.getDirection().name())
                    || !Set.of("SCHEDULED", "PARTIALLY_PAID").contains(flow.getStatus().name())) throw invalid();
            item.setPlannedCashflowId(flowId);
        }
        switch (item.getPurpose()) {
            case REQUIRED_PAYMENT, EXTRA_REPAYMENT -> {
                long loanId = resolve(aliases, "loan", row.get("target_ref"));
                var loan = loans.findOwnedById(loanId, owner).orElseThrow(AnalysisFinalizationService::invalid);
                if (!Objects.equals(loan.getRepayAccountId(), account)) throw invalid();
                item.setLoanId(loanId);
                if (item.getPurpose() == AllocationPurpose.REQUIRED_PAYMENT) {
                    if (!institutional) throw invalid();
                    var flow = flows.findOwnedById(item.getPlannedCashflowId(), owner).orElseThrow(AnalysisFinalizationService::invalid);
                    if (flow.getLoanScheduleId() == null || !"LOAN".equals(flow.getSourceKind().name())
                            || !Objects.equals(loanSchedules.findOwnedById(flow.getLoanScheduleId(), owner)
                                    .orElseThrow(AnalysisFinalizationService::invalid).getLoanId(), loanId)) throw invalid();
                } else {
                    if (institutional) throw invalid();
                    long quoteId = resolve(aliases, "quote", row.get("quote_ref"));
                    var quote = quotes.findOwnedById(quoteId, owner).orElseThrow(AnalysisFinalizationService::invalid);
                    if (!Objects.equals(quote.getLoanId(), loanId) || !Objects.equals(quote.getExecutionDate(), scheduled)
                            || !Objects.equals(quote.getTotalDebitAmount(), value) || !"MOCK_BANK".equals(quote.getQuoteSource())
                            || !"MOCK_CONFIRMED".equals(quote.getVerificationStatus().name())
                            || quote.getQuoteAsOf().isAfter(time) || quote.getQuoteValidUntil() == null
                            || !time.isBefore(quote.getQuoteValidUntil())) throw invalid();
                    item.setQuoteId(quoteId);
                }
            }
            case SAVING_DEPOSIT -> {
                long savingId = resolve(aliases, "saving", row.get("target_ref"));
                var saving = savings.findOwnedById(savingId, owner).orElseThrow(AnalysisFinalizationService::invalid);
                if (!Objects.equals(saving.getPaymentAccountId(), account)) throw invalid();
                item.setSavingsContractId(savingId);
                if (institutional && !Objects.equals(flows.findOwnedById(item.getPlannedCashflowId(), owner)
                        .orElseThrow(AnalysisFinalizationService::invalid).getSavingsContractId(), savingId)) throw invalid();
            }
            case SECURITIES_DEPOSIT -> {
                long securitiesId = resolve(aliases, "securities", row.get("target_ref"));
                securities.findOwnedById(securitiesId, owner).orElseThrow(AnalysisFinalizationService::invalid);
                item.setSecuritiesAccountId(securitiesId);
                if (institutional && flows.findOwnedById(item.getPlannedCashflowId(), owner)
                        .orElseThrow(AnalysisFinalizationService::invalid).getAutoTransferId() == null) throw invalid();
            }
            case LIVING_RESERVE, EXTRA_CASH_RESERVE -> { if (!hold) throw invalid(); }
            default -> throw invalid();
        }
        return item;
    }

    private static long resolve(V5References.Saved aliases, String kind, Object token) {
        if (aliases == null || !(token instanceof String ref)) throw invalid();
        var found = aliases.aliases().stream().filter(a -> kind.equals(a.kind()) && ref.equals(a.token())).toList();
        if (found.size() != 1) throw invalid();
        return found.getFirst().id();
    }
    private static BusinessException invalid() { return error(ErrorCode.PLAN_NOT_EXECUTABLE); }
    private static BusinessException error(ErrorCode code) { return new BusinessException(code); }
}
