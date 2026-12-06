package com.won.payday.dashboard.service;

import com.won.payday.account.domain.CardBill;
import com.won.payday.ai.service.VariableLivingForecast;
import com.won.payday.allocation.domain.AllocationItem;
import com.won.payday.allocation.domain.AllocationPlan;
import com.won.payday.expense.domain.ExpenseSchedule;
import com.won.payday.expense.domain.PlannedCashflow;
import com.won.payday.global.domain.FinanceEnums.*;
import com.won.payday.global.domain.WonAmount;
import com.won.payday.transaction.domain.BankTransaction;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Decision;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;

/** 적용 원금 안의 생활비 막대. 원천과 귀속이 확인되지 않으면 0으로 위장하지 않는다. */
final class LivingBudgetProjection {
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    record Amounts(Long reserved, Long remaining, Long spent) {
        static Amounts unknown() { return new Amounts(null, null, null); }
    }
    private enum Position { BEFORE, AFTER, UNKNOWN }
    private LivingBudgetProjection() {}

    static Amounts project(AllocationPlan plan, List<AllocationItem> items, OffsetDateTime asOf,
            Set<Long> ownAccounts, List<BankTransaction> bank, Map<Long, Decision> bankDecisions,
            Map<Long, Decision> cardDecisions, List<ExpenseSchedule> expenses, List<PlannedCashflow> flows,
            List<CardBill> bills, VerifiedPlannedPayments payments) {
        if (plan == null || plan.getStatus() == PlanStatus.CANCELLED || plan.getAppliedSourceAsOf() == null
                || plan.getThisPayday() == null || plan.getNextPayday() == null || asOf == null) return Amounts.unknown();
        var cutoff = plan.getAppliedSourceAsOf();
        LocalDate first = plan.getThisPayday(), end = plan.getNextPayday(), today = day(asOf);
        if (cutoff.isAfter(asOf) || !inCycle(day(cutoff), first, end) || !inCycle(today, first, end)
                || end.isAfter(first.plusMonths(2)))
            return Amounts.unknown();
        var living = items.stream().filter(i -> Objects.equals(i.getPlanVersion(), plan.getPlanVersion())
                && i.getPurpose() == AllocationPurpose.LIVING_RESERVE).toList();
        // 현행 후보는 생활비를 한 계좌/한 행으로 확보한다. 복수 계좌 배분 귀속은 임의 결정하지 않는다.
        if (living.size() != 1) return Amounts.unknown();
        var item = living.getFirst();
        Long account = item.getPaymentAccountId(), budget = item.getPlannedAmount();
        if (account == null || !ownAccounts.contains(account) || !WonAmount.isValid(budget)
                || item.getExecutionTiming() != ExecutionTiming.KEEP || item.getStatus() == ItemStatus.CANCELLED)
            return Amounts.unknown();
        Long reserved = reserved(account, first, end, day(cutoff), expenses, flows, bills, payments);
        Long spent = spent(account, cutoff, asOf, first, end, bank, bankDecisions, cardDecisions, payments);
        // API는 음수 잔여/초과액 표현 계약이 없다. 실제 초과를 0 또는 임의 절삭으로 위장하지 않는다.
        if (reserved == null || spent == null || reserved > budget || spent > budget - reserved) return Amounts.unknown();
        return new Amounts(reserved, budget - reserved - spent, spent);
    }

    private static Long reserved(Long account, LocalDate first, LocalDate end, LocalDate appliedDay, List<ExpenseSchedule> expenses,
                                 List<PlannedCashflow> flows, List<CardBill> bills, VerifiedPlannedPayments payments) {
        var schedules = expenses.stream().collect(Collectors.toMap(ExpenseSchedule::getId, e -> e));
        var cardFlows = new HashMap<Long, PlannedCashflow>();
        long sum = 0;
        for (var f : flows) {
            if (f.getStatus() == PlannedCashflowStatus.CANCELLED) continue;
            if (f.getCardBillId() != null) {
                if (cardFlows.putIfAbsent(f.getCardBillId(), f) != null) return null;
                continue; // 청구서가 카드 사용/예정/실제 출금의 단일 예정 기준이다.
            }
            if (f.getSourceKind() != CashflowSourceKind.EXPENSE || f.getDirection() != PlannedCashflowDirection.OUT) continue;
            var e = schedules.get(f.getExpenseScheduleId());
            if (e == null) return null;
            if (!Boolean.TRUE.equals(e.getActive()) || e.getPurpose() != ExpensePurpose.LIVING) continue;
            if (!inCycle(VerifiedPlannedPayments.due(f), first, end)) continue;
            if (e.getPaymentCardId() != null || e.getPaymentMethod() != PaymentMethod.BANK
                    || e.getOriginCashflowId() != null || !Objects.equals(e.getPaymentAccountId(), f.getPaymentAccountId())
                    || !Objects.equals(account, f.getPaymentAccountId())) return null;
            // 이미 생활비 전망에 확보된 변동 예측은 확정 미납 의무가 아니다.
            if (VariableLivingForecast.matches(f, e, appliedDay, end) && payments.flowLinks(f.getId()).isEmpty()) continue;
            Long remaining = payments.livingRemaining(f);
            if (remaining == null || sum > WonAmount.MAX_KRW - remaining) return null;
            sum += remaining;
        }
        // 활성 생활비 일정의 회차가 누락된 경우 실제 예정액이 0이라고 단정하지 않는다.
        for (var e : expenses) {
            if (!Boolean.TRUE.equals(e.getActive()) || e.getPurpose() != ExpensePurpose.LIVING) continue;
            if (e.getScheduleType() == ExpenseScheduleType.ONE_TIME) {
                if (e.getExpenseDate() == null) return null;
                if (inCycle(e.getExpenseDate(), first, end) && !represented(e, e.getExpenseDate(), flows)) return null;
            } else if (e.getScheduleType() == ExpenseScheduleType.RECURRING) {
                if (e.getDayOfMonth() == null || e.getDayOfMonth() < 1 || e.getDayOfMonth() > 31 || e.getStartDate() == null) return null;
                for (YearMonth m = YearMonth.from(first); !m.isAfter(YearMonth.from(end)); m = m.plusMonths(1)) {
                    LocalDate nominal = m.atDay(Math.min(e.getDayOfMonth(), m.lengthOfMonth()));
                    if (inCycle(nominal, first, end) && !nominal.isBefore(e.getStartDate())
                            && (e.getEndDate() == null || !nominal.isAfter(e.getEndDate()))
                            && !represented(e, nominal, flows)) return null;
                }
            } else return null;
        }
        for (var b : bills) {
            var f = cardFlows.remove(b.getId());
            LocalDate due = payments.cardDue(b);
            if (due == null) {
                if (b.getStatus() == CardBillStatus.PAID && Objects.equals(payments.billRemaining(b), 0L)) continue;
                return null;
            }
            if (!inCycle(due, first, end)) continue;
            Long remaining = f == null ? payments.billRemaining(b) : payments.remaining(f);
            if (remaining == null) return null;
            if (remaining == 0) continue; // 검증된 완납은 타 계좌라도 추가 배정 의무가 없다.
            if (!Objects.equals(account, b.getSettlementAccountId()) || sum > WonAmount.MAX_KRW - remaining) return null;
            sum += remaining;
        }
        // 연결되지 않은 청구서 FK는 누락으로 해석하지 않는다.
        if (cardFlows.values().stream().anyMatch(f -> inCycle(VerifiedPlannedPayments.due(f), first, end))) return null;
        return sum;
    }

    private static boolean represented(ExpenseSchedule e, LocalDate nominal, List<PlannedCashflow> flows) {
        return flows.stream().filter(f -> Objects.equals(f.getExpenseScheduleId(), e.getId())
                && Objects.equals(f.getScheduledDate(), nominal) && f.getStatus() != PlannedCashflowStatus.CANCELLED
                && f.getExpectedProcessingDate() != null).count() == 1;
    }

    private static Long spent(Long account, OffsetDateTime cutoff, OffsetDateTime asOf, LocalDate first, LocalDate end,
                              List<BankTransaction> bank, Map<Long, Decision> bankDecisions,
                              Map<Long, Decision> cardDecisions, VerifiedPlannedPayments payments) {
        if (cutoff.isEqual(asOf)) return 0L; // 검산 원천 시각 이후의 시간 구간 자체가 없음.
        var byId = bank.stream().collect(Collectors.toMap(BankTransaction::getId, t -> t));
        long sum = 0;
        for (var t : bank) {
            if (!Objects.equals(account, t.getAccountId()) || t.getDedupStatus() == DedupStatus.DUPLICATE
                    || !inCycle(t.getTransDate(), first, end)) continue;
            Position pos = position(t, cutoff, asOf);
            if (pos == Position.BEFORE) continue;
            Long delta;
            if (t.getReversalOfId() == null) {
                delta = debit(t, first, end, bankDecisions, cardDecisions, payments);
            } else {
                var original = byId.get(t.getReversalOfId());
                if (original == null || original.getReversalOfId() != null
                        || !Objects.equals(original.getAccountId(), t.getAccountId())) return null;
                var d = bankDecisions.get(t.getId());
                Long before = debit(original, first, end, bankDecisions, cardDecisions, payments);
                if (before == null || d == null || !WonAmount.isValid(t.getAmount())) return null;
                if (before == 0) delta = 0L;
                else if (!Objects.equals(d.forecastConsumptionKrw(), -t.getAmount())
                        || !Objects.equals(d.accountMovementKrw(), t.getAmount())) return null;
                else {
                    Position origin = position(original, cutoff, asOf);
                    if (origin == Position.UNKNOWN) return null;
                    delta = origin == Position.AFTER ? -t.getAmount() : 0L;
                }
            }
            if (delta == null || pos == Position.UNKNOWN && delta != 0) return null;
            try { sum = Math.addExact(sum, delta); } catch (ArithmeticException e) { return null; }
        }
        return WonAmount.isValid(sum) ? sum : null;
    }

    private static Long debit(BankTransaction t, LocalDate first, LocalDate end, Map<Long, Decision> bankDecisions,
                              Map<Long, Decision> cardDecisions, VerifiedPlannedPayments payments) {
        var d = bankDecisions.get(t.getId());
        if (t.getDirection() == TransactionDirection.IN && t.getReversalOfId() == null) return 0L;
        if (d == null || t.getDirection() != TransactionDirection.OUT || t.getDedupStatus() != DedupStatus.CONFIRMED
                || !WonAmount.isValid(t.getAmount()) || !Objects.equals(d.accountMovementKrw(), -t.getAmount())) return null;
        var links = payments.bankLinks(t.getId());
        if (links.stream().anyMatch(m -> m.getMatchStatus() != TransactionMatchStatus.CONFIRMED)) return null;
        if (d.category() == TransactionCategory.FIXED_LIVING || d.category() == TransactionCategory.VARIABLE_INCLUDED) {
            if (links.stream().anyMatch(m -> m.getMatchType() != TransactionMatchType.SCHEDULE_PAYMENT)) return null;
            return Objects.equals(d.forecastConsumptionKrw(), t.getAmount()) && Boolean.TRUE.equals(d.consumptionIncluded())
                    ? t.getAmount() : null;
        }
        if (d.category() == TransactionCategory.TRANSFER_DUPLICATE) {
            if (Objects.equals(d.externalMovementKrw(), 0L) && !d.reviewRequired()) return 0L; // 검증된 내부 이체
            if (d.reviewRequired() || !Objects.equals(d.externalMovementKrw(), -t.getAmount())) return null;
            var cardLinks = links.stream().filter(m -> m.getMatchType() == TransactionMatchType.CARD_SETTLEMENT
                    || m.getMatchType() == TransactionMatchType.DEBIT_CARD).toList();
            if (cardLinks.size() != 1 || !Objects.equals(cardLinks.getFirst().getMatchedAmount(), t.getAmount())) return null;
            var link = cardLinks.getFirst();
            if (link.getMatchType() == TransactionMatchType.CARD_SETTLEMENT) {
                var bill = payments.bill(link.getCardBillId());
                return bill != null && inCycle(payments.cardDue(bill), first, end) && payments.billRemaining(bill) != null
                        ? t.getAmount() : null;
            }
            var card = cardDecisions.get(link.getCardUsageId());
            if (card == null || card.reviewRequired() || card.forecastConsumptionKrw() == null) return null;
            if (Boolean.TRUE.equals(card.consumptionIncluded()) && Objects.equals(card.forecastConsumptionKrw(), t.getAmount()))
                return t.getAmount();
            return Objects.equals(card.forecastConsumptionKrw(), 0L) && Boolean.FALSE.equals(card.consumptionIncluded()) ? 0L : null;
        }
        if (d.status() == ClassificationStatus.CONFIRMED && !d.reviewRequired()
                && Set.of(TransactionCategory.FIXED_DEBT, TransactionCategory.FIXED_SAVING, TransactionCategory.VARIABLE_EXCLUDED)
                    .contains(d.category()) && Objects.equals(d.forecastConsumptionKrw(), 0L)) return 0L;
        // '잘 모르겠어요'는 예측 제외이지 실제 사용액이 0이라는 의미가 아니다.
        return null;
    }

    private static Position position(BankTransaction t, OffsetDateTime cutoff, OffsetDateTime asOf) {
        if (t.getTransAt() != null) return t.getTransAt().isAfter(cutoff) && !t.getTransAt().isAfter(asOf)
                ? Position.AFTER : Position.BEFORE;
        if (t.getTransDate().isBefore(day(cutoff)) || t.getTransDate().isAfter(day(asOf))) return Position.BEFORE;
        return t.getTransDate().equals(day(cutoff)) ? Position.UNKNOWN : Position.AFTER;
    }
    private static LocalDate day(OffsetDateTime t) { return t.atZoneSameInstant(KST).toLocalDate(); }
    private static boolean inCycle(LocalDate d, LocalDate first, LocalDate end) {
        return d != null && !d.isBefore(first) && d.isBefore(end);
    }
}
