package com.won.payday.transaction.classify;

import com.won.payday.global.domain.FinanceEnums.*;
import com.won.payday.payday.service.PayrollCalendar;
import com.won.payday.transaction.classify.ClassifyInput.*;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 다른 기관 원천(대출 상환·적금 납입·카드 청구·증권 입금·본인 계좌·예정 현금흐름)과 은행 출금을 1:1로 잇는 순수 규칙.
 * 설계 5.1: 후보가 정확히 1개면 CONFIRMED, 2개 이상이면 AMBIGUOUS, 0개면 제안하지 않는다.
 */
public final class TransactionMatcher {
    private TransactionMatcher() {}

    private record Candidate(TransactionMatchType type, long targetId, long amount) {}

    private static final Comparator<Candidate> ORDER =
            Comparator.comparing((Candidate c) -> c.type().ordinal()).thenComparingLong(Candidate::targetId);

    /** 은행 거래 id 순으로 제안을 만든다. 같은 입력이면 항상 같은 결과다. */
    public static List<MatchProposal> match(ClassifyInput in) {
        Set<Long> ownAccounts = in.accounts().stream().map(Account::id).collect(Collectors.toSet());
        Set<Long> skipBank = new HashSet<>();
        Set<String> usedTargets = new HashSet<>();
        for (ExistingMatch e : in.existing()) {
            skipBank.add(e.bankTransactionId());
            if (e.type() == TransactionMatchType.INTERNAL_TRANSFER) skipBank.add(e.targetId());
            usedTargets.add(key(e.type(), e.targetId()));
        }
        Map<Long, Long> loanAccount = new HashMap<>();
        in.loans().forEach(l -> loanAccount.put(l.id(), l.repayAccountId()));
        Map<Long, Long> savingsAccount = new HashMap<>();
        in.savings().forEach(s -> savingsAccount.put(s.id(), s.paymentAccountId()));

        // 원천이 이미 어떤 은행 거래를 가리키면 금액 비교 대상에서 뺀다(FK 우선).
        Set<String> fkOwned = new HashSet<>();
        in.repayments().stream().filter(r -> r.bankTransactionId() != null).forEach(r -> fkOwned.add(key(TransactionMatchType.LOAN_PAYMENT, r.id())));
        in.deposits().stream().filter(d -> d.bankTransactionId() != null).forEach(d -> fkOwned.add(key(TransactionMatchType.SAVING_PAYMENT, d.id())));
        in.securities().stream().filter(s -> s.bankTransactionId() != null).forEach(s -> fkOwned.add(key(TransactionMatchType.SECURITIES_TRANSFER, s.id())));
        in.cashflows().stream().filter(c -> c.matchedTransactionId() != null).forEach(c -> fkOwned.add(key(TransactionMatchType.SCHEDULE_PAYMENT, c.id())));

        List<BankTxn> outs = in.bank().stream()
                .filter(b -> b.direction() == TransactionDirection.OUT && b.dedupStatus() == DedupStatus.CONFIRMED
                        && b.reversalOfId() == null && !skipBank.contains(b.id()))
                .sorted(Comparator.comparingLong(BankTxn::id)).toList();

        List<MatchProposal> result = new ArrayList<>();
        for (BankTxn b : outs) {
            List<Candidate> fk = new ArrayList<>();
            for (Repayment r : in.repayments()) {
                if (Objects.equals(r.bankTransactionId(), b.id()) && validRepayment(r) && free(usedTargets, TransactionMatchType.LOAN_PAYMENT, r.id()))
                    fk.add(new Candidate(TransactionMatchType.LOAN_PAYMENT, r.id(), r.amount()));
            }
            for (Deposit d : in.deposits()) {
                if (Objects.equals(d.bankTransactionId(), b.id()) && validDeposit(d) && free(usedTargets, TransactionMatchType.SAVING_PAYMENT, d.id()))
                    fk.add(new Candidate(TransactionMatchType.SAVING_PAYMENT, d.id(), d.amount()));
            }
            for (SecuritiesIn s : in.securities()) {
                if (Objects.equals(s.bankTransactionId(), b.id()) && validSecurities(s) && free(usedTargets, TransactionMatchType.SECURITIES_TRANSFER, s.id()))
                    fk.add(new Candidate(TransactionMatchType.SECURITIES_TRANSFER, s.id(), s.amount()));
            }
            for (PlannedCashflowInfo c : in.cashflows()) {
                if (Objects.equals(c.matchedTransactionId(), b.id()) && validCashflow(c) && free(usedTargets, TransactionMatchType.SCHEDULE_PAYMENT, c.id()))
                    fk.add(new Candidate(TransactionMatchType.SCHEDULE_PAYMENT, c.id(), c.amount()));
            }

            List<Candidate> found = new ArrayList<>(fk);
            if (fk.isEmpty()) {
                for (Repayment r : in.repayments()) {
                    if (r.bankTransactionId() == null && validRepayment(r) && free(usedTargets, TransactionMatchType.LOAN_PAYMENT, r.id())
                            && Objects.equals(loanAccount.get(r.loanId()), b.accountId())
                            && r.date().equals(b.date()) && r.amount() == b.amount())
                        found.add(new Candidate(TransactionMatchType.LOAN_PAYMENT, r.id(), r.amount()));
                }
                for (Deposit d : in.deposits()) {
                    if (d.bankTransactionId() == null && validDeposit(d) && free(usedTargets, TransactionMatchType.SAVING_PAYMENT, d.id())
                            && Objects.equals(savingsAccount.get(d.contractId()), b.accountId())
                            && d.date().equals(b.date()) && d.amount() == b.amount())
                        found.add(new Candidate(TransactionMatchType.SAVING_PAYMENT, d.id(), d.amount()));
                }
                for (SecuritiesIn s : in.securities()) {
                    if (s.bankTransactionId() == null && validSecurities(s) && free(usedTargets, TransactionMatchType.SECURITIES_TRANSFER, s.id())
                            && Objects.equals(s.linkedBankAccountId(), b.accountId())
                            && s.date().equals(b.date()) && s.amount() == b.amount())
                        found.add(new Candidate(TransactionMatchType.SECURITIES_TRANSFER, s.id(), s.amount()));
                }
                for (BillInfo bill : in.bills()) {
                    if (Objects.equals(bill.settlementAccountId(), b.accountId()) && bill.paymentDueDate() != null
                            && free(usedTargets, TransactionMatchType.CARD_SETTLEMENT, bill.id())
                            && nearDueDate(bill.paymentDueDate(), b.date())
                            && (Objects.equals(bill.confirmedAmount(), b.amount()) || Objects.equals(bill.paidAmount(), b.amount())))
                        found.add(new Candidate(TransactionMatchType.CARD_SETTLEMENT, bill.id(), b.amount()));
                }
                for (PlannedCashflowInfo c : in.cashflows()) {
                    if (c.matchedTransactionId() == null && validCashflow(c) && free(usedTargets, TransactionMatchType.SCHEDULE_PAYMENT, c.id())
                            && c.loanScheduleId() == null && c.cardBillId() == null && c.savingsContractId() == null
                            && Objects.equals(c.paymentAccountId(), b.accountId())
                            && c.scheduledDate() != null && c.scheduledDate().equals(b.date()) && c.amount() == b.amount())
                        found.add(new Candidate(TransactionMatchType.SCHEDULE_PAYMENT, c.id(), c.amount()));
                }
            }
            if (ownAccounts.contains(b.accountId())) {
                for (BankTxn other : in.bank()) {
                    if (other.direction() == TransactionDirection.IN && other.dedupStatus() == DedupStatus.CONFIRMED
                            && other.reversalOfId() == null && other.accountId() != b.accountId()
                            && ownAccounts.contains(other.accountId())
                            && other.date().equals(b.date()) && other.amount() == b.amount()
                            && !skipBank.contains(other.id()) && free(usedTargets, TransactionMatchType.INTERNAL_TRANSFER, other.id()))
                        found.add(new Candidate(TransactionMatchType.INTERNAL_TRANSFER, other.id(), b.amount()));
                }
            }

            if (found.isEmpty()) continue;
            found.sort(ORDER);
            Candidate first = found.getFirst();
            var status = found.size() == 1 ? TransactionMatchStatus.CONFIRMED : TransactionMatchStatus.AMBIGUOUS;
            result.add(new MatchProposal(b.id(), first.type(), first.targetId(), first.amount(), status));
            if (status == TransactionMatchStatus.CONFIRMED) {
                // 같은 원천이 다른 출금에 다시 쓰이지 않게 한다. 입금 쪽 은행 거래도 함께 막는다.
                usedTargets.add(key(first.type(), first.targetId()));
            }
        }
        return List.copyOf(result);
    }

    private static String key(TransactionMatchType type, long id) { return type + ":" + id; }

    private static boolean free(Set<String> used, TransactionMatchType type, long id) { return !used.contains(key(type, id)); }

    private static boolean validRepayment(Repayment r) {
        return r.type() == LoanRepaymentType.REPAYMENT && r.status() == FinancialTransactionStatus.COMPLETED
                && r.reversalOfId() == null && r.date() != null;
    }

    private static boolean validDeposit(Deposit d) {
        return d.type() == SavingsTransactionType.DEPOSIT && d.status() == FinancialTransactionStatus.COMPLETED
                && d.reversalOfId() == null && d.date() != null;
    }

    private static boolean validSecurities(SecuritiesIn s) {
        return s.inbound() && s.status() == FinancialTransactionStatus.COMPLETED && s.date() != null;
    }

    private static boolean validCashflow(PlannedCashflowInfo c) {
        return c.direction() == PlannedCashflowDirection.OUT
                && c.status() != PlannedCashflowStatus.CANCELLED && c.status() != PlannedCashflowStatus.FAILED;
    }

    /** 납기일 당일 또는 앞뒤 영업일 1일. 검증 달력 밖이면 당일만 인정한다. */
    private static boolean nearDueDate(LocalDate due, LocalDate day) {
        if (day.equals(due)) return true;
        return PayrollCalendar.adjacentBusinessDay(due, -1).filter(day::equals).isPresent()
                || PayrollCalendar.adjacentBusinessDay(due, 1).filter(day::equals).isPresent();
    }
}
