package com.won.payday.transaction.classify;

import static org.assertj.core.api.Assertions.assertThat;

import com.won.payday.global.domain.FinanceEnums.*;
import com.won.payday.transaction.classify.ClassificationRules.Proposal;
import com.won.payday.transaction.classify.ClassifyInput.*;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Ref;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Source;
import com.won.payday.payday.service.PayrollCalendar;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ClassificationRulesTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 9);
    // 25일 급여의 실제 지급일: 9/25·9/24 추석 연휴 → 9/23, 10/25 일요일 → 10/23, 11/25 수요일, 12/25 성탄절 → 12/24
    private static final LocalDate SEP_PAY = LocalDate.of(2026, 9, 23);
    private static final LocalDate OCT_PAY = LocalDate.of(2026, 10, 23);
    private static final LocalDate NOV_PAY = LocalDate.of(2026, 11, 25);
    private static final LocalDate DEC_PAY = LocalDate.of(2026, 12, 24);

    private static final Proposal SALARY = new Proposal(TransactionCategory.SALARY, ClassificationStatus.CANDIDATE, ClassificationSource.PATTERN);
    private static final Proposal OTHER_INCOME = new Proposal(TransactionCategory.OTHER_INCOME, ClassificationStatus.CANDIDATE, ClassificationSource.PATTERN);
    private static final Proposal NEEDS = new Proposal(TransactionCategory.NEEDS_CONFIRMATION, ClassificationStatus.NEEDS_CONFIRMATION, ClassificationSource.PATTERN);
    private static final Proposal DEBT_CANDIDATE = new Proposal(TransactionCategory.FIXED_DEBT, ClassificationStatus.CANDIDATE, ClassificationSource.PATTERN);
    private static final Proposal LIVING_CANDIDATE = new Proposal(TransactionCategory.FIXED_LIVING, ClassificationStatus.CANDIDATE, ClassificationSource.PATTERN);

    /** 계좌 1: 우리은행 원화 입출금(급여 가능), 계좌 2: 다른 은행 입출금, 계좌 3: 본인 우리은행 입출금. */
    private static final List<Account> ACCOUNTS = List.of(
            new Account(1, "0010001", "DEMAND_DEPOSIT", "ACTIVE", false, "KRW"),
            new Account(2, "0040001", "DEMAND_DEPOSIT", "ACTIVE", false, "KRW"),
            new Account(3, "0010001", "DEMAND_DEPOSIT", "ACTIVE", false, "KRW"));

    private static BankTxn row(long id, long account, LocalDate date, long amount, TransactionDirection direction, String token) {
        return new BankTxn(id, account, date, amount, direction, DedupStatus.CONFIRMED, null,
                TransactionCategory.NEEDS_CONFIRMATION, ClassificationStatus.NEEDS_CONFIRMATION,
                ClassificationSource.SOURCE, "01", token, null, null);
    }

    private static BankTxn out(long id, long account, LocalDate date, long amount, String token) {
        return row(id, account, date, amount, TransactionDirection.OUT, token);
    }

    private static BankTxn in(long id, long account, LocalDate date, long amount, String token) {
        return row(id, account, date, amount, TransactionDirection.IN, token);
    }

    private static Ref bank(long id) { return new Ref(Source.BANK, id); }

    private static Proposal rule(TransactionCategory category) {
        return new Proposal(category, ClassificationStatus.CONFIRMED, ClassificationSource.RULE);
    }

    /** 대출 1(상환 계좌 1), 적금 1(납입 계좌 1, 월 300,000)을 가진 기본 입력 조립기. */
    private static class Builder {
        List<BankTxn> bank = new ArrayList<>();
        List<CardTxn> card = new ArrayList<>();
        List<ScheduleDue> schedules = new ArrayList<>();
        List<SavingsInfo> savings = new ArrayList<>();
        List<ExpenseLink> expenses = new ArrayList<>();
        List<PlannedCashflowInfo> cashflows = new ArrayList<>();
        List<AutoTransferInfo> autoTransfers = new ArrayList<>();
        List<ExistingMatch> existing = new ArrayList<>();

        ClassifyInput build() {
            return new ClassifyInput(7, bank, card, ACCOUNTS, List.of(new LoanInfo(1, 1L)), schedules, List.of(),
                    savings, List.of(), List.of(), List.of(), expenses, cashflows, autoTransfers, existing);
        }
    }

    private static Map<Ref, Proposal> classify(Builder b, List<MatchProposal> matches, LocalDate today) {
        return ClassificationRules.classify(b.build(), matches, today);
    }

    @Test
    @DisplayName("확정된 대출 상환 연결은 FIXED_DEBT 규칙 확정이다")
    void confirmedLoanMatchIsFixedDebt() {
        var b = new Builder();
        b.bank.add(out(10, 1, LocalDate.of(2026, 11, 16), 500_000, null));

        var result = classify(b, List.of(new MatchProposal(10, TransactionMatchType.LOAN_PAYMENT, 55L, 500_000,
                TransactionMatchStatus.CONFIRMED)), TODAY);

        assertThat(result).containsExactly(Map.entry(bank(10), rule(TransactionCategory.FIXED_DEBT)));
    }

    @Test
    @DisplayName("확정된 카드 대금 결제 연결은 TRANSFER_DUPLICATE 규칙 확정이다")
    void cardSettlementIsTransferDuplicate() {
        var b = new Builder();
        b.bank.add(out(11, 1, LocalDate.of(2026, 11, 16), 812_000, null));

        var result = classify(b, List.of(new MatchProposal(11, TransactionMatchType.CARD_SETTLEMENT, 3L, 812_000,
                TransactionMatchStatus.CONFIRMED)), TODAY);

        assertThat(result).containsExactly(Map.entry(bank(11), rule(TransactionCategory.TRANSFER_DUPLICATE)));
    }

    @Test
    @DisplayName("확정된 체크카드 연결의 은행 출금은 카드 이용과 중복이므로 TRANSFER_DUPLICATE 규칙 확정이다")
    void confirmedDebitCardMatchIsTransferDuplicate() {
        var b = new Builder();
        b.bank.add(out(16, 1, LocalDate.of(2026, 11, 3), 12_000, "M1"));

        var result = classify(b, List.of(new MatchProposal(16, TransactionMatchType.DEBIT_CARD, 30L, 12_000,
                TransactionMatchStatus.CONFIRMED)), TODAY);

        assertThat(result).containsExactly(Map.entry(bank(16), rule(TransactionCategory.TRANSFER_DUPLICATE)));
    }

    @Test
    @DisplayName("확정된 본인 계좌 이체는 출금·입금 양쪽 모두 TRANSFER_DUPLICATE이고, 기존 확정 연결도 사실로 쓴다")
    void internalTransferBothSidesAndExistingMatchCount() {
        var b = new Builder();
        b.bank.add(out(12, 1, LocalDate.of(2026, 11, 16), 100_000, null));
        b.bank.add(in(13, 3, LocalDate.of(2026, 11, 16), 100_000, null));
        b.bank.add(out(14, 1, LocalDate.of(2026, 11, 17), 300_000, null));
        b.existing.add(new ExistingMatch(14, TransactionMatchType.SAVING_PAYMENT, 9, TransactionMatchStatus.CONFIRMED));

        var result = classify(b, List.of(new MatchProposal(12, TransactionMatchType.INTERNAL_TRANSFER, 13L, 100_000,
                TransactionMatchStatus.CONFIRMED)), TODAY);

        assertThat(result).containsOnly(
                Map.entry(bank(12), rule(TransactionCategory.TRANSFER_DUPLICATE)),
                Map.entry(bank(13), rule(TransactionCategory.TRANSFER_DUPLICATE)),
                Map.entry(bank(14), rule(TransactionCategory.FIXED_SAVING)));
    }

    @Test
    @DisplayName("모호한 연결이 걸린 행은 규칙·패턴 없이 나머지로 간다")
    void ambiguousMatchGoesToRemainder() {
        var b = new Builder();
        b.bank.add(out(15, 1, LocalDate.of(2026, 10, 15), 500_000, null));
        b.schedules.add(new ScheduleDue(100, 1, LocalDate.of(2026, 10, 15), 450_000, 50_000, 0));

        var result = classify(b, List.of(new MatchProposal(15, TransactionMatchType.LOAN_PAYMENT, 55L, 500_000,
                TransactionMatchStatus.AMBIGUOUS)), TODAY);

        assertThat(result).containsExactly(Map.entry(bank(15), NEEDS));
    }

    @Test
    @DisplayName("고객 등록 생활 정기지출(확정)에 연결된 출금은 FIXED_LIVING 규칙 확정이다")
    void scheduleLinkedLivingIsFixedLiving() {
        var b = new Builder();
        var linked = new BankTxn(20, 1, LocalDate.of(2026, 11, 10), 90_000, TransactionDirection.OUT,
                DedupStatus.CONFIRMED, null, TransactionCategory.NEEDS_CONFIRMATION,
                ClassificationStatus.NEEDS_CONFIRMATION, ClassificationSource.SOURCE, "01", null, null, 5L);
        var estimated = new BankTxn(21, 1, LocalDate.of(2026, 11, 11), 40_000, TransactionDirection.OUT,
                DedupStatus.CONFIRMED, null, TransactionCategory.NEEDS_CONFIRMATION,
                ClassificationStatus.NEEDS_CONFIRMATION, ClassificationSource.SOURCE, "01", null, null, 6L);
        b.bank.add(linked);
        b.bank.add(estimated);
        b.expenses.add(new ExpenseLink(5, 1L, 90_000, ExpensePurpose.LIVING, ExpenseConfirmationStatus.CONFIRMED));
        b.expenses.add(new ExpenseLink(6, 1L, 40_000, ExpensePurpose.LIVING, ExpenseConfirmationStatus.ESTIMATED));

        var result = classify(b, List.of(), TODAY);

        assertThat(result).containsOnly(
                Map.entry(bank(20), rule(TransactionCategory.FIXED_LIVING)),
                Map.entry(bank(21), NEEDS));
    }

    @Test
    @DisplayName("승인된 카드 이용은 VARIABLE_INCLUDED 규칙 확정이고, 승인 취소 카드는 결과에 넣지 않는다")
    void approvedCardUsageIsVariableIncluded() {
        var b = new Builder();
        b.card.add(new CardTxn(30, 1, LocalDate.of(2026, 11, 3), 12_000, CardUsageStatus.APPROVED,
                DedupStatus.CONFIRMED, null, TransactionCategory.NEEDS_CONFIRMATION,
                ClassificationStatus.NEEDS_CONFIRMATION, ClassificationSource.SOURCE, "M1"));
        b.card.add(new CardTxn(31, 1, LocalDate.of(2026, 11, 4), 12_000, CardUsageStatus.CANCELLED,
                DedupStatus.CONFIRMED, null, TransactionCategory.NEEDS_CONFIRMATION,
                ClassificationStatus.NEEDS_CONFIRMATION, ClassificationSource.SOURCE, "M1"));

        var result = classify(b, List.of(), TODAY);

        assertThat(result).containsExactly(Map.entry(new Ref(Source.CARD, 30), rule(TransactionCategory.VARIABLE_INCLUDED)));
    }

    @Test
    @DisplayName("같은 회사 토큰 입금이 9·10·11월 급여일(영업일 보정)에 ±10% 안이면 셋 다 월급 후보다")
    void salaryThreeConsecutiveMonths() {
        var b = new Builder();
        b.bank.add(in(40, 1, SEP_PAY, 3_200_000, "CO"));
        b.bank.add(in(41, 1, OCT_PAY, 3_180_000, "CO"));
        b.bank.add(in(42, 1, NOV_PAY, 3_350_000, "CO"));

        var result = classify(b, List.of(), TODAY);

        assertThat(result).containsOnly(
                Map.entry(bank(40), SALARY), Map.entry(bank(41), SALARY), Map.entry(bank(42), SALARY));
    }

    @Test
    @DisplayName("중앙값 ±10%를 벗어난 달을 빼면 3회 미달이라 셋 다 기타 입금 후보다")
    void salaryAmountOutsideTenPercentBreaksPattern() {
        var b = new Builder();
        b.bank.add(in(40, 1, SEP_PAY, 3_200_000, "CO"));
        b.bank.add(in(41, 1, OCT_PAY, 3_200_000, "CO"));
        b.bank.add(in(42, 1, NOV_PAY, 3_600_000, "CO"));

        var result = classify(b, List.of(), TODAY);

        assertThat(result).containsOnly(
                Map.entry(bank(40), OTHER_INCOME), Map.entry(bank(41), OTHER_INCOME), Map.entry(bank(42), OTHER_INCOME));
    }

    @Test
    @DisplayName("같은 토큰 상여가 들어온 달은 월급 후보에서 빼고 두 건 모두 기타 입금 후보다")
    void bonusMonthExcludedFromSalary() {
        var b = new Builder();
        b.bank.add(in(40, 1, SEP_PAY, 3_200_000, "CO"));
        b.bank.add(in(41, 1, OCT_PAY, 3_200_000, "CO"));
        b.bank.add(in(42, 1, NOV_PAY, 3_200_000, "CO"));
        b.bank.add(in(43, 1, DEC_PAY, 3_200_000, "CO"));
        b.bank.add(in(44, 1, DEC_PAY, 1_500_000, "CO"));

        var result = classify(b, List.of(), LocalDate.of(2026, 12, 28));

        assertThat(result).containsOnly(
                Map.entry(bank(40), SALARY), Map.entry(bank(41), SALARY), Map.entry(bank(42), SALARY),
                Map.entry(bank(43), OTHER_INCOME), Map.entry(bank(44), OTHER_INCOME));
    }

    @Test
    @DisplayName("1일 급여가 휴일 때문에 전달 말일로 당겨져도 같은 급여 주기로 보아 네 건 모두 월급 후보다")
    void earlyMonthPaydayShiftedIntoPreviousMonthIsSalary() {
        var b = new Builder();
        b.bank.add(in(40, 1, LocalDate.of(2026, 9, 1), 3_200_000, "CO"));
        b.bank.add(in(41, 1, LocalDate.of(2026, 10, 1), 3_200_000, "CO"));
        b.bank.add(in(42, 1, LocalDate.of(2026, 10, 30), 3_200_000, "CO")); // 11/1 일요일 → 10/30(금)
        b.bank.add(in(43, 1, LocalDate.of(2026, 12, 1), 3_200_000, "CO"));

        var result = classify(b, List.of(), TODAY);

        assertThat(result).containsOnly(Map.entry(bank(40), SALARY), Map.entry(bank(41), SALARY),
                Map.entry(bank(42), SALARY), Map.entry(bank(43), SALARY));
    }

    @Test
    @DisplayName("말일 급여처럼 30일·31일 급여일이 같은 날짜를 설명하면 같은 패턴으로 보아 월급 후보다")
    void monthEndPaydayIsSalary() {
        // 9/30(수), 10/31 토요일 → 10/30(금), 11/30(월): 급여일 30과 31이 같은 날짜를 낸다
        assertThat(List.of(9, 10, 11)).allSatisfy(m -> assertThat(PayrollCalendar.expectedPayday(YearMonth.of(2026, m), 30))
                .isEqualTo(PayrollCalendar.expectedPayday(YearMonth.of(2026, m), 31)));
        var b = new Builder();
        b.bank.add(in(40, 1, LocalDate.of(2026, 9, 30), 3_200_000, "CO"));
        b.bank.add(in(41, 1, LocalDate.of(2026, 10, 30), 3_200_000, "CO"));
        b.bank.add(in(42, 1, LocalDate.of(2026, 11, 30), 3_200_000, "CO"));

        var result = classify(b, List.of(), TODAY);

        assertThat(result).containsOnly(Map.entry(bank(40), SALARY), Map.entry(bank(41), SALARY), Map.entry(bank(42), SALARY));
    }

    @Test
    @DisplayName("말일 급여의 과거 31일 회차도 급여일 31로만 설명되면 함께 월급 후보다")
    void monthEndPaydayWithOlderThirtyFirstIsSalary() {
        // 7/31(금)·8/31(월)은 영업일이고 급여일 31만 그날을 예정한다(급여일 30은 7/30, 8/28)
        assertThat(PayrollCalendar.isBusinessDay(LocalDate.of(2026, 7, 31))).isTrue();
        assertThat(PayrollCalendar.isBusinessDay(LocalDate.of(2026, 8, 31))).isTrue();
        assertThat(PayrollCalendar.expectedPayday(YearMonth.of(2026, 7), 31)).contains(LocalDate.of(2026, 7, 31));
        assertThat(PayrollCalendar.expectedPayday(YearMonth.of(2026, 8), 31)).contains(LocalDate.of(2026, 8, 31));
        assertThat(PayrollCalendar.expectedPayday(YearMonth.of(2026, 7), 30)).contains(LocalDate.of(2026, 7, 30));
        assertThat(PayrollCalendar.expectedPayday(YearMonth.of(2026, 8), 30)).contains(LocalDate.of(2026, 8, 28));
        var b = new Builder();
        b.bank.add(in(38, 1, LocalDate.of(2026, 7, 31), 3_200_000, "CO"));
        b.bank.add(in(39, 1, LocalDate.of(2026, 8, 31), 3_200_000, "CO"));
        b.bank.add(in(40, 1, LocalDate.of(2026, 9, 30), 3_200_000, "CO"));
        b.bank.add(in(41, 1, LocalDate.of(2026, 10, 30), 3_200_000, "CO"));
        b.bank.add(in(42, 1, LocalDate.of(2026, 11, 30), 3_200_000, "CO"));

        assertThat(classify(b, List.of(), TODAY)).hasSize(5)
                .allSatisfy((ref, proposal) -> assertThat(proposal).isEqualTo(SALARY));
    }

    @Test
    @DisplayName("최근 회차는 급여일 30·31이 같게 설명하고 과거 31일 회차는 31로만 설명되면, 더 많이 설명하는 31을 쓴다")
    void monthEndPaydayDisagreeingOnlyOnOlderRowUsesSuperset() {
        var b = new Builder();
        b.bank.add(in(38, 1, LocalDate.of(2026, 7, 31), 3_200_000, "CO")); // 8월 회차 없음
        b.bank.add(in(40, 1, LocalDate.of(2026, 9, 30), 3_200_000, "CO"));
        b.bank.add(in(41, 1, LocalDate.of(2026, 10, 30), 3_200_000, "CO"));
        b.bank.add(in(42, 1, LocalDate.of(2026, 11, 30), 3_200_000, "CO"));

        assertThat(classify(b, List.of(), TODAY)).hasSize(4)
                .allSatisfy((ref, proposal) -> assertThat(proposal).isEqualTo(SALARY));
    }

    /** 10일 급여를 from부터 count개월 동안 급여일 규칙(휴일이면 앞당김)대로 넣는다. id는 200부터. */
    private static void monthlySalary(Builder b, YearMonth from, int count) {
        for (int i = 0; i < count; i++) {
            var month = from.plusMonths(i);
            b.bank.add(in(200 + month.getYear() * 12L + month.getMonthValue(), 1,
                    PayrollCalendar.expectedPayday(month, 10).orElseThrow(), 3_000_000 + (i % 3) * 20_000L, "CO"));
        }
    }

    @Test
    @DisplayName("패턴이 확인된 급여 키의 4개월보다 오래된 입금도 급여 주기·금액이 맞으면 월급 후보다")
    void olderRowsOfEstablishedSalaryKeyAreSalary() {
        var b = new Builder();
        monthlySalary(b, YearMonth.of(2026, 1), 12);

        var result = classify(b, List.of(), LocalDate.of(2026, 12, 28));

        assertThat(result).hasSize(12).allSatisfy((ref, proposal) -> assertThat(proposal).isEqualTo(SALARY));
    }

    @Test
    @DisplayName("시간이 지나 다시 분류해도 예전 급여 입금은 월급 후보로 남는다")
    void rerunAfterTimePassesKeepsSalary() {
        var before = new Builder();
        monthlySalary(before, YearMonth.of(2026, 1), 12);
        var after = new Builder();
        monthlySalary(after, YearMonth.of(2026, 1), 14);

        var first = classify(before, List.of(), LocalDate.of(2026, 12, 28));
        var second = classify(after, List.of(), LocalDate.of(2027, 2, 28));

        assertThat(second).hasSize(14).containsAllEntriesOf(first)
                .allSatisfy((ref, proposal) -> assertThat(proposal).isEqualTo(SALARY));
    }

    @Test
    @DisplayName("우리은행 입출금 계좌가 아닌 계좌의 반복 입금은 월급 후보가 아니다")
    void salaryNotOnWooriDemandAccount() {
        var b = new Builder();
        b.bank.add(in(40, 2, SEP_PAY, 3_200_000, "CO"));
        b.bank.add(in(41, 2, OCT_PAY, 3_180_000, "CO"));
        b.bank.add(in(42, 2, NOV_PAY, 3_350_000, "CO"));

        var result = classify(b, List.of(), TODAY);

        assertThat(result).containsOnly(
                Map.entry(bank(40), OTHER_INCOME), Map.entry(bank(41), OTHER_INCOME), Map.entry(bank(42), OTHER_INCOME));
    }

    @Test
    @DisplayName("대출 상환 계좌 출금이 납기일(일요일이면 다음 영업일)에 예정액의 0.5~2배면 금액이 달라도 대출 후보다")
    void loanAmountVariesStillCandidate() {
        var b = new Builder();
        b.schedules.add(new ScheduleDue(100, 1, LocalDate.of(2026, 10, 15), 450_000, 50_000, 0));
        b.schedules.add(new ScheduleDue(101, 1, LocalDate.of(2026, 11, 15), 450_000, 50_000, 0)); // 일요일
        b.bank.add(out(50, 1, LocalDate.of(2026, 10, 15), 520_000, null));
        b.bank.add(out(51, 1, LocalDate.of(2026, 11, 16), 480_000, null));

        var result = classify(b, List.of(), TODAY);

        assertThat(result).containsOnly(Map.entry(bank(50), DEBT_CANDIDATE), Map.entry(bank(51), DEBT_CANDIDATE));
    }

    @Test
    @DisplayName("예정액의 2배를 넘는 출금은 대출 후보가 아니다")
    void loanAmountOverTwiceNotCandidate() {
        var b = new Builder();
        b.schedules.add(new ScheduleDue(100, 1, LocalDate.of(2026, 10, 15), 450_000, 50_000, 0));
        b.bank.add(out(50, 1, LocalDate.of(2026, 10, 15), 1_100_000, null));

        var result = classify(b, List.of(), TODAY);

        assertThat(result).containsExactly(Map.entry(bank(50), NEEDS));
    }

    @Test
    @DisplayName("한 회차에 조건 맞는 출금이 2건이면 둘 다 대출 후보가 아니다")
    void loanTwoRowsForOneInstallmentNotCandidate() {
        var b = new Builder();
        b.schedules.add(new ScheduleDue(100, 1, LocalDate.of(2026, 10, 15), 450_000, 50_000, 0));
        b.bank.add(out(50, 1, LocalDate.of(2026, 10, 15), 500_000, null));
        b.bank.add(out(52, 1, LocalDate.of(2026, 10, 16), 260_000, null));

        var result = classify(b, List.of(), TODAY);

        assertThat(result).containsOnly(Map.entry(bank(50), NEEDS), Map.entry(bank(52), NEEDS));
    }

    @Test
    @DisplayName("적금 납입 계좌에서 월 약정액 300,000이 두 달 나가면 적금 후보다")
    void savingsMonthlyAmountRepeats() {
        var b = new Builder();
        b.savings.add(new SavingsInfo(1, 1L, 300_000L, null));
        b.bank.add(out(60, 1, LocalDate.of(2026, 10, 5), 300_000, null));
        b.bank.add(out(61, 1, LocalDate.of(2026, 11, 5), 300_000, null));

        var result = classify(b, List.of(), TODAY);

        var candidate = new Proposal(TransactionCategory.FIXED_SAVING, ClassificationStatus.CANDIDATE, ClassificationSource.PATTERN);
        assertThat(result).containsOnly(Map.entry(bank(60), candidate), Map.entry(bank(61), candidate));
    }

    @Test
    @DisplayName("같은 토큰·같은 금액 550,000이 두 달 나가면 고정생활비 후보, 한 달뿐이면 확인 필요다")
    void sameAmountTwoMonthsIsFixedLivingCandidate() {
        var twoMonths = new Builder();
        twoMonths.bank.add(out(70, 1, LocalDate.of(2026, 10, 10), 550_000, "RENT"));
        twoMonths.bank.add(out(71, 1, LocalDate.of(2026, 11, 10), 550_000, "RENT"));
        var oneMonth = new Builder();
        oneMonth.bank.add(out(70, 1, LocalDate.of(2026, 10, 10), 550_000, "RENT"));

        assertThat(classify(twoMonths, List.of(), TODAY))
                .containsOnly(Map.entry(bank(70), LIVING_CANDIDATE), Map.entry(bank(71), LIVING_CANDIDATE));
        assertThat(classify(oneMonth, List.of(), TODAY)).containsExactly(Map.entry(bank(70), NEEDS));
    }

    private static AutoTransferInfo autoTransfer(Long destinationBankAccountId, Long destinationSavingsContractId) {
        return new AutoTransferInfo(80, 1L, destinationBankAccountId, 120_000, "MONTHLY", "20",
                AutoTransferStatus.ACTIVE, AutoTransferRuleStatus.VERIFIED, null, null, destinationSavingsContractId);
    }

    @Test
    @DisplayName("ACTIVE 자동이체 금액·지정일과 같은 외부 출금은 고정생활비 후보이고, 본인 계좌·적금으로 가는 이체는 아니다")
    void autoTransferMatchIsFixedLivingCandidate() {
        var external = new Builder();
        external.autoTransfers.add(autoTransfer(null, null));
        external.bank.add(out(81, 1, LocalDate.of(2026, 11, 20), 120_000, null));
        var ownAccount = new Builder();
        ownAccount.autoTransfers.add(autoTransfer(3L, null));
        ownAccount.bank.add(out(81, 1, LocalDate.of(2026, 11, 20), 120_000, null));
        var savings = new Builder();
        savings.autoTransfers.add(autoTransfer(null, 9L));
        savings.bank.add(out(81, 1, LocalDate.of(2026, 11, 20), 120_000, null));

        assertThat(classify(external, List.of(), TODAY)).containsExactly(Map.entry(bank(81), LIVING_CANDIDATE));
        assertThat(classify(ownAccount, List.of(), TODAY)).containsExactly(Map.entry(bank(81), NEEDS));
        assertThat(classify(savings, List.of(), TODAY)).containsExactly(Map.entry(bank(81), NEEDS));
    }

    private static Builder mixed() {
        var b = new Builder();
        b.bank.add(in(40, 1, SEP_PAY, 3_200_000, "CO"));
        b.bank.add(in(41, 1, OCT_PAY, 3_180_000, "CO"));
        b.bank.add(in(42, 1, NOV_PAY, 3_350_000, "CO"));
        b.bank.add(in(45, 2, NOV_PAY, 50_000, "FRIEND"));
        b.schedules.add(new ScheduleDue(100, 1, LocalDate.of(2026, 10, 15), 450_000, 50_000, 0));
        b.bank.add(out(50, 1, LocalDate.of(2026, 10, 15), 520_000, null));
        b.bank.add(out(70, 1, LocalDate.of(2026, 10, 10), 550_000, "RENT"));
        b.bank.add(out(71, 1, LocalDate.of(2026, 11, 10), 550_000, "RENT"));
        b.bank.add(new BankTxn(72, 1, LocalDate.of(2026, 11, 12), 2_000_000, TransactionDirection.OUT,
                DedupStatus.CONFIRMED, null, TransactionCategory.VARIABLE_EXCLUDED, ClassificationStatus.CANDIDATE,
                ClassificationSource.PATTERN, "01", "SHOP", null, null));
        b.card.add(new CardTxn(30, 1, LocalDate.of(2026, 11, 3), 12_000, CardUsageStatus.APPROVED,
                DedupStatus.CONFIRMED, null, TransactionCategory.VARIABLE_EXCLUDED,
                ClassificationStatus.CANDIDATE, ClassificationSource.SOURCE, "M1"));
        return b;
    }

    @Test
    @DisplayName("어떤 결과에도 VARIABLE_EXCLUDED를 제안하지 않는다")
    void neverProposesVariableExcluded() {
        var result = classify(mixed(), List.of(), TODAY);

        assertThat(result).isNotEmpty();
        assertThat(result.values()).extracting(Proposal::category).doesNotContain(TransactionCategory.VARIABLE_EXCLUDED);
        assertThat(result).containsEntry(bank(72), NEEDS).containsEntry(bank(45), OTHER_INCOME);
    }

    @Test
    @DisplayName("입력 목록 순서가 달라도 결과가 같다")
    void inputOrderDoesNotChangeResult() {
        var forward = mixed();
        var reversed = mixed();
        Collections.reverse(reversed.bank);
        Collections.reverse(reversed.schedules);

        assertThat(classify(reversed, List.of(), TODAY)).isEqualTo(classify(forward, List.of(), TODAY));
    }

    @Test
    @DisplayName("고객 확정 행과 원천 확정 행은 결과 키에 넣지 않는다")
    void protectedRowsSkipped() {
        var b = new Builder();
        b.bank.add(new BankTxn(90, 1, LocalDate.of(2026, 11, 2), 10_000, TransactionDirection.OUT,
                DedupStatus.CONFIRMED, null, TransactionCategory.VARIABLE_INCLUDED, ClassificationStatus.CONFIRMED,
                ClassificationSource.CUSTOMER, "01", null, null, null));
        b.bank.add(new BankTxn(91, 1, LocalDate.of(2026, 11, 3), 10_000, TransactionDirection.OUT,
                DedupStatus.CONFIRMED, null, TransactionCategory.FIXED_LIVING, ClassificationStatus.CONFIRMED,
                ClassificationSource.SOURCE, "01", null, null, null));
        b.bank.add(new BankTxn(92, 1, LocalDate.of(2026, 11, 4), 10_000, TransactionDirection.OUT,
                DedupStatus.CONFIRMED, null, TransactionCategory.NEEDS_CONFIRMATION, ClassificationStatus.NEEDS_CONFIRMATION,
                ClassificationSource.SOURCE, "01", null, null, null));
        b.card.add(new CardTxn(93, 1, LocalDate.of(2026, 11, 3), 12_000, CardUsageStatus.APPROVED,
                DedupStatus.CONFIRMED, null, TransactionCategory.FIXED_LIVING,
                ClassificationStatus.CONFIRMED, ClassificationSource.CUSTOMER, "M1"));

        var result = classify(b, List.of(new MatchProposal(90, TransactionMatchType.LOAN_PAYMENT, 55L, 10_000,
                TransactionMatchStatus.CONFIRMED)), TODAY);

        assertThat(result).containsOnlyKeys(bank(92));
    }

    @Test
    @DisplayName("급여 이벤트로 승격된 월급(SALARY+CONFIRMED+RULE)은 보호하고, 다른 규칙 확정 행은 다시 분류한다")
    void ruleConfirmedSalaryIsProtected() {
        var b = new Builder();
        b.bank.add(new BankTxn(40, 1, SEP_PAY, 3_200_000, TransactionDirection.IN, DedupStatus.CONFIRMED, null,
                TransactionCategory.SALARY, ClassificationStatus.CONFIRMED, ClassificationSource.RULE,
                "01", null, null, null));
        b.bank.add(new BankTxn(41, 1, LocalDate.of(2026, 11, 3), 10_000, TransactionDirection.OUT,
                DedupStatus.CONFIRMED, null, TransactionCategory.FIXED_LIVING, ClassificationStatus.CONFIRMED,
                ClassificationSource.RULE, "01", null, null, null));

        assertThat(classify(b, List.of(), TODAY)).containsOnlyKeys(bank(41));
    }

    @Test
    @DisplayName("고객이 월급으로 확정한 지난 입금은 패턴 근거로 쓰되 결과에는 넣지 않는다")
    void protectedSalaryCountsAsEvidence() {
        var b = new Builder();
        b.bank.add(new BankTxn(40, 1, SEP_PAY, 3_200_000, TransactionDirection.IN, DedupStatus.CONFIRMED, null,
                TransactionCategory.SALARY, ClassificationStatus.CONFIRMED, ClassificationSource.CUSTOMER,
                "01", "CO", null, null));
        b.bank.add(new BankTxn(41, 1, OCT_PAY, 3_180_000, TransactionDirection.IN, DedupStatus.CONFIRMED, null,
                TransactionCategory.SALARY, ClassificationStatus.CONFIRMED, ClassificationSource.CUSTOMER,
                "01", "CO", null, null));
        b.bank.add(in(42, 1, NOV_PAY, 3_350_000, "CO"));

        assertThat(classify(b, List.of(), TODAY)).containsExactly(Map.entry(bank(42), SALARY));
    }

    @Test
    @DisplayName("취소 거래, 중복 의심 거래, 원거래 없는 취소(06/07)는 결과에 넣지 않는다")
    void reversedAndDuplicateRowsSkipped() {
        var b = new Builder();
        b.bank.add(new BankTxn(95, 1, LocalDate.of(2026, 11, 2), 10_000, TransactionDirection.IN,
                DedupStatus.CONFIRMED, 94L, TransactionCategory.NEEDS_CONFIRMATION, ClassificationStatus.NEEDS_CONFIRMATION,
                ClassificationSource.SOURCE, "01", null, null, null));
        b.bank.add(new BankTxn(96, 1, LocalDate.of(2026, 11, 2), 10_000, TransactionDirection.OUT,
                DedupStatus.DUPLICATE, null, TransactionCategory.NEEDS_CONFIRMATION, ClassificationStatus.NEEDS_CONFIRMATION,
                ClassificationSource.SOURCE, "01", null, null, null));
        b.bank.add(new BankTxn(97, 1, LocalDate.of(2026, 11, 2), 10_000, TransactionDirection.OUT,
                DedupStatus.AMBIGUOUS, null, TransactionCategory.NEEDS_CONFIRMATION, ClassificationStatus.NEEDS_CONFIRMATION,
                ClassificationSource.SOURCE, "01", null, null, null));
        b.bank.add(new BankTxn(98, 1, LocalDate.of(2026, 11, 2), 10_000, TransactionDirection.IN,
                DedupStatus.CONFIRMED, null, TransactionCategory.NEEDS_CONFIRMATION, ClassificationStatus.NEEDS_CONFIRMATION,
                ClassificationSource.SOURCE, "06", null, null, null));
        b.card.add(new CardTxn(99, 1, LocalDate.of(2026, 11, 3), 12_000, CardUsageStatus.APPROVED,
                DedupStatus.CONFIRMED, 30L, TransactionCategory.NEEDS_CONFIRMATION,
                ClassificationStatus.NEEDS_CONFIRMATION, ClassificationSource.SOURCE, "M1"));

        assertThat(classify(b, List.of(), TODAY)).isEmpty();
    }
}
