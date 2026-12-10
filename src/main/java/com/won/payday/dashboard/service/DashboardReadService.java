package com.won.payday.dashboard.service;

import com.won.payday.account.repository.BankAccountRepository;
import com.won.payday.account.repository.CardBillRepository;
import com.won.payday.account.repository.SavingsContractRepository;
import com.won.payday.allocation.domain.AllocationItem;
import com.won.payday.allocation.domain.AllocationPlan;
import com.won.payday.allocation.repository.AllocationItemRepository;
import com.won.payday.allocation.repository.AllocationPlanRepository;
import com.won.payday.allocation.service.AllocationPlanReference;
import com.won.payday.dashboard.dto.DashboardDtos.*;
import com.won.payday.dashboard.dto.DashboardDtos.Certainty;
import com.won.payday.execution.domain.AllocationExecution;
import com.won.payday.execution.repository.AllocationExecutionRepository;
import com.won.payday.expense.domain.PlannedCashflow;
import com.won.payday.expense.repository.ExpenseScheduleRepository;
import com.won.payday.expense.repository.PlannedCashflowRepository;
import com.won.payday.expense.service.SetupReferences;
import com.won.payday.global.domain.FinanceEnums.*;
import com.won.payday.global.domain.WonAmount;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.member.repository.PaydayUserRepository;
import com.won.payday.member.service.SetupReceipts;
import com.won.payday.mydata.service.MockMydataPolicy.Scope;
import com.won.payday.mydata.service.MockMydataService;
import com.won.payday.mydata.service.MockMydataService.VerifiedSync;
import com.won.payday.mydata.service.SavingsMaturityDisplay;
import com.won.payday.mydata.service.VerifiedTransactionReader;
import com.won.payday.payday.domain.PaydaySetting;
import com.won.payday.payday.repository.PaydaySettingRepository;
import com.won.payday.payday.service.PayrollCalendar;
import com.won.payday.payday.service.PayrollSettingsService;
import com.won.payday.transaction.domain.BankTransaction;
import com.won.payday.transaction.repository.BankTransactionRepository;
import com.won.payday.transaction.repository.TransactionMatchRepository;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Decision;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Source;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * #23 1차: 첫 대시보드, 원천 금융 캘린더, 영구 이력.
 * GET은 계획/실행/분석을 생성·수정하지 않으며 AI를 호출하지 않는다.
 * 동일 고객 잠금과 원천 증빙을 재사용한다. PostgreSQL의 SELECT FOR UPDATE가 필요해
 * 트랜잭션은 readOnly로 지정하지 않는다(조회 자체는 데이터 변경 없음).
 * 적용 후 생활비·직접 실행 및 견적 상세는
 * #91/#57/#92의 저장 계약과 함께 완성한다.
 */
@Service
@RequiredArgsConstructor
public class DashboardReadService {
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private final MockMydataService mydata;
    private final VerifiedTransactionReader verifiedTransactions;
    private final BankTransactionRepository transactions;
    private final BankAccountRepository accounts;
    private final CardBillRepository cardBills;
    private final PaydaySettingRepository settings;
    private final PlannedCashflowRepository flows;
    private final ExpenseScheduleRepository expenses;
    private final SavingsContractRepository savings;
    private final TransactionMatchRepository matches;
    private final AllocationPlanRepository plans;
    private final AllocationItemRepository items;
    private final AllocationExecutionRepository executions;
    private final PaydayUserRepository users;
    private final AppliedPlanReadService appliedPlans;
    private final SetupReceipts setupReceipts;

    private record Snapshot(VerifiedSync proof, LocalDate asOfDay, List<BankTransaction> bank,
                            Map<Long, Decision> decisions, Map<Long, Decision> cardDecisions, PaydaySetting setting,
                            Set<Long> accountIds, List<BankTransaction> salaries) {}

    @Transactional
    public Home home(long owner) {
        var s = snapshot(owner);
        var applied = plans.findAllOwnedByUserId(owner);
        var firstCompleted = setupReceipts.firstCompletedAt(owner);
        String availableSalaryId = firstCompleted == null ? null : latestUnapplied(s.salaries(), applied);
        String currentSalaryId = availableSalaryId != null
                && SetupReceipts.isNewSalary(s.salaries().getFirst().getTransAt(), firstCompleted)
                ? availableSalaryId : null;
        var pending = appliedPlans.pending(owner, applied);
        // 지난 회차의 미실행 항목은 유지하되 생활비 막대는 현재 확인 급여의 적용안 하나만 사용한다.
        var living = LivingBudgetProjection.Amounts.unknown();
        if (!s.salaries().isEmpty()) {
            var latest = s.salaries().getFirst();
            var current = applied.stream().filter(p -> Objects.equals(p.getDepositTxnId(), latest.getId())).toList();
            if (current.size() > 1) throw conflict();
            if (current.size() == 1 && current.getFirst().getAppliedSourceAsOf() != null) {
                var plan = current.getFirst();
                var bills = cardBills.findAllOwnedByUserId(owner);
                var linked = matches.findAllOwnedByUserId(owner);
                var planned = flows.findAllOwnedByUserId(owner);
                var payments = new VerifiedPlannedPayments(s.bank(), s.decisions(), bills, planned, linked, s.proof().sourceAsOf());
                living = LivingBudgetProjection.project(plan, items.findOwnedByPlanIds(owner, List.of(plan.getId())),
                        s.proof().sourceAsOf(), s.accountIds(), s.bank(), s.decisions(), s.cardDecisions(),
                        expenses.findAllOwnedByUserId(owner), planned, bills, payments);
            }
        }
        recheck(owner, s.proof());
        return new Home(!applied.isEmpty(), living.reserved(), living.remaining(), living.spent(), pending,
                currentSalaryId, availableSalaryId, s.proof().sourceAsOf());
    }

    @Transactional
    public Calendar calendar(long owner, String requestedMonth) {
        YearMonth month = CalendarProjection.month(requestedMonth);
        var s = snapshot(owner);
        var entries = new ArrayList<CalendarEntry>();
        for (var t : s.bank()) {
            if (!YearMonth.from(t.getTransDate()).equals(month)) continue;
            var decision = s.decisions().get(t.getId());
            if (decision == null) continue;
            // 분류 미확인과 실제 계좌 거래의 존재를 구분한다. 중복 가능 거래의 외부 흐름을
            // 임의로 합산하지 않되, 확인된 계좌 입출금은 미확인 표시로 보존한다.
            Long verifiedMovement = decision.externalMovementKrw();
            if (verifiedMovement == null && t.getDedupStatus() == DedupStatus.CONFIRMED
                    && t.getCategory() != TransactionCategory.TRANSFER_DUPLICATE
                    && t.getReversalOfId() == null) verifiedMovement = decision.accountMovementKrw();
            if (verifiedMovement == null) continue;
            long movement = verifiedMovement;
            if (movement == 0 || movement > WonAmount.MAX_KRW || movement < -WonAmount.MAX_KRW) continue;
            entries.add(new CalendarEntry(ref(owner, "calendar-bank", t.getId()), t.getTransDate(),
                    movement > 0 ? Direction.IN : Direction.OUT, Math.abs(movement),
                    bankLabel(decision.category(), movement), State.POSTED,
                    decision.externalMovementKrw() == null ? Certainty.UNKNOWN : Certainty.CONFIRMED));
        }
        var planned = flows.findAllOwnedByUserId(owner);
        var ownBills = cardBills.findAllOwnedByUserId(owner);
        var ownMatches = matches.findAllOwnedByUserId(owner);
        var payments = new VerifiedPlannedPayments(s.bank(), s.decisions(), ownBills, planned, ownMatches, s.proof().sourceAsOf());
        var ownedExpenses = expenses.findAllOwnedByUserId(owner);
        var activeExpenses = ownedExpenses.stream().filter(e -> Boolean.TRUE.equals(e.getActive()))
                .collect(Collectors.toMap(e -> e.getId(), e -> e));
        // 수정안의 실제 예정 지급이 존재할 때만 원천 예정 건을 중복 표시하지 않는다.
        Set<Long> replacedOrigins = activeExpenses.values().stream()
                .filter(e -> e.getOriginCashflowId() != null && planned.stream().anyMatch(f ->
                        Objects.equals(f.getExpenseScheduleId(), e.getId())
                        && f.getStatus() == PlannedCashflowStatus.SCHEDULED))
                .map(e -> e.getOriginCashflowId()).collect(Collectors.toSet());
        Set<Long> linkedFlows = ownMatches.stream()
                .filter(m -> m.getPlannedCashflowId() != null && m.getMatchStatus() != TransactionMatchStatus.REJECTED)
                .map(m -> m.getPlannedCashflowId()).collect(Collectors.toSet());
        for (var f : planned) {
            if (f.getSourceKind() == CashflowSourceKind.SAVINGS_MATURITY || replacedOrigins.contains(f.getId())
                    || (f.getStatus() != PlannedCashflowStatus.SCHEDULED && f.getStatus() != PlannedCashflowStatus.PARTIALLY_PAID)
                    || f.getPaymentAccountId() == null || !s.accountIds().contains(f.getPaymentAccountId())
                    || f.getExpenseScheduleId() != null && !activeExpenses.containsKey(f.getExpenseScheduleId()))
                continue;
            LocalDate due = f.getExpectedProcessingDate() == null ? f.getScheduledDate() : f.getExpectedProcessingDate();
            if (due == null || due.isBefore(s.asOfDay()) || !YearMonth.from(due).equals(month)) continue;
            // 같은 날·계좌·방향·금액의 실제 원천이 있으면 미연결 예정 건을 중복 표시하지 않는다.
            Direction direction = f.getDirection() == PlannedCashflowDirection.IN ? Direction.IN : Direction.OUT;
            boolean partial = f.getStatus() == PlannedCashflowStatus.PARTIALLY_PAID;
            Long amount = payments.remaining(f);
            // 부분 납부 및 카드 청구의 잔여분은 실제 매칭으로만 확인한다.
            if (partial || f.getSourceKind() == CashflowSourceKind.CARD) {
                if (amount == null || amount == 0) continue;
            } else {
                if (linkedFlows.contains(f.getId()) || f.getMatchedTransactionId() != null || f.getProcessedAt() != null
                        || possiblySettled(s, f, due, direction)) continue;
                // 기존 미확인 예정값은 금액 null로 유지한다.
                if (amount != null && amount == 0) continue;
            }
            var certainty = amount == null || f.getExpectedProcessingDate() == null || !WonAmount.isValid(f.getAmount())
                    ? Certainty.UNKNOWN : Certainty.valueOf(f.getCertainty().name());
            State state = certainty == Certainty.CONFIRMED ? State.SCHEDULED : State.ESTIMATED;
            String label = f.getExpenseScheduleId() == null ? flowLabel(f)
                    : activeExpenses.get(f.getExpenseScheduleId()).getName();
            entries.add(new CalendarEntry(ref(owner, "calendar-flow", f.getId()), due, direction,
                    amount, label, state, certainty));
        }
        addEstimatedSalary(owner, month, s, entries);
        addMaturities(owner, s, planned, linkedFlows, entries);
        // 영구 직접 실행 예정 및 검증된 출금 원천과 연결된 성공 실행만 대조한다.
        // #92의 원천 저장/부분 기관 지급이 불완전할 때는 상세 투영에서 503으로 차단한다.
        entries.addAll(appliedPlans.calendarEntries(owner, plans.findAllOwnedByUserId(owner), month,
                s.asOfDay(), s.bank(), s.decisions(), planned, linkedFlows, entries));
        recheck(owner, s.proof());
        return CalendarProjection.project(month, entries);
    }

    @Transactional
    public History history(long owner, String cursor, int limit) {
        if (limit < 1 || limit > 100) throw new BusinessException(ErrorCode.INVALID_INPUT);
        if (cursor != null && !AllocationPlanReference.isPlanRef(cursor))
            throw new BusinessException(ErrorCode.INVALID_CURSOR);
        users.lockAuthenticatedCustomer(owner).orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED));
        // 기존 불투명 UUID 커서는 역변환할 수 없다. 커서가 있을 때만 소유 고객의
        // 식별자·급여일 투영으로 검증하고, 계획 자체는 DB에서 limit+1개만 읽는다.
        var pageRequest = PageRequest.of(0, limit + 1);
        List<AllocationPlan> ordered;
        if (cursor == null) {
            ordered = plans.findOwnedHistoryPage(owner, pageRequest);
        } else {
            var anchor = plans.findOwnedCursorKeys(owner).stream()
                    .filter(key -> AllocationPlanReference.of(key.getId(), key.getDepositTxnId()).equals(cursor))
                    .findFirst().orElseThrow(() -> new BusinessException(ErrorCode.INVALID_CURSOR));
            ordered = plans.findOwnedHistoryPageAfter(owner, anchor.getThisPayday(), anchor.getId(), pageRequest);
        }
        if (ordered.isEmpty()) return new History(List.of(), null);
        boolean hasNext = ordered.size() > limit;
        var page = ordered.subList(0, Math.min(ordered.size(), limit));
        var planIds = page.stream().map(AllocationPlan::getId).toList();
        var ownExecutions = executions.findOwnedByPlanIds(owner, planIds).stream()
                .filter(DashboardReadService::successful).toList();
        var executionsByPlan = ownExecutions.stream().collect(Collectors.groupingBy(AllocationExecution::getPlanId));
        var itemIds = ownExecutions.stream().map(AllocationExecution::getItemId).collect(Collectors.toSet());
        var ownItems = itemIds.isEmpty() ? Map.<Long, AllocationItem>of()
                : items.findOwnedByIds(owner, itemIds).stream().collect(Collectors.toMap(i -> i.getId(), i -> i));
        Set<Long> transactionIds = page.stream().map(AllocationPlan::getDepositTxnId)
                .collect(Collectors.toCollection(HashSet::new));
        ownExecutions.stream().map(AllocationExecution::getMockTransactionId)
                .filter(Objects::nonNull).forEach(transactionIds::add);
        var ownTransactions = transactions.findOwnedByIds(owner, transactionIds).stream()
                .collect(Collectors.toMap(BankTransaction::getId, t -> t));
        var rows = new ArrayList<HistoryRow>();
        var seenTransactions = new HashSet<Long>();
        for (var plan : page) {
            var salary = ownTransactions.get(plan.getDepositTxnId());
            if (salary == null || salary.getSourceRowKey() == null || !WonAmount.isValid(plan.getPrincipalAmount())
                    || plan.getPrincipalAmount() <= 0) throw conflict();
            long actual = 0;
            var succeededByItem = new HashMap<Long, Long>();
            for (var execution : executionsByPlan.getOrDefault(plan.getId(), List.of())) {
                var item = ownItems.get(execution.getItemId());
                if (item == null || !Objects.equals(item.getPlanId(), plan.getId())
                        || !Objects.equals(item.getPlanVersion(), execution.getPlanVersion())
                        || !WonAmount.isValid(execution.getExecutedAmount()) || execution.getExecutedAmount() <= 0
                        || execution.getExecutedAt() == null || execution.getMockResultKey() == null)
                    throw conflict();
                // 현재 업무 버전의 성공액만 합산. 과거 실행은 상세 증빙에서 별도 제공한다.
                if (!Objects.equals(execution.getPlanVersion(), plan.getPlanVersion())) continue;
                var debit = ownTransactions.get(execution.getMockTransactionId());
                if (debit == null || debit.getDirection() != TransactionDirection.OUT
                        || debit.getDedupStatus() != DedupStatus.CONFIRMED || debit.getReversalOfId() != null
                        || !Objects.equals(debit.getAccountId(), item.getPaymentAccountId())
                        || !Objects.equals(debit.getAmount(), execution.getExecutedAmount())
                        || transactions.hasRelatedReversal(owner, execution.getMockTransactionId())
                        || !seenTransactions.add(execution.getMockTransactionId())) throw conflict();
                long itemTotal = add(succeededByItem.getOrDefault(item.getId(), 0L), execution.getExecutedAmount());
                if (!WonAmount.isValid(item.getPlannedAmount()) || itemTotal > item.getPlannedAmount()) throw conflict();
                succeededByItem.put(item.getId(), itemTotal);
                actual = add(actual, execution.getExecutedAmount());
            }
            if (actual > plan.getPrincipalAmount()) throw conflict();
            rows.add(new HistoryRow(AllocationPlanReference.of(plan), salary.getSourceRowKey(),
                    role(plan.getSelectedRole()), plan.getPrincipalAmount(), actual,
                    plan.getStatus() == PlanStatus.CONFIRMED ? "APPROVED" : plan.getStatus().name(),
                    plan.getThisPayday()));
        }
        return new History(List.copyOf(rows), hasNext ? rows.getLast().planId() : null);
    }

    private Snapshot snapshot(long owner) {
        var proof = mydata.requireVerifiedSync(owner);
        var batch = verifiedTransactions.read(owner);
        if (!proof.syncId().equals(batch.syncId()) || !proof.sourceAsOf().isEqual(batch.sourceAsOf())) throw conflict();
        LocalDate day = proof.sourceAsOf().atZoneSameInstant(KST).toLocalDate();
        var ownAccounts = accounts.findAllOwnedByUserId(owner);
        var accountIds = ownAccounts.stream().filter(a -> "KRW".equals(a.getCurrencyCode()))
                .map(a -> a.getId()).collect(Collectors.toUnmodifiableSet());
        var bank = transactions.findAllOwnedByUserId(owner).stream().filter(t -> accountIds.contains(t.getAccountId()))
                .filter(t -> !t.getTransDate().isAfter(day) && (t.getTransAt() == null
                        || !t.getTransAt().isAfter(proof.sourceAsOf())
                        && t.getTransDate().equals(t.getTransAt().atZoneSameInstant(KST).toLocalDate()))).toList();
        var decisions = batch.decisions().stream().filter(d -> d.ref().source() == Source.BANK)
                .collect(Collectors.toMap(d -> d.ref().id(), d -> d));
        var rows = settings.findAllOwnedByUserId(owner);
        if (rows.size() > 1) throw conflict();
        var storedSetting = rows.isEmpty() ? null : rows.getFirst();
        var setting = storedSetting != null && storedSetting.getCompanyMatchToken() != null
                && !storedSetting.getCompanyMatchToken().isBlank() && storedSetting.getSalaryNotificationEnabled() != null
                && storedSetting.getPaydayDayOfMonth() != null && storedSetting.getPaydayDayOfMonth() >= 1
                && storedSetting.getPaydayDayOfMonth() <= 31 && ownAccounts.stream().anyMatch(a ->
                Objects.equals(a.getId(), storedSetting.getSalaryAccountId()) && PayrollSettingsService.eligible(a, proof))
                ? storedSetting : null;
        var cardDecisions = batch.decisions().stream().filter(d -> d.ref().source() == Source.CARD)
                .collect(Collectors.toMap(d -> d.ref().id(), d -> d));
        return new Snapshot(proof, day, bank, decisions, cardDecisions, setting, accountIds, confirmedSalaries(bank, decisions, setting));
    }

    static List<BankTransaction> confirmedSalaries(List<BankTransaction> bank, Map<Long, Decision> decisions,
                                                   PaydaySetting configured) {
        if (configured == null) return List.of();
        var reversed = bank.stream().map(BankTransaction::getReversalOfId).filter(Objects::nonNull).collect(Collectors.toSet());
        return bank.stream()
                .filter(t -> Objects.equals(t.getAccountId(), configured.getSalaryAccountId())
                        && decisions.containsKey(t.getId()) && decisions.get(t.getId()).salaryEligible()
                        && (PayrollCalendar.matchesPayday(t.getTransDate(), configured.getPaydayDayOfMonth(),
                                configured.getPaydayShiftRule())
                            || com.won.payday.payday.service.GeneratedMockPayroll.matches(t,configured.getUserId()))
                        && t.getReversalOfId() == null && !reversed.contains(t.getId())
                        && t.getSourceRowKey() != null && !t.getSourceRowKey().isBlank()
                        && (t.getCounterpartyToken() == null || Objects.equals(t.getCounterpartyToken(), configured.getCompanyMatchToken())))
                .sorted(Comparator.comparing(BankTransaction::getTransDate)
                        .thenComparing(BankTransaction::getTransAt, Comparator.nullsFirst(Comparator.naturalOrder()))
                        .thenComparing(BankTransaction::getId).reversed()).toList();
    }

    static String latestUnapplied(List<BankTransaction> verifiedSalary, List<AllocationPlan> applied) {
        if (verifiedSalary.isEmpty()) return null;
        var latest = verifiedSalary.getFirst();
        // 최신 회차가 적용된 경우 이전 월급을 새 배분 대상으로 되살리지 않는다.
        return applied.stream().anyMatch(p -> Objects.equals(p.getDepositTxnId(), latest.getId()))
                ? null : latest.getSourceRowKey();
    }

    private static void addEstimatedSalary(long owner, YearMonth month, Snapshot s, List<CalendarEntry> entries) {
        if (s.setting() == null || s.setting().getPaydayShiftRule() != PayrollCalendar.RULE) return;
        Integer day = s.setting().getPaydayDayOfMonth();
        for (YearMonth nominal : List.of(month, month.plusMonths(1))) {
            var due = PayrollCalendar.expectedPayday(nominal, day).orElse(null);
            if (due == null || !YearMonth.from(due).equals(month) || due.isBefore(s.asOfDay())) continue;
            // 확인된 실제 급여가 같은 명목 회차에 있으면 날짜와 금액 모두 실제 입금만 표시한다.
            if (s.salaries().stream().anyMatch(t -> salaryCycle(t.getTransDate(), day).equals(nominal))) continue;
            entries.add(new CalendarEntry("calendar-salary-" + ownerRef(owner, nominal), due, Direction.IN,
                    null, "급여 입금 예정", State.ESTIMATED, Certainty.ESTIMATED));
        }
    }

    static YearMonth salaryCycle(LocalDate actual, Integer day) {
        YearMonth month = YearMonth.from(actual);
        return PayrollCalendar.expectedPayday(month.plusMonths(1), day).filter(actual::equals).isPresent()
                ? month.plusMonths(1) : month;
    }

    private void addMaturities(long owner, Snapshot s, List<PlannedCashflow> planned, Set<Long> linkedFlows,
                               List<CalendarEntry> entries) {
        var detail = s.proof().proofs().get(Scope.BANK_DETAIL.key);
        if (detail == null || !detail.complete()) return;
        for (var c : savings.findAllOwnedByUserId(owner)) {
            if (!detail.evidenceIds().contains(c.getSyncId()) || c.getBalanceAsOf() == null
                    || !c.getBalanceAsOf().isEqual(s.proof().sourceAsOf())
                    || c.getPaymentAccountId() == null || !s.accountIds().contains(c.getPaymentAccountId())) continue;
            var m = SavingsMaturityDisplay.fromVerifiedContract(c);
            if (m == null || m.amount() == null || m.payoutDate() == null) continue;
            LocalDate payout = LocalDate.parse(m.payoutDate());
            if (payout.isBefore(s.asOfDay())) continue;
            boolean settled = planned.stream().filter(f -> f.getSourceKind() == CashflowSourceKind.SAVINGS_MATURITY
                            && Objects.equals(f.getSavingsContractId(), c.getId()))
                    .anyMatch(f -> f.getStatus() != PlannedCashflowStatus.SCHEDULED
                            || f.getMatchedTransactionId() != null || f.getProcessedAt() != null
                            || linkedFlows.contains(f.getId()));
            // 지급 계좌에 계약 만기 이후 실제 입금 후보가 있으면 원천 매칭이 확정될 때까지
            // 예정 만기금을 추가하지 않는다. 금액만 같은 거래로 확정 매칭하지 않는다.
            boolean uncertainOverlap = s.bank().stream().anyMatch(t ->
                    Objects.equals(t.getAccountId(), c.getPaymentAccountId())
                    && t.getDirection() == TransactionDirection.IN
                    && !t.getTransDate().isBefore(c.getMaturityDate()));
            if (!settled && !uncertainOverlap)
                entries.add(new CalendarEntry(ref(owner, "calendar-maturity", c.getId()), payout, Direction.IN,
                        m.amount(), "예적금 만기금 지급 예정", State.SCHEDULED, Certainty.CONFIRMED));
        }
    }

    private static boolean possiblySettled(Snapshot s, PlannedCashflow f, LocalDate due, Direction direction) {
        return s.bank().stream().anyMatch(t -> Objects.equals(t.getAccountId(), f.getPaymentAccountId())
                && (t.getTransDate().equals(due) || t.getTransDate().equals(f.getScheduledDate()))
                && t.getDirection().name().equals(direction.name())
                && (f.getAmount() == null || Objects.equals(t.getAmount(), f.getAmount())));
    }

    private static String bankLabel(TransactionCategory category, long movement) {
        return switch (category) {
            case SALARY -> "급여 입금";
            case FIXED_LIVING, VARIABLE_INCLUDED -> movement > 0 ? "생활비 환불" : "생활비 지출";
            case FIXED_SAVING -> "저축·투자 납입";
            case FIXED_DEBT -> "대출 상환";
            case TRANSFER_DUPLICATE -> movement > 0 ? "입금" : "결제·이체";
            default -> movement > 0 ? "기타 입금" : "기타 출금";
        };
    }

    private static String flowLabel(PlannedCashflow f) {
        return switch (f.getSourceKind()) {
            case LOAN -> "대출 상환 예정";
            case CARD -> "카드대금 결제 예정";
            case SAVINGS -> "저축 납입 예정";
            case AUTO_TRANSFER -> "자동이체 예정";
            default -> f.getDirection() == PlannedCashflowDirection.IN ? "예정 수입" : "예정 지출";
        };
    }

    private static String role(String role) {
        if (role == null) return null;
        String value = role.toUpperCase(Locale.ROOT);
        if (!Set.of("PUDDING", "WIBEE", "DOOJI").contains(value)) throw conflict();
        return value;
    }

    private static boolean successful(AllocationExecution e) {
        return e.getStatus() == ExecutionStatus.EXECUTED || e.getStatus() == ExecutionStatus.PARTIALLY_EXECUTED;
    }

    private static long add(long a, long b) {
        if (a < 0 || b < 0 || a > WonAmount.MAX_KRW - b) throw conflict();
        return a + b;
    }

    private static String ref(long owner, String kind, long id) {
        return SetupReferences.ref(owner, kind, id);
    }

    private static String ownerRef(long owner, YearMonth month) {
        return com.won.payday.mydata.service.MockSourceReplay.sha256("calendar-salary:" + owner + ":" + month);
    }

    private void recheck(long owner, VerifiedSync proof) {
        if (!proof.equals(mydata.requireVerifiedSync(owner))) throw conflict();
    }

    private static BusinessException conflict() {
        return new BusinessException(ErrorCode.SYNC_CONFLICT);
    }
}
