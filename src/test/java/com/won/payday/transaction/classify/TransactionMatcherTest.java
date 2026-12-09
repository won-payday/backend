package com.won.payday.transaction.classify;

import static org.assertj.core.api.Assertions.assertThat;

import com.won.payday.global.domain.FinanceEnums.*;
import com.won.payday.transaction.classify.ClassifyInput.*;
import com.won.payday.transaction.domain.TransactionMatch;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TransactionMatcherTest {
    private static final LocalDate DAY = LocalDate.of(2026, 6, 10);

    private static BankTxn out(long id, long account, LocalDate date, long amount) {
        return new BankTxn(id, account, date, amount, TransactionDirection.OUT, DedupStatus.CONFIRMED, null,
                TransactionCategory.NEEDS_CONFIRMATION, ClassificationStatus.NEEDS_CONFIRMATION,
                ClassificationSource.SOURCE, "01", null, null, null);
    }

    private static BankTxn in(long id, long account, LocalDate date, long amount) {
        return new BankTxn(id, account, date, amount, TransactionDirection.IN, DedupStatus.CONFIRMED, null,
                TransactionCategory.NEEDS_CONFIRMATION, ClassificationStatus.NEEDS_CONFIRMATION,
                ClassificationSource.SOURCE, "01", null, null, null);
    }

    private static Account account(long id) { return new Account(id, "004", "CHECKING", "ACTIVE", false, "KRW"); }

    private static Repayment repayment(long id, Long bankId, LocalDate date, long amount) {
        return new Repayment(id, 1, bankId, date, amount, LoanRepaymentType.REPAYMENT,
                FinancialTransactionStatus.COMPLETED, null);
    }

    private static Deposit deposit(long id, LocalDate date, long amount) {
        return new Deposit(id, 1, null, date, amount, SavingsTransactionType.DEPOSIT,
                FinancialTransactionStatus.COMPLETED, null);
    }

    private static BillInfo bill(long id, long settlement, LocalDate due, long amount) {
        return new BillInfo(id, settlement, due, amount, null, CardBillStatus.CONFIRMED);
    }

    /** 계좌 1·2, 대출 1(상환 계좌 1), 적금 1(납입 계좌 1)을 가진 기본 입력 조립기. */
    private static class Builder {
        List<BankTxn> bank = new ArrayList<>();
        List<Repayment> repayments = new ArrayList<>();
        List<Deposit> deposits = new ArrayList<>();
        List<BillInfo> bills = new ArrayList<>();
        List<ExistingMatch> existing = new ArrayList<>();

        ClassifyInput build() {
            return new ClassifyInput(7, bank, List.of(), List.of(account(1), account(2)),
                    List.of(new LoanInfo(1, 1L)), List.of(), repayments,
                    List.of(new SavingsInfo(1, 1L, null, null)), deposits, List.of(), bills, List.of(), List.of(),
                    List.of(), existing);
        }
    }

    @Test
    @DisplayName("상환 기록에 은행 거래 FK가 있으면 금액·날짜와 무관하게 그것으로 확정한다")
    void loanRepaymentFkWins() {
        var b = new Builder();
        b.bank.add(out(10, 1, DAY, 412_300));
        b.repayments.add(repayment(55, 10L, DAY.minusDays(1), 412_300));

        assertThat(TransactionMatcher.match(b.build())).containsExactly(
                new MatchProposal(10, TransactionMatchType.LOAN_PAYMENT, 55L, 412_300, TransactionMatchStatus.CONFIRMED));
    }

    @Test
    @DisplayName("FK가 없으면 상환액과 정확히 같은 같은 날 출금만 확정한다")
    void loanRepaymentMatchesExactAmountOnly() {
        var exact = new Builder();
        exact.bank.add(out(10, 1, DAY, 412_300));
        exact.repayments.add(repayment(55, null, DAY, 412_300));
        assertThat(TransactionMatcher.match(exact.build())).containsExactly(
                new MatchProposal(10, TransactionMatchType.LOAN_PAYMENT, 55L, 412_300, TransactionMatchStatus.CONFIRMED));

        var off = new Builder();
        off.bank.add(out(10, 1, DAY, 412_000));
        off.repayments.add(repayment(55, null, DAY, 412_300));
        assertThat(TransactionMatcher.match(off.build())).isEmpty();
    }

    @Test
    @DisplayName("카드 청구 납기가 토요일이면 다음 월요일 출금도 확정한다")
    void cardSettlementAllowsOneBusinessDay() {
        LocalDate saturday = LocalDate.of(2026, 6, 13);
        LocalDate monday = LocalDate.of(2026, 6, 15);
        var b = new Builder();
        b.bank.add(out(10, 1, monday, 530_000));
        b.bills.add(bill(3, 1, saturday, 530_000));
        assertThat(TransactionMatcher.match(b.build())).containsExactly(
                new MatchProposal(10, TransactionMatchType.CARD_SETTLEMENT, 3L, 530_000, TransactionMatchStatus.CONFIRMED));

        var tooLate = new Builder();
        tooLate.bank.add(out(10, 1, monday.plusDays(1), 530_000));
        tooLate.bills.add(bill(3, 1, saturday, 530_000));
        assertThat(TransactionMatcher.match(tooLate.build())).isEmpty();
    }

    @Test
    @DisplayName("본인 계좌 A 출금과 B 입금이 같은 날 같은 금액이면 내 계좌 이체로 잇는다")
    void internalTransferPairsOwnAccounts() {
        var b = new Builder();
        b.bank.add(out(10, 1, DAY, 300_000));
        b.bank.add(in(11, 2, DAY, 300_000));
        assertThat(TransactionMatcher.match(b.build())).containsExactly(
                new MatchProposal(10, TransactionMatchType.INTERNAL_TRANSFER, 11L, 300_000, TransactionMatchStatus.CONFIRMED));
    }

    @Test
    @DisplayName("같은 날 같은 금액 카드 청구와 적금 납입이 모두 맞으면 AMBIGUOUS 하나만 만든다")
    void twoCandidatesBecomeAmbiguous() {
        var b = new Builder();
        b.bank.add(out(10, 1, DAY, 200_000));
        b.bills.add(bill(3, 1, DAY, 200_000));
        b.deposits.add(deposit(4, DAY, 200_000));
        var result = TransactionMatcher.match(b.build());
        // 첫 후보는 유형 순서(CARD_SETTLEMENT < SAVING_PAYMENT)로 정해진다.
        assertThat(result).containsExactly(
                new MatchProposal(10, TransactionMatchType.CARD_SETTLEMENT, 3L, 200_000, TransactionMatchStatus.AMBIGUOUS));
    }

    @Test
    @DisplayName("이미 연결된 은행 거래는 양쪽 모두 다시 제안하지 않는다")
    void existingMatchNotDuplicated() {
        var b = new Builder();
        b.bank.add(out(10, 1, DAY, 412_300));
        b.repayments.add(repayment(55, null, DAY, 412_300));
        b.existing.add(new ExistingMatch(10, TransactionMatchType.LOAN_PAYMENT, 55, TransactionMatchStatus.CONFIRMED));
        assertThat(TransactionMatcher.match(b.build())).isEmpty();

        var transfer = new Builder();
        transfer.bank.add(out(10, 1, DAY, 300_000));
        transfer.bank.add(in(11, 2, DAY, 300_000));
        transfer.existing.add(new ExistingMatch(10, TransactionMatchType.INTERNAL_TRANSFER, 11, TransactionMatchStatus.CONFIRMED));
        assertThat(TransactionMatcher.match(transfer.build())).isEmpty();
    }

    @Test
    @DisplayName("중복 의심·취소 거래와 입금은 매칭하지 않는다")
    void skipsNonEligibleBankRows() {
        var b = new Builder();
        var dup = new BankTxn(10, 1, DAY, 412_300, TransactionDirection.OUT, DedupStatus.AMBIGUOUS, null,
                TransactionCategory.NEEDS_CONFIRMATION, ClassificationStatus.NEEDS_CONFIRMATION,
                ClassificationSource.SOURCE, "01", null, null, null);
        var rev = new BankTxn(11, 1, DAY, 412_300, TransactionDirection.OUT, DedupStatus.CONFIRMED, 9L,
                TransactionCategory.NEEDS_CONFIRMATION, ClassificationStatus.NEEDS_CONFIRMATION,
                ClassificationSource.SOURCE, "01", null, null, null);
        b.bank.add(dup);
        b.bank.add(rev);
        b.bank.add(in(12, 1, DAY, 412_300));
        b.repayments.add(repayment(55, null, DAY, 412_300));
        assertThat(TransactionMatcher.match(b.build())).isEmpty();
    }

    @Test
    @DisplayName("같은 계좌 안의 입출금은 내 계좌 이체로 보지 않는다")
    void internalTransferNeedsDifferentAccount() {
        var b = new Builder();
        b.bank.add(out(10, 1, DAY, 300_000));
        b.bank.add(in(11, 1, DAY, 300_000));
        assertThat(TransactionMatcher.match(b.build())).isEmpty();
    }

    @Test
    @DisplayName("제안을 저장 행으로 바꿀 때 유형에 맞는 FK 하나만 채운다")
    void proposedFillsExactlyOneForeignKey() {
        var at = OffsetDateTime.parse("2026-06-10T00:00:00+09:00");
        var m = TransactionMatch.proposed(new MatchProposal(10, TransactionMatchType.LOAN_PAYMENT, 55L, 412_300,
                TransactionMatchStatus.CONFIRMED), at);
        assertThat(m.getLoanRepaymentId()).isEqualTo(55L);
        assertThat(m.getOtherBankTransactionId()).isNull();
        assertThat(m.getCardBillId()).isNull();
        assertThat(m.getSavingsDepositId()).isNull();
        assertThat(m.getBankTransactionId()).isEqualTo(10L);
        assertThat(m.getMatchedAmount()).isEqualTo(412_300L);
        assertThat(m.getMatchStatus()).isEqualTo(TransactionMatchStatus.CONFIRMED);
        assertThat(m.getMatchedAt()).isEqualTo(at);

        var t = TransactionMatch.proposed(new MatchProposal(10, TransactionMatchType.INTERNAL_TRANSFER, 11L, 1,
                TransactionMatchStatus.AMBIGUOUS), at);
        assertThat(t.getOtherBankTransactionId()).isEqualTo(11L);
        assertThat(t.getLoanRepaymentId()).isNull();
    }

    @Test
    @DisplayName("같은 날 같은 금액 출금 둘이 입금 하나를 두고 경합하면 둘 다 AMBIGUOUS로 둔다")
    void twoOutflowsCompeteForOneInflowBecomeAmbiguous() {
        var b = new Builder();
        b.bank.add(out(10, 1, DAY, 300_000));
        b.bank.add(out(12, 3, DAY, 300_000));
        b.bank.add(in(11, 2, DAY, 300_000));
        var in = new ClassifyInput(7, b.bank, List.of(), List.of(account(1), account(2), account(3)), List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
        assertThat(TransactionMatcher.match(in)).containsExactly(
                new MatchProposal(10, TransactionMatchType.INTERNAL_TRANSFER, 11L, 300_000, TransactionMatchStatus.AMBIGUOUS),
                new MatchProposal(12, TransactionMatchType.INTERNAL_TRANSFER, 11L, 300_000, TransactionMatchStatus.AMBIGUOUS));
    }

    @Test
    @DisplayName("납기 전날과 납기일 출금 둘이 같은 금액 청구 하나를 두고 경합하면 둘 다 AMBIGUOUS로 둔다")
    void twoOutflowsCompeteForOneBillBecomeAmbiguous() {
        LocalDate due = LocalDate.of(2026, 6, 10);
        var b = new Builder();
        b.bank.add(out(10, 1, due.minusDays(1), 530_000));
        b.bank.add(out(11, 1, due, 530_000));
        b.bills.add(bill(3, 1, due, 530_000));
        assertThat(TransactionMatcher.match(b.build())).containsExactly(
                new MatchProposal(10, TransactionMatchType.CARD_SETTLEMENT, 3L, 530_000, TransactionMatchStatus.AMBIGUOUS),
                new MatchProposal(11, TransactionMatchType.CARD_SETTLEMENT, 3L, 530_000, TransactionMatchStatus.AMBIGUOUS));
    }

    @Test
    @DisplayName("원천 FK로 이어진 출금은 내 계좌 이체 후보가 있어도 FK로 확정한다")
    void fkLinkedRowIgnoresInternalTransferCandidate() {
        var b = new Builder();
        b.bank.add(out(10, 1, DAY, 412_300));
        b.bank.add(in(11, 2, DAY, 412_300));
        b.repayments.add(repayment(55, 10L, DAY, 412_300));
        assertThat(TransactionMatcher.match(b.build())).containsExactly(
                new MatchProposal(10, TransactionMatchType.LOAN_PAYMENT, 55L, 412_300, TransactionMatchStatus.CONFIRMED));
    }

    private static ClassifyInput contested(List<ExistingMatch> existing, boolean reverse) {
        var b = new Builder();
        b.bank.add(out(10, 1, DAY, 300_000));
        b.bank.add(out(12, 3, DAY, 300_000));
        b.bank.add(in(11, 2, DAY, 300_000));
        b.bank.add(out(20, 1, DAY, 200_000));
        b.bank.add(out(21, 1, DAY.minusDays(1), 530_000));
        b.bank.add(out(22, 1, DAY, 530_000));
        b.bills.add(bill(3, 1, DAY, 530_000));
        b.deposits.add(deposit(4, DAY, 200_000));
        b.repayments.add(repayment(55, 30L, DAY, 412_300));
        b.bank.add(out(30, 1, DAY, 412_300));
        b.existing.addAll(existing);
        var accounts = new ArrayList<>(List.of(account(1), account(2), account(3)));
        var bank = new ArrayList<>(b.bank);
        var deposits = new ArrayList<>(b.deposits);
        if (reverse) { java.util.Collections.reverse(bank); java.util.Collections.reverse(accounts); }
        return new ClassifyInput(7, bank, List.of(), accounts, List.of(new LoanInfo(1, 1L)), List.of(), b.repayments,
                List.of(new SavingsInfo(1, 1L, null, null)), deposits, List.of(), b.bills, List.of(), List.of(),
                List.of(), b.existing);
    }

    @Test
    @DisplayName("자기 결과를 existing으로 넣고 다시 돌려도 새 제안이 없다")
    void rerunWithOwnOutputAsExistingYieldsNothingNew() {
        var first = TransactionMatcher.match(contested(List.of(), false));
        assertThat(first).hasSize(6);
        var existing = first.stream().map(p -> new ExistingMatch(p.bankTransactionId(), p.type(), p.targetId(), p.status())).toList();
        assertThat(TransactionMatcher.match(contested(existing, false))).isEmpty();
    }

    @Test
    @DisplayName("입력 목록의 순서를 바꿔도 결과가 같다")
    void inputOrderDoesNotChangeResult() {
        assertThat(TransactionMatcher.match(contested(List.of(), true)))
                .isEqualTo(TransactionMatcher.match(contested(List.of(), false)));
    }
}
