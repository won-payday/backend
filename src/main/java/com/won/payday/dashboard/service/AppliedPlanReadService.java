package com.won.payday.dashboard.service;

import com.won.payday.account.domain.LoanRepaymentQuote;
import com.won.payday.account.repository.*;
import com.won.payday.ai.service.DebtRepaymentCalculator;
import com.won.payday.allocation.domain.AllocationItem;
import com.won.payday.allocation.domain.AllocationPlan;
import com.won.payday.allocation.repository.*;
import com.won.payday.allocation.service.AllocationPlanReference;
import com.won.payday.dashboard.dto.DashboardDtos.*;
import com.won.payday.dashboard.dto.DashboardDtos.Certainty;
import com.won.payday.execution.domain.AllocationExecution;
import com.won.payday.execution.repository.AllocationExecutionRepository;
import com.won.payday.expense.domain.PlannedCashflow;
import com.won.payday.expense.repository.PlannedCashflowRepository;
import com.won.payday.expense.service.SetupReferences;
import com.won.payday.global.domain.FinanceEnums.*;
import com.won.payday.global.domain.WonAmount;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.member.repository.PaydayUserRepository;
import com.won.payday.mydata.service.MockMydataPolicy.Scope;
import com.won.payday.mydata.service.MockMydataService;
import com.won.payday.mydata.service.MockMydataService.VerifiedSync;
import com.won.payday.transaction.domain.BankTransaction;
import com.won.payday.transaction.repository.BankTransactionRepository;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Decision;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.*;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 영구 적용안 조회. 임시 세션·AI를 호출하지 않으며 #57/#92의 승인·실행 검증을 대체하지 않는다. */
@Service
@RequiredArgsConstructor
public class AppliedPlanReadService {
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private final PaydayUserRepository users;
    private final AllocationPlanRepository plans;
    private final AllocationItemRepository items;
    private final AllocationExecutionRepository executions;
    private final AllocationApprovalRepository approvals;
    private final BankTransactionRepository transactions;
    private final BankAccountRepository accounts;
    private final LoanRepository loans;
    private final SavingsContractRepository savings;
    private final SecuritiesAccountRepository securities;
    private final PlannedCashflowRepository flows;
    private final LoanRepaymentQuoteRepository quotes;
    private final MockMydataService mydata;
    private final JdbcTemplate jdbc;

    private record Stored(AllocationPlan plan, List<AllocationItem> current, Map<Long, AllocationItem> byId,
                          List<AllocationExecution> receipts, Map<Long, Long> succeeded, Set<Long> pending,
                          Map<Long, LocalDate> receiptDates) {
        long remaining(AllocationItem i) { return i.getPlannedAmount() - succeeded.getOrDefault(i.getId(), 0L); }
    }
    private record Target(String accountRef, String ref, String label, PlannedCashflow flow) {}

    @Transactional
    public Detail detail(long owner, String planId) {
        if (!AllocationPlanReference.isPlanRef(planId)) throw notFound();
        users.lockAuthenticatedCustomer(owner).orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED));
        var key = plans.findOwnedCursorKeys(owner).stream()
                .filter(k -> AllocationPlanReference.of(k.getId(), k.getDepositTxnId()).equals(planId))
                .findFirst().orElseThrow(AppliedPlanReadService::notFound);
        var plan = plans.findOwnedById(key.getId(), owner).orElseThrow(AppliedPlanReadService::notFound);
        var state = load(owner, List.of(plan)).getFirst();
        var salary = transactions.findOwnedById(plan.getDepositTxnId(), owner).orElseThrow(AppliedPlanReadService::conflict);
        if (salary.getSourceRowKey() == null || salary.getSourceRowKey().isBlank()
                || !Objects.equals(salary.getAmount(), plan.getDepositAmount())
                || salary.getDirection() != TransactionDirection.IN
                || !Objects.equals(salary.getTransDate(), plan.getThisPayday())) throw conflict();
        var activeApprovals = approvals.findOwnedByPlanId(owner, plan.getId()).stream()
                .filter(a -> Objects.equals(a.getPlanVersion(), plan.getPlanVersion()) && a.getRevokedAt() == null).toList();
        if (activeApprovals.size() > 1) throw conflict();
        String approvalId = activeApprovals.isEmpty() ? null : activeApprovals.getFirst().getApprovalRef();
        if (approvalId != null && approvalId.isBlank()) throw conflict();
        var header = new Plan(planId, salary.getSourceRowKey(), plan.getPrincipalAmount(),
                plan.getDepositAmount() - plan.getPrincipalAmount(), plan.getPlanVersion(),
                plan.getStatus() == PlanStatus.CONFIRMED ? "APPROVED" : plan.getStatus().name(), approvalId);
        boolean needsQuote = state.current().stream().anyMatch(i ->
                i.getPurpose() == AllocationPurpose.EXTRA_REPAYMENT && active(state, i));
        // 기존 영구 기록과 달리 최신 견적은 유효한 금융 조회 근거가 필요하다.
        VerifiedSync proof = needsQuote ? mydata.findVerifiedSync(owner).orElse(null) : null;
        OffsetDateTime actualNow = proof == null ? null : jdbc.queryForObject("SELECT clock_timestamp()",
                (rs, n) -> rs.getObject(1, OffsetDateTime.class));
        var lines = new ArrayList<Line>();
        var approvalQuotes = new ArrayList<ApprovalQuote>();
        for (var item : state.current()) {
            var target = target(owner, item);
            boolean direct = direct(item, target.flow());
            String quoteRef = null;
            Certainty certainty = direct ? Certainty.ESTIMATED : Certainty.valueOf(item.getEffectStatus().name());
            if (item.getQuoteId() != null) {
                var original = quotes.findOwnedById(item.getQuoteId(), owner).orElseThrow(AppliedPlanReadService::conflict);
                if (!Objects.equals(original.getLoanId(), item.getLoanId())) throw conflict();
                quoteRef = AllocationPlanReference.quote(owner, original);
                if (item.getPurpose() == AllocationPurpose.EXTRA_REPAYMENT && direct && active(state, item)) {
                    var view = currentQuote(owner, item, original, state, proof, actualNow);
                    quoteRef = view.quoteRef();
                    certainty = view.certainty();
                    approvalQuotes.add(new ApprovalQuote(AllocationPlanReference.line(owner, item.getId()), view));
                }
            } else if (item.getPurpose() == AllocationPurpose.EXTRA_REPAYMENT) throw conflict();
            LocalDate deadline = target.flow() == null || target.flow().getChangeDeadline() == null ? null
                    : target.flow().getChangeDeadline().atZoneSameInstant(KST).toLocalDate();
            // 영구 행에 저장되지 않는 검증 조건/효과 원문은 추정하지 않는다.
            lines.add(new Line(AllocationPlanReference.line(owner, item.getId()), category(item), item.getPurpose().name(),
                    target.accountRef(), target.label(), target.ref(), item.getPlannedAmount(), 0,
                    direct ? item.getExecutionTotalAmount() : null, item.getScheduledDate(), deadline,
                    direct ? item.getExecutionTiming().name() : "KEEP", quoteRef, List.of(), List.of(), certainty));
        }
        var receipts = state.receipts().stream().map(e -> receipt(owner, state, e)).toList();
        if (proof != null && !proof.equals(mydata.requireVerifiedSync(owner))) throw conflict();
        String role = plan.getSelectedRole().toUpperCase(Locale.ROOT);
        if (!Set.of("PUDDING", "WIBEE", "DOOJI").contains(role)) throw conflict();
        return new Detail(header, List.copyOf(lines), role, receipts, List.copyOf(approvalQuotes));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public List<Action> pending(long owner, List<AllocationPlan> applied) {
        var result = new ArrayList<Action>();
        for (var state : load(owner, applied.stream().filter(p -> p.getStatus() != PlanStatus.CANCELLED).toList())) {
            for (var item : state.current()) {
                if (!active(state, item)) continue;
                var target = target(owner, item);
                if (!direct(item, target.flow())) continue;
                String status = item.getStatus().name();
                if (!Set.of("PENDING", "PARTIALLY_EXECUTED", "FAILED", "DEFERRED").contains(status)) throw conflict();
                result.add(new Action(AllocationPlanReference.line(owner, item.getId()),
                        AllocationPlanReference.of(state.plan()), target.label(), item.getScheduledDate(),
                        item.getPlannedAmount(), state.remaining(item), status));
            }
        }
        return result.stream().sorted(Comparator.comparing(Action::dueDate, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(Action::lineId)).toList();
    }

    /**
     * 적용된 직접 실행 계획을 예정으로 표시한다. 성공 실행은 검증된 출금 원천과 정확히
     * 연결된 경우에만 POSTED를 제공하고 이미 표시된 은행 이벤트를 중복 추가하지 않는다.
     * #92의 부분 기관 지급·원천 재조회 계약을 충족하지 못한 경우는 503으로 보수적으로 구분한다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<CalendarEntry> calendarEntries(long owner, List<AllocationPlan> applied, YearMonth month,
            LocalDate asOfDay, List<BankTransaction> bank, Map<Long, Decision> decisions,
            List<PlannedCashflow> sourceFlows, Set<Long> linkedFlows, List<CalendarEntry> original) {
        // 취소 계획의 예정/실행 투영은 제외한다. 실제 출금 원천(original)은 삭제하지 않는다.
        var states = load(owner, applied.stream().filter(p -> p.getStatus() != PlanStatus.CANCELLED).toList(),
                month, sourceFlows);
        var bankById = bank.stream().collect(Collectors.toMap(BankTransaction::getId, t -> t));
        var flowById = sourceFlows.stream().collect(Collectors.toMap(PlannedCashflow::getId, f -> f));
        var reversed = bank.stream().filter(t -> t.getDedupStatus() != DedupStatus.DUPLICATE)
                .map(BankTransaction::getReversalOfId).filter(Objects::nonNull).collect(Collectors.toSet());
        var entryIds = original.stream().map(CalendarEntry::entryId).collect(Collectors.toCollection(HashSet::new));
        var result = new ArrayList<CalendarEntry>();
        for (var state : states) {
            for (var e : state.receipts()) {
                if (!successful(e)) continue;
                var item = state.byId().get(e.getItemId());
                LocalDate postedDay = state.receiptDates().get(e.getId());
                var linked = flowById.get(item.getPlannedCashflowId());
                boolean postedThisMonth = inMonth(postedDay, month);
                // 과거 실행이라도 이 달의 연결된 기관 예정액에 영향을 주면 검증한다.
                if (!postedThisMonth && !inMonth(flowDate(linked), month)) continue;
                var txn = bankById.get(e.getMockTransactionId());
                var d = txn == null ? null : decisions.get(txn.getId());
                if (!matchesDebit(txn, item, e) || !Objects.equals(postedDay, txn.getTransDate())
                        || reversed.contains(txn.getId()) || d == null
                        || !Objects.equals(d.accountMovementKrw(), -e.getExecutedAmount()))
                    throw unavailable();
                if (item.getPlannedCashflowId() != null) {
                    var f = flowById.get(item.getPlannedCashflowId());
                    // 원천에 부분 미납이 남는 기관 지급의 정확한 잔여 일정은 #92에서 연결한다.
                    // 성공 금액만 보고 기존 기관 예정액을 전액 완료로 바꾸지 않는다.
                    if (f == null || state.remaining(item) != 0 || (f.getStatus() == PlannedCashflowStatus.SCHEDULED
                            && f.getMatchedTransactionId() == null && f.getProcessedAt() == null
                            && !linkedFlows.contains(f.getId()))) throw unavailable();
                }
                String entryId = SetupReferences.ref(owner, "calendar-bank", txn.getId());
                if (postedThisMonth) {
                    if (entryIds.add(entryId)) {
                        result.add(new CalendarEntry(entryId, txn.getTransDate(), Direction.OUT, e.getExecutedAmount(),
                                target(owner, item).label(), State.POSTED, Certainty.CONFIRMED));
                    } else {
                        var existing = original.stream().filter(v -> v.entryId().equals(entryId)).findFirst()
                                .orElseThrow(AppliedPlanReadService::unavailable);
                        if (existing.state() != State.POSTED || existing.direction() != Direction.OUT
                                || !Objects.equals(existing.date(), txn.getTransDate())
                                || !Objects.equals(existing.amountKrw(), e.getExecutedAmount())) throw unavailable();
                    }
                }
            }
            for (var item : state.current()) {
                var due = item.getScheduledDate();
                if (!inMonth(due, month) || due.isBefore(asOfDay) || !active(state, item)
                        || item.getPlannedCashflowId() != null
                        || item.getStatus() == ItemStatus.FAILED || item.getStatus() == ItemStatus.DEFERRED) continue;
                var target = target(owner, item);
                if (!direct(item, target.flow())) continue;
                long remaining = state.remaining(item);
                // 명시적인 원천 연결이 없을 때 동일 계좌·날짜·금액의 원천과 중복 가능성이 있으면
                // 별도 계획 일정을 임의로 더하지 않는다. 실제 원천은 기존 캘린더에 남긴다.
                boolean overlap = bank.stream().anyMatch(txn -> Objects.equals(txn.getAccountId(), item.getPaymentAccountId())
                        && due.equals(txn.getTransDate()) && txn.getDirection() == TransactionDirection.OUT
                        && Objects.equals(txn.getAmount(), remaining))
                        || sourceFlows.stream().anyMatch(f -> Objects.equals(f.getPaymentAccountId(), item.getPaymentAccountId())
                        && f.getDirection() == PlannedCashflowDirection.OUT && f.getStatus() == PlannedCashflowStatus.SCHEDULED
                        && due.equals(f.getExpectedProcessingDate() == null ? f.getScheduledDate() : f.getExpectedProcessingDate())
                        && Objects.equals(f.getAmount(), remaining));
                if (!overlap) result.add(new CalendarEntry(AllocationPlanReference.line(owner, item.getId()), due,
                        Direction.OUT, remaining, target.label() + " 예정", State.ESTIMATED,
                        state.pending().contains(item.getId()) ? Certainty.UNKNOWN : Certainty.ESTIMATED));
            }
        }
        return List.copyOf(result);
    }

    private static boolean matchesDebit(BankTransaction txn, AllocationItem item, AllocationExecution e) {
        return txn != null && txn.getDedupStatus() == DedupStatus.CONFIRMED
                && txn.getDirection() == TransactionDirection.OUT && txn.getReversalOfId() == null
                && Objects.equals(txn.getAccountId(), item.getPaymentAccountId())
                && Objects.equals(txn.getAmount(), e.getExecutedAmount());
    }

    private static boolean inMonth(LocalDate date, YearMonth month) {
        return date != null && YearMonth.from(date).equals(month);
    }

    private static LocalDate flowDate(PlannedCashflow f) {
        return f == null ? null : f.getExpectedProcessingDate() == null ? f.getScheduledDate() : f.getExpectedProcessingDate();
    }

    // 실제 거래일이 조회 월 판단의 원천이다. DB 행은 이 단계에서 범위 판단에만 쓰며
    // 캘린더 POSTED의 근거로 사용하지 않는다. 연결 행이 없으면 실행 KST 날짜로 범위를 잡는다.
    private static LocalDate receiptDate(AllocationExecution e, Map<Long, BankTransaction> ownedTx) {
        var txn = ownedTx.get(e.getMockTransactionId());
        if (txn != null && txn.getTransDate() != null) return txn.getTransDate();
        return e.getExecutedAt() == null ? null : e.getExecutedAt().atZoneSameInstant(KST).toLocalDate();
    }

    private List<Stored> load(long owner, List<AllocationPlan> selected) {
        return load(owner, selected, null, List.of());
    }

    private List<Stored> load(long owner, List<AllocationPlan> selected, YearMonth calendarMonth,
                              List<PlannedCashflow> sourceFlows) {
        if (selected.isEmpty()) return List.of();
        var flowById = sourceFlows.stream().collect(Collectors.toMap(PlannedCashflow::getId, f -> f));
        if (selected.stream().anyMatch(p -> !Objects.equals(p.getUserId(), owner))) throw conflict();
        var planIds = selected.stream().map(AllocationPlan::getId).toList();
        var allItems = items.findOwnedByPlanIds(owner, planIds);
        var allExecutions = executions.findOwnedByPlanIds(owner, planIds);
        var itemsByPlan = allItems.stream().collect(Collectors.groupingBy(AllocationItem::getPlanId));
        var executionsByPlan = allExecutions.stream().collect(Collectors.groupingBy(AllocationExecution::getPlanId));
        var txIds = allExecutions.stream().filter(AppliedPlanReadService::successful)
                .map(AllocationExecution::getMockTransactionId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, BankTransaction> ownedTx = txIds.isEmpty() ? new HashMap<>() : transactions.findOwnedByIds(owner, txIds).stream()
                .collect(Collectors.toMap(BankTransaction::getId, t -> t));
        var seenTransactions = new HashSet<Long>();
        var result = new ArrayList<Stored>();
        for (var plan : selected) {
            if (!positive(plan.getPrincipalAmount()) || !positive(plan.getDepositAmount())
                    || plan.getPrincipalAmount() > plan.getDepositAmount()
                    || plan.getPlanVersion() == null || plan.getPlanVersion() <= 0
                    || plan.getPlanVersion() > Integer.MAX_VALUE || plan.getSelectedRole() == null) throw conflict();
            var ownedItems = itemsByPlan.getOrDefault(plan.getId(), List.of());
            var byId = ownedItems.stream().collect(Collectors.toMap(AllocationItem::getId, i -> i));
            var current = ownedItems.stream().filter(i -> Objects.equals(i.getPlanVersion(), plan.getPlanVersion())).toList();
            long allocated = 0;
            for (var i : current) {
                if (!positive(i.getPlannedAmount()) || !Objects.equals(i.getExecutionTotalAmount(), i.getPlannedAmount())
                        || i.getPurpose() == null || i.getExecutionTiming() == null || i.getEffectStatus() == null
                        || i.getStatus() == null) throw conflict();
                allocated = add(allocated, i.getPlannedAmount());
            }
            if (allocated != plan.getPrincipalAmount()) throw conflict();
            var succeeded = new HashMap<Long, Long>();
            var pending = new HashSet<Long>();
            var receipts = executionsByPlan.getOrDefault(plan.getId(), List.of()).stream()
                    .sorted(Comparator.comparing(AllocationExecution::getId)).toList();
            var receiptDates = new HashMap<Long, LocalDate>();
            if (calendarMonth != null) {
                // 이 달에 출금되었거나 이 달의 예정액 계산에 영향을 주는 항목만 대조한다.
                // 같은 항목의 과거 성공액은 잔여액 계산에 필요하므로 함께 유지한다.
                Set<Long> relevant = current.stream().filter(i -> inMonth(i.getScheduledDate(), calendarMonth)
                                || inMonth(flowDate(flowById.get(i.getPlannedCashflowId())), calendarMonth))
                        .map(AllocationItem::getId).collect(Collectors.toSet());
                for (var e : receipts) {
                    if (successful(e)) {
                        LocalDate day = receiptDate(e, ownedTx);
                        // 날짜 자체가 없으면 다른 달이라고 단정할 수 없다.
                        if (day == null || inMonth(day, calendarMonth)) relevant.add(e.getItemId());
                    }
                }
                receipts = receipts.stream().filter(e -> relevant.contains(e.getItemId())).toList();
            }
            for (var e : receipts) {
                var i = byId.get(e.getItemId());
                if (i == null || !Objects.equals(i.getPlanVersion(), e.getPlanVersion())
                        || !positive(i.getPlannedAmount()) || !positive(e.getRequestedAmount())
                        || e.getStatus() == null || e.getAcceptedAt() == null) throw conflict();
                if (successful(e)) {
                    if (!positive(e.getExecutedAmount()) || e.getExecutedAmount() > e.getRequestedAmount()
                            || e.getExecutedAt() == null || e.getMockResultKey() == null || e.getMockResultKey().isBlank()
                            || (e.getStatus() == ExecutionStatus.EXECUTED && !Objects.equals(e.getExecutedAmount(), e.getRequestedAmount()))
                            || (e.getStatus() == ExecutionStatus.PARTIALLY_EXECUTED && e.getExecutedAmount() >= e.getRequestedAmount()))
                        throw conflict();
                    if (e.getMockTransactionId() == null) {
                        if (calendarMonth != null) throw unavailable();
                        throw conflict();
                    }
                    LocalDate day = receiptDate(e, ownedTx);
                    if (day == null) throw conflict();
                    receiptDates.put(e.getId(), day);
                    if (e.getMockTransactionId() != null) {
                        var txn = ownedTx.get(e.getMockTransactionId());
                        // 상세/홈은 기존 엄격한 원천 대조를 유지한다. 캘린더의 당월
                        // 출금은 검증된 snapshot 단계에서 확인하여 미확인 시 503으로 구분한다.
                        if (calendarMonth == null && (!matchesDebit(txn, i, e)
                                || transactions.hasRelatedReversal(owner, e.getMockTransactionId()))) throw conflict();
                        if (calendarMonth != null && !inMonth(day, calendarMonth)
                                && !matchesDebit(txn, i, e)) throw unavailable();
                        if (!seenTransactions.add(e.getMockTransactionId())) throw conflict();
                    }
                    long total = add(succeeded.getOrDefault(i.getId(), 0L), e.getExecutedAmount());
                    if (total > i.getPlannedAmount()) throw conflict();
                    succeeded.put(i.getId(), total);
                } else {
                    if (e.getExecutedAmount() != null) throw conflict();
                    if (e.getStatus() == ExecutionStatus.PENDING) pending.add(i.getId());
                }
            }
            result.add(new Stored(plan, current, byId, receipts, succeeded, pending, receiptDates));
        }
        return List.copyOf(result);
    }

    private Target target(long owner, AllocationItem item) {
        var account = accounts.findOwnedById(item.getPaymentAccountId(), owner).orElseThrow(AppliedPlanReadService::conflict);
        String accountRef = safeRef(account.getSourceAccountKey());
        PlannedCashflow flow = item.getPlannedCashflowId() == null ? null
                : flows.findOwnedById(item.getPlannedCashflowId(), owner).orElseThrow(AppliedPlanReadService::conflict);
        if (flow != null && (!Objects.equals(flow.getPaymentAccountId(), item.getPaymentAccountId())
                || flow.getDirection() != PlannedCashflowDirection.OUT)) throw conflict();
        String targetRef = accountRef;
        String label = switch (item.getPurpose()) {
            case LIVING_RESERVE -> "생활비";
            case EXTRA_CASH_RESERVE -> "추가 여유금";
            case REQUIRED_PAYMENT -> "필수 납부";
            case EXTRA_REPAYMENT -> "대출 추가 상환";
            case SAVING_DEPOSIT -> "적금 납입";
            case SECURITIES_DEPOSIT -> "증권 계좌 입금";
            default -> throw conflict();
        };
        if (item.getLoanId() != null) {
            var loan = loans.findOwnedById(item.getLoanId(), owner).orElseThrow(AppliedPlanReadService::conflict);
            targetRef = safeRef(loan.getSourceAccountKey());
            if (loan.getProductName() != null && !loan.getProductName().isBlank()) label = loan.getProductName();
        }
        if (item.getSavingsContractId() != null) {
            var saving = savings.findOwnedById(item.getSavingsContractId(), owner).orElseThrow(AppliedPlanReadService::conflict);
            targetRef = safeRef(saving.getSourceAccountKey());
            if (saving.getProductName() != null && !saving.getProductName().isBlank()) label = saving.getProductName();
        }
        if (item.getSecuritiesAccountId() != null) {
            var security = securities.findOwnedById(item.getSecuritiesAccountId(), owner).orElseThrow(AppliedPlanReadService::conflict);
            targetRef = safeRef(security.getSourceAccountKey());
        }
        if (item.getPurpose() == AllocationPurpose.REQUIRED_PAYMENT && flow != null && item.getLoanId() == null)
            targetRef = SetupReferences.ref(owner, "flow", flow.getId());
        return new Target(accountRef, targetRef, label, flow);
    }

    static boolean direct(AllocationItem item, PlannedCashflow flow) {
        if (item.getExecutionTiming() == ExecutionTiming.KEEP) return false;
        if (item.getPurpose() == AllocationPurpose.LIVING_RESERVE || item.getPurpose() == AllocationPurpose.EXTRA_CASH_RESERVE)
            throw conflict();
        // 기관 일정과 명시적으로 연결된 항목은 수동 실행 대상으로 노출하지 않는다.
        // 기존 물리 CHECK와 KEEP 정책의 정합화는 실제 저장 경로 #91에서 필요하다.
        return flow == null || !(flow.getAutoTransferId() != null || flow.getSourceKind() == CashflowSourceKind.AUTO_TRANSFER
                || flow.getSourceKind() == CashflowSourceKind.LOAN || flow.getSourceKind() == CashflowSourceKind.CARD
                || flow.getSourceKind() == CashflowSourceKind.SAVINGS);
    }

    private static boolean active(Stored state, AllocationItem i) {
        long remaining = state.remaining(i);
        if (i.getStatus() == ItemStatus.EXECUTED && remaining > 0 && i.getExecutionTiming() != ExecutionTiming.KEEP
                && i.getPlannedCashflowId() == null) throw conflict();
        return state.plan().getStatus() != PlanStatus.CANCELLED && i.getStatus() != ItemStatus.CANCELLED
                && i.getStatus() != ItemStatus.EXECUTED && remaining > 0;
    }

    private QuoteView currentQuote(long owner, AllocationItem item, LoanRepaymentQuote original, Stored state, VerifiedSync proof,
                                   OffsetDateTime actualNow) {
        if (!positive(original.getPrincipalAmount()) || original.getExecutionDate() == null
                || !"MOCK_BANK".equals(original.getQuoteSource())) throw conflict();
        var originalView = new QuoteView(AllocationPlanReference.quote(owner, original), original.getPrincipalAmount(),
                null, null, null, null, original.getExecutionDate(), original.getQuoteValidUntil(), "MOCK_BANK", Certainty.UNKNOWN);
        if (proof == null || state.succeeded().getOrDefault(item.getId(), 0L) != 0 || state.pending().contains(item.getId()))
            return originalView;
        var loan = loans.findOwnedById(original.getLoanId(), owner).orElseThrow(AppliedPlanReadService::conflict);
        var evidence = proof.proofs().get(Scope.BANK_LOAN_DETAIL.key);
        if (evidence == null || !evidence.complete() || !evidence.evidenceIds().contains(loan.getSyncId())
                || loan.getBalanceAsOf() == null || !loan.getBalanceAsOf().isEqual(proof.sourceAsOf())
                || !Objects.equals(item.getScheduledDate(), original.getExecutionDate())
                || !Objects.equals(loan.getRepayAccountId(), item.getPaymentAccountId())
                || !WonAmount.isValid(loan.getRemainingPrincipal()) || loan.getRemainingPrincipal() < original.getPrincipalAmount())
            return originalView;
        var owned = quotes.findOwnedByLoanId(owner, original.getLoanId());
        String loanRef = SetupReferences.ref(owner, "allocation-loan", loan.getId());
        var projected = owned.stream().map(q -> new DebtRepaymentCalculator.Quote(AllocationPlanReference.quote(owner, q),
                loanRef, q.getExecutionDate(), q.getPrincipalAmount(), q.getPrepaymentFeeAmount(), q.getAccruedInterestAmount(),
                q.getSettlementInterestAmount(), q.getOtherSettlementAmount(), q.getTotalDebitAmount(),
                q.getComparisonEndDate(), q.getComparisonInterestAmount(), q.getQuoteAsOf(), q.getQuoteValidUntil(),
                q.getQuoteSource(), q.getVerificationStatus().name())).toList();
        var assessed = new DebtRepaymentCalculator().assess(projected, loanRef, item.getScheduledDate(),
                original.getPrincipalAmount(), proof.sourceAsOf(), state.remaining(item), WonAmount.MAX_KRW);
        if (!Boolean.TRUE.equals(assessed.feasible()) || assessed.quote() == null) return originalView;
        var q = assessed.quote();
        if (!quoteCurrentlyValid(q.asOf(), q.validUntil(), q.executionDate(), actualNow)) return originalView;
        return new QuoteView(q.ref(), q.principal(), q.fee(), q.settlementInterest(), q.otherCost(),
                assessed.totalDebit(), q.executionDate(), q.validUntil(), "MOCK_BANK",
                assessed.quoteUsableNow() ? Certainty.CONFIRMED : Certainty.CONDITIONAL);
    }

    // 금융 원천 시계와 실제 서버의 견적 만료 시계는 별개다.
    static boolean quoteCurrentlyValid(OffsetDateTime issued, OffsetDateTime expires, LocalDate date, OffsetDateTime actualNow) {
        return issued != null && expires != null && date != null && actualNow != null
                && !issued.isAfter(actualNow) && actualNow.isBefore(expires)
                && !date.isBefore(actualNow.atZoneSameInstant(KST).toLocalDate());
    }

    private static Receipt receipt(long owner, Stored state, AllocationExecution e) {
        var item = state.byId().get(e.getItemId());
        String status = switch (e.getStatus()) {
            case EXECUTED -> "SUCCEEDED";
            case PARTIALLY_EXECUTED -> "PARTIALLY_SUCCEEDED";
            case PENDING -> "PENDING";
            case FAILED -> "FAILED";
            case DEFERRED -> "DEFERRED";
        };
        String reason = e.getFailureCode() != null && e.getFailureCode().matches("[A-Z0-9_]{1,64}") ? e.getFailureCode() : null;
        return new Receipt(AllocationPlanReference.execution(owner, e.getId()), AllocationPlanReference.line(owner, item.getId()),
                status, e.getRequestedAmount(), successful(e) ? e.getExecutedAmount() : null,
                state.pending().contains(item.getId()) ? null : state.remaining(item),
                e.getExecutedAt() == null ? e.getAcceptedAt() : e.getExecutedAt(), reason,
                successful(e) && item.getPurpose() == AllocationPurpose.SECURITIES_DEPOSIT);
    }

    private static String category(AllocationItem i) {
        return switch (i.getPurpose()) {
            case LIVING_RESERVE -> "LIVING";
            case EXTRA_CASH_RESERVE -> "EXTRA_CASH";
            case REQUIRED_PAYMENT -> "REQUIRED_DEBT";
            case EXTRA_REPAYMENT -> "EXTRA_DEBT";
            case SAVING_DEPOSIT -> "SAVING";
            case SECURITIES_DEPOSIT -> "INVESTMENT";
            default -> throw conflict();
        };
    }
    private static String safeRef(String s) { return s == null || s.isBlank() || s.length() > 128 ? null : s; }
    private static boolean positive(Long n) { return WonAmount.isValid(n) && n > 0; }
    private static boolean successful(AllocationExecution e) {
        return e.getStatus() == ExecutionStatus.EXECUTED || e.getStatus() == ExecutionStatus.PARTIALLY_EXECUTED;
    }
    private static long add(long a, long b) {
        if (a < 0 || b < 0 || a > WonAmount.MAX_KRW - b) throw conflict();
        return a + b;
    }
    private static BusinessException conflict() { return new BusinessException(ErrorCode.SYNC_CONFLICT); }
    private static BusinessException notFound() { return new BusinessException(ErrorCode.NOT_FOUND); }
    private static BusinessException unavailable() { return new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE); }
}
