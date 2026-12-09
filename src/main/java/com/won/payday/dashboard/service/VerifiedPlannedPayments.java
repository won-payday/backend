package com.won.payday.dashboard.service;

import com.won.payday.account.domain.CardBill;
import com.won.payday.account.service.CardBillBalance;
import com.won.payday.expense.domain.PlannedCashflow;
import com.won.payday.global.domain.FinanceEnums.*;
import com.won.payday.global.domain.WonAmount;
import com.won.payday.transaction.domain.BankTransaction;
import com.won.payday.transaction.domain.TransactionMatch;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Decision;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.stream.Collectors;

/** 동일 유효 금융 조회의 실제 출금 및 명시적 매칭으로 예정액 잔여분을 산정한다. 추측 매칭 금지. */
final class VerifiedPlannedPayments {
    private final Map<Long, BankTransaction> bank;
    private final Map<Long, Decision> decisions;
    private final Map<Long, CardBill> bills;
    private final List<TransactionMatch> links;
    private final Map<Long, PlannedCashflow> flows;
    private final Set<Long> reversed;
    private final OffsetDateTime asOf;

    VerifiedPlannedPayments(List<BankTransaction> bank, Map<Long, Decision> decisions,
                            List<CardBill> bills, List<PlannedCashflow> flows, List<TransactionMatch> links, OffsetDateTime asOf) {
        this.bank = bank.stream().collect(Collectors.toUnmodifiableMap(BankTransaction::getId, t -> t));
        this.decisions = decisions;
        this.bills = bills.stream().collect(Collectors.toUnmodifiableMap(CardBill::getId, b -> b));
        this.flows = flows.stream().collect(Collectors.toUnmodifiableMap(PlannedCashflow::getId, f -> f));
        this.links = links.stream().filter(m -> m.getMatchStatus() != TransactionMatchStatus.REJECTED).toList();
        this.reversed = bank.stream().filter(t -> t.getDedupStatus() != DedupStatus.DUPLICATE)
                .map(BankTransaction::getReversalOfId).filter(Objects::nonNull).collect(Collectors.toUnmodifiableSet());
        this.asOf = asOf;
    }

    CardBill bill(Long id) { return id == null ? null : bills.get(id); }

    List<TransactionMatch> bankLinks(long bankId) {
        return links.stream().filter(m -> Objects.equals(m.getBankTransactionId(), bankId)).toList();
    }

    List<TransactionMatch> flowLinks(long flowId) {
        return links.stream().filter(m -> Objects.equals(m.getPlannedCashflowId(), flowId)).toList();
    }

    LocalDate cardDue(CardBill b) {
        var linked = flows.values().stream().filter(f -> Objects.equals(f.getCardBillId(), b.getId())
                && f.getStatus() != PlannedCashflowStatus.CANCELLED).toList();
        if (linked.size() > 1) return null;
        return linked.isEmpty() ? b.getPaymentDueDate() : due(linked.getFirst());
    }

    Long livingRemaining(PlannedCashflow f) {
        for (var m : flowLinks(f.getId())) {
            var d = decisions.get(m.getBankTransactionId());
            var t = bank.get(m.getBankTransactionId());
            if (d == null || t == null || d.status() != ClassificationStatus.CONFIRMED || d.reviewRequired()
                    || !Boolean.TRUE.equals(d.consumptionIncluded())
                    || !Set.of(TransactionCategory.FIXED_LIVING, TransactionCategory.VARIABLE_INCLUDED).contains(d.category())
                    || !Objects.equals(d.forecastConsumptionKrw(), t.getAmount())) return null;
        }
        return remaining(f);
    }

    static LocalDate due(PlannedCashflow flow) {
        return flow.getExpectedProcessingDate() == null ? flow.getScheduledDate() : flow.getExpectedProcessingDate();
    }

    /** 단순 같은 날/금액은 지급 확정 근거가 아니다. 충돌 후보가 있으면 예정액을 합산하지 않는다. */
    boolean possibleUnlinked(PlannedCashflow f, Set<Long> linkedBankIds, Long balance) {
        return bank.values().stream().anyMatch(t -> !linkedBankIds.contains(t.getId())
                && t.getDedupStatus() != DedupStatus.DUPLICATE
                && Objects.equals(t.getAccountId(), f.getPaymentAccountId())
                && (Objects.equals(t.getTransDate(), due(f)) || Objects.equals(t.getTransDate(), f.getScheduledDate()))
                && t.getDirection().name().equals(f.getDirection().name())
                && (f.getAmount() == null || Objects.equals(t.getAmount(), f.getAmount())
                        || Objects.equals(t.getAmount(), balance)));
    }

    /** 카드 청구 잔여액은 은행 출금과 청구 paid_amount의 일치까지 확인한다. */
    Long billRemaining(CardBill b) {
        if (b == null || b.getStatus() == null || b.getAsOf() == null || !b.getAsOf().isEqual(asOf)
                || b.getSettlementAccountId() == null || !WonAmount.isValid(b.getPaidAmount())) return null;
        Long remaining;
        try {
            remaining = CardBillBalance.remaining(b.getStatus().name(), b.getConfirmedAmount(), b.getEstimatedAmount(),
                    b.getPaidAmount(), b.getUnpaidAmount(), b.getUnpaidInConfirmedAmount());
        } catch (ArithmeticException e) { return null; }
        if (!WonAmount.isValid(remaining)) return null;
        var matches = links.stream().filter(m -> m.getMatchType() == TransactionMatchType.CARD_SETTLEMENT
                && Objects.equals(m.getCardBillId(), b.getId())).toList();
        Long paid = matchedAmount(matches, b.getSettlementAccountId(), TransactionMatchType.CARD_SETTLEMENT);
        if (!Objects.equals(paid, b.getPaidAmount())) return null;
        if (b.getStatus() == CardBillStatus.PAID && remaining != 0
                || b.getStatus() == CardBillStatus.PARTIALLY_PAID && (remaining == 0 || paid == 0)
                || b.getStatus() == CardBillStatus.ESTIMATED && paid != 0
                || b.getStatus() == CardBillStatus.CONFIRMED && (remaining == 0 || paid != 0)) return null;
        return remaining;
    }

    /** 예정 행의 원래 금액과 검증된 납부액의 차이. null은 미확인(0과 다름). */
    Long remaining(PlannedCashflow f) {
        if (f == null || f.getId() == null || f.getPaymentAccountId() == null
                || f.getExpectedProcessingDate() == null || !WonAmount.isValid(f.getAmount())
                || f.getStatus() == null || f.getCertainty() == Certainty.UNKNOWN) return null;
        if (f.getStatus() == PlannedCashflowStatus.CANCELLED) return 0L;
        if (f.getStatus() != PlannedCashflowStatus.SCHEDULED && f.getStatus() != PlannedCashflowStatus.PARTIALLY_PAID
                && f.getStatus() != PlannedCashflowStatus.PAID) return null;
        var flowLinks = links.stream().filter(m -> Objects.equals(m.getPlannedCashflowId(), f.getId())).toList();
        if (f.getDirection() == PlannedCashflowDirection.IN) {
            return f.getStatus() == PlannedCashflowStatus.SCHEDULED && flowLinks.isEmpty()
                    && f.getMatchedTransactionId() == null && f.getProcessedAt() == null && !possibleUnlinked(f, Set.of(), f.getAmount())
                    ? f.getAmount() : null;
        }
        if (f.getDirection() != PlannedCashflowDirection.OUT) return null;
        Long paid;
        Set<Long> ids;
        if (f.getSourceKind() == CashflowSourceKind.CARD) {
            var bill = bill(f.getCardBillId());
            if (bill == null || !Objects.equals(bill.getSettlementAccountId(), f.getPaymentAccountId())) return null;
            Long balance = billRemaining(bill);
            if (balance == null || bill.getPaidAmount() > WonAmount.MAX_KRW - balance
                    || !Objects.equals(f.getAmount(), bill.getPaidAmount() + balance)) return null;
            paid = bill.getPaidAmount();
            ids = links.stream().filter(m -> m.getMatchType() == TransactionMatchType.CARD_SETTLEMENT
                    && Objects.equals(m.getCardBillId(), bill.getId()))
                    .map(TransactionMatch::getBankTransactionId).collect(Collectors.toSet());
            // 같은 카드 지급의 별도 일정 매칭은 같은 출금만 허용한다(금액을 다시 합산하지 않음).
            if (!flowLinks.isEmpty() && (!Objects.equals(matchedAmount(flowLinks, f.getPaymentAccountId(),
                    TransactionMatchType.SCHEDULE_PAYMENT), paid)
                    || !ids.equals(flowLinks.stream().map(TransactionMatch::getBankTransactionId).collect(Collectors.toSet()))))
                return null;
        } else {
            if (f.getCardBillId() != null) return null;
            paid = matchedAmount(flowLinks, f.getPaymentAccountId(), TransactionMatchType.SCHEDULE_PAYMENT);
            ids = flowLinks.stream().map(TransactionMatch::getBankTransactionId).collect(Collectors.toSet());
        }
        if (paid == null || paid > f.getAmount() || f.getMatchedTransactionId() != null && !ids.contains(f.getMatchedTransactionId())
                || f.getProcessedAt() != null && (paid == 0 || f.getProcessedAt().isAfter(asOf))) return null;
        long balance = f.getAmount() - paid;
        if (f.getStatus() == PlannedCashflowStatus.SCHEDULED && (paid != 0 || f.getMatchedTransactionId() != null || f.getProcessedAt() != null)
                || f.getStatus() == PlannedCashflowStatus.PARTIALLY_PAID && (paid == 0 || balance == 0)
                || f.getStatus() == PlannedCashflowStatus.PAID && balance != 0) return null;
        if (balance > 0 && possibleUnlinked(f, ids, balance)) return null;
        return balance;
    }

    /** 종류 간 이중 배정을 차단하되 동일 카드 지급의 명시된 일정 별칭만 한 번 센다. */
    private boolean withinDebit(BankTransaction t) {
        var rows = bankLinks(t.getId());
        var aliasedBills = new HashSet<Long>();
        long allocated = 0;
        for (var link : rows) {
            Long amount = link.getMatchedAmount();
            if (link.getMatchStatus() != TransactionMatchStatus.CONFIRMED || !WonAmount.isValid(amount)
                    || amount == 0 || amount > t.getAmount()) return false;
            if (link.getMatchType() == TransactionMatchType.SCHEDULE_PAYMENT && link.getPlannedCashflowId() != null) {
                var flow = flows.get(link.getPlannedCashflowId());
                if (flow != null && flow.getSourceKind() == CashflowSourceKind.CARD) {
                    var b = bill(flow.getCardBillId());
                    if (b == null || flow.getStatus() == PlannedCashflowStatus.CANCELLED
                            || !Objects.equals(flow.getPaymentAccountId(), t.getAccountId())
                            || !Objects.equals(b.getSettlementAccountId(), t.getAccountId())) return false;
                    var cardRows = rows.stream().filter(m -> m.getMatchType() == TransactionMatchType.CARD_SETTLEMENT
                            && Objects.equals(m.getCardBillId(), b.getId())).toList();
                    if (cardRows.size() != 1 || !Objects.equals(cardRows.getFirst().getMatchedAmount(), amount)
                            || !aliasedBills.add(b.getId())) return false;
                    continue;
                }
            }
            if (allocated > t.getAmount() - amount) return false;
            allocated += amount;
        }
        return true;
    }

    private Long matchedAmount(List<TransactionMatch> rows, Long account, TransactionMatchType kind) {
        var seen = new HashSet<Long>();
        long total = 0;
        for (var m : rows) {
            var t = bank.get(m.getBankTransactionId());
            var d = t == null ? null : decisions.get(t.getId());
            Long amount = m.getMatchedAmount();
            if (m.getMatchType() != kind || m.getMatchStatus() != TransactionMatchStatus.CONFIRMED
                    || t == null || !seen.add(t.getId()) || t.getDedupStatus() != DedupStatus.CONFIRMED
                    || t.getDirection() != TransactionDirection.OUT || t.getReversalOfId() != null
                    || reversed.contains(t.getId()) || !Objects.equals(t.getAccountId(), account)
                    || !WonAmount.isValid(t.getAmount()) || !WonAmount.isValid(amount) || amount == 0
                    || amount > t.getAmount() || d == null || !Objects.equals(d.accountMovementKrw(), -t.getAmount()))
                return null;
            if (kind == TransactionMatchType.CARD_SETTLEMENT && (d.reviewRequired()
                    || !Objects.equals(d.externalMovementKrw(), -t.getAmount()))) return null;
            if (!withinDebit(t)) return null;
            if (total > WonAmount.MAX_KRW - amount) return null;
            total += amount;
        }
        return total;
    }
}
