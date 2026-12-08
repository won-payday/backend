package com.won.payday.payday.service;

import com.won.payday.account.domain.BankAccount;
import com.won.payday.global.domain.FinanceEnums.ClassificationStatus;
import com.won.payday.global.domain.FinanceEnums.DedupStatus;
import com.won.payday.global.domain.FinanceEnums.TransactionCategory;
import com.won.payday.global.domain.FinanceEnums.TransactionDirection;
import com.won.payday.transaction.domain.BankTransaction;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Decision;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Ref;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Source;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;
import static com.won.payday.global.domain.FinanceEnums.ClassificationStatus.CONFIRMED;
import static com.won.payday.global.domain.FinanceEnums.TransactionCategory.*;
import static com.won.payday.global.domain.FinanceEnums.TransactionDirection.IN;
import static com.won.payday.global.domain.FinanceEnums.TransactionDirection.OUT;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SalaryRemainingCalculatorTest {
    static final long ACCOUNT = 12L, SYNC = 31L;
    static final LocalDate DAY = LocalDate.parse("2026-11-25"), NEXT = LocalDate.parse("2026-12-24");
    static final OffsetDateTime AS_OF = OffsetDateTime.parse("2026-11-25T12:00:00+09:00");

    @Test
    @DisplayName("P01 기존 자료의 급여 우선 차감 검토값과 역사적 기대값을 분리한다")
    void p01CandidateUses310Not320WithoutChangingOldFixture() {
        // 기존 합성 원천을 별도 수동 산술로 대조한 정책 검토값. TODO: 기대값 팀 확인 필요.
        var salary = row(1, SALARY, IN, 3_200_000, AS_OF.minusHours(3));
        var bonus = row(2, OTHER_INCOME, IN, 100_000, AS_OF.minusHours(2));
        var out = row(3, VARIABLE_EXCLUDED, OUT, 100_000, AS_OF.minusHours(1));
        var result = calc(account(3_450_000, 3_450_000, AS_OF), salary, AS_OF, NEXT,
                List.of(salary, bonus, out));
        assertEquals(new SalaryRemainingCalculator.Result(3_100_000, 3_100_000), result);
    }

    @Test
    @DisplayName("실제 은행 출금과 생활비·중복·카드 사용을 구분한다")
    void knownBankMovementNotConsumptionControlsCap() {
        var salary = row(1, SALARY, IN, 1_000, AS_OF.minusHours(4));
        var before = row(2, VARIABLE_INCLUDED, OUT, 100, AS_OF.minusHours(5));
        var savings = row(3, FIXED_SAVING, OUT, 200, AS_OF.minusHours(3));
        var transfer = row(4, TRANSFER_DUPLICATE, OUT, 100, AS_OF.minusHours(2));
        var unknownPurpose = row(5, UNKNOWN, OUT, 50, AS_OF.minusHours(1));
        var duplicate = row(6, VARIABLE_INCLUDED, OUT, 200, AS_OF.minusHours(3));
        when(duplicate.getDedupStatus()).thenReturn(DedupStatus.DUPLICATE);
        var otherAccount = row(7, VARIABLE_INCLUDED, OUT, 500, AS_OF.minusHours(1));
        when(otherAccount.getAccountId()).thenReturn(99L);
        var rows = List.of(salary, before, savings, transfer, unknownPurpose, duplicate, otherAccount);
        var decisions = new ArrayList<>(decisions(rows));
        // 카드 사용 기록은 은행 실출금과 별도로 차감하지 않는다.
        decisions.add(new Decision(new Ref(Source.CARD, 50), ACCOUNT, DAY, VARIABLE_INCLUDED,
                CONFIRMED, true, 300L, 0L, 0L, false, false));
        assertEquals(new SalaryRemainingCalculator.Result(650, 600),
                SalaryRemainingCalculator.calculate(account(900, 600, AS_OF), salary, AS_OF, SYNC,
                        NEXT, rows, decisions));
    }

    @Test
    @DisplayName("전액 소진된 급여를 기타 입금으로 늘리지 않는다")
    void laterIncomeCannotReplenishFullySpentSalary() {
        var salary = row(1, SALARY, IN, 1_000, AS_OF.minusHours(3));
        var out = row(2, FIXED_DEBT, OUT, 1_200, AS_OF.minusHours(2));
        var other = row(3, OTHER_INCOME, IN, 10_000, AS_OF.minusHours(1));
        assertEquals(new SalaryRemainingCalculator.Result(0, 0),
                calc(account(10_000, 10_000, AS_OF), salary, AS_OF, NEXT, List.of(salary,out,other)));
    }

    @Test
    @DisplayName("연결된 부분 환불은 실제 급여 차감액까지만 복원한다")
    void linkedRefundRestoresOnlyOriginalSalaryDebitedAmount() {
        var salary = row(1, SALARY, IN, 1_000, AS_OF.minusHours(5));
        var out1 = row(2, VARIABLE_INCLUDED, OUT, 900, AS_OF.minusHours(4));
        var out2 = row(3, VARIABLE_INCLUDED, OUT, 300, AS_OF.minusHours(3));
        var refund1 = refund(4, 250, AS_OF.minusHours(2), 3L);
        var refund2 = refund(5, 50, AS_OF.minusHours(1), 3L);
        assertEquals(new SalaryRemainingCalculator.Result(100, 100),
                calc(account(1_000, 1_000, AS_OF), salary, AS_OF, NEXT, List.of(salary,out1,out2,refund1,refund2)));
        var excessive = refund(6, 1, AS_OF, 3L);
        assertNull(calc(account(1_000, 1_000, AS_OF), salary, AS_OF, NEXT,
                List.of(salary,out1,out2,refund1,refund2,excessive)));
    }

    @Test
    @DisplayName("입금 전 지출 환불과 기타 입금은 급여를 복원하지 않는다")
    void preSalaryRefundAndUnlinkedIncomeDoNotRestoreSalary() {
        var salary = row(1, SALARY, IN, 1_000, AS_OF.minusHours(4));
        var prior = row(2, VARIABLE_INCLUDED, OUT, 400, AS_OF.minusHours(5));
        var out = row(3, FIXED_LIVING, OUT, 300, AS_OF.minusHours(3));
        var refund = refund(4, 400, AS_OF.minusHours(2), 2L);
        var other = row(5, OTHER_INCOME, IN, 400, AS_OF.minusHours(1));
        assertEquals(new SalaryRemainingCalculator.Result(700, 700),
                calc(account(1_500, 1_500, AS_OF), salary, AS_OF, NEXT, List.of(salary,prior,out,refund,other)));
        when(refund.getReversalOfId()).thenReturn(99L);
        assertNull(calc(account(1_500, 1_500, AS_OF), salary, AS_OF, NEXT, List.of(salary,prior,out,refund,other)));
    }

    @Test
    @DisplayName("순서·거래 판정·원천이 미확인되면 한도도 미확인이다")
    void ambiguousTimeMissingDecisionAndUnverifiedDedupAreUnknown() {
        var salary = row(1, SALARY, IN, 1_000, AS_OF.minusHours(3));
        var debit = row(2, FIXED_LIVING, OUT, 100, AS_OF.minusHours(3));
        var acct = account(1_200, 1_200, AS_OF);
        // 정상 원천이 먼저 통과해야 미확인 분기 검증의 거짓 양성을 방지할 수 있다.
        when(debit.getTransAt()).thenReturn(AS_OF.minusHours(1));
        assertEquals(new SalaryRemainingCalculator.Result(900,900),
                calc(acct,salary,AS_OF,NEXT,List.of(salary,debit)));
        when(debit.getTransAt()).thenReturn(AS_OF.minusHours(3));
        assertNull(calc(acct,salary,AS_OF,NEXT,List.of(salary,debit)));
        when(debit.getTransAt()).thenReturn(null);
        assertNull(calc(acct,salary,AS_OF,NEXT,List.of(salary,debit)));
        when(debit.getTransAt()).thenReturn(AS_OF.minusHours(1));
        var rows = List.of(salary,debit);
        assertNull(SalaryRemainingCalculator.calculate(acct,salary,AS_OF,SYNC,NEXT,rows,decisions(List.of(salary))));
        when(debit.getDedupStatus()).thenReturn(null);
        assertNull(calc(acct,salary,AS_OF,NEXT,rows));
        when(debit.getDedupStatus()).thenReturn(DedupStatus.CONFIRMED);
        when(debit.getSyncId()).thenReturn(99L);
        assertNull(calc(acct,salary,AS_OF,NEXT,rows));
    }

    @Test
    @DisplayName("다음 회차 또는 더 최근 급여는 이전 회차 배분을 차단한다")
    void nextPaydayAndNewerConfirmedSalaryEndOldCycle() {
        var salary = row(1,SALARY,IN,1_000,AS_OF.minusHours(3));
        var nextAt = OffsetDateTime.parse("2026-12-24T09:00:00+09:00");
        assertEquals(new SalaryRemainingCalculator.Result(0,0),
                calc(account(1_000,1_000,nextAt),salary,nextAt,NEXT,List.of(salary)));
        var later = row(2,SALARY,IN,1_000,AS_OF.minusHours(1));
        assertEquals(new SalaryRemainingCalculator.Result(0,0),
                calc(account(2_000,2_000,AS_OF),salary,AS_OF,NEXT,List.of(salary,later)));
        var reversed = row(3, TRANSFER_DUPLICATE, OUT, 1_000, AS_OF);
        when(reversed.getReversalOfId()).thenReturn(2L);
        assertNull(calc(account(1_000,1_000,AS_OF),salary,AS_OF,NEXT,List.of(salary,later,reversed)));
    }

    @Test
    @DisplayName("잔액·출금가능액 상한과 미래 거래를 검증한다")
    void balanceAndWithdrawalCapAreIndependentAndFutureRowsFail() {
        var salary = row(1,SALARY,IN,1_000,AS_OF.minusHours(3));
        assertEquals(new SalaryRemainingCalculator.Result(800,600),
                calc(account(800,600,AS_OF),salary,AS_OF,NEXT,List.of(salary)));
        var acct = account(800,600,AS_OF);
        when(acct.getWithdrawableAmount()).thenReturn(null);
        assertNull(calc(acct,salary,AS_OF,NEXT,List.of(salary)));
        var future = row(2,FIXED_LIVING,OUT,100,AS_OF.plusSeconds(1));
        assertNull(calc(account(800,600,AS_OF),salary,AS_OF,NEXT,List.of(salary,future)));
    }

    static BankAccount account(long balance, long withdrawable, OffsetDateTime asOf) {
        var account = mock(BankAccount.class);
        when(account.getId()).thenReturn(ACCOUNT);
        when(account.getBalance()).thenReturn(balance);
        when(account.getWithdrawableAmount()).thenReturn(withdrawable);
        when(account.getBalanceAsOf()).thenReturn(asOf);
        return account;
    }

    static BankTransaction row(long id, TransactionCategory cat, TransactionDirection direction,
                                long amount, OffsetDateTime at) {
        var row = mock(BankTransaction.class);
        when(row.getId()).thenReturn(id);
        when(row.getAccountId()).thenReturn(ACCOUNT);
        when(row.getSyncId()).thenReturn(SYNC);
        when(row.getSourceRowKey()).thenReturn("review-" + id);
        when(row.getTransDate()).thenReturn(at.toLocalDate());
        when(row.getTransAt()).thenReturn(at);
        when(row.getCategory()).thenReturn(cat);
        when(row.getDirection()).thenReturn(direction);
        when(row.getAmount()).thenReturn(amount);
        when(row.getDedupStatus()).thenReturn(DedupStatus.CONFIRMED);
        when(row.getClassificationStatus()).thenReturn(CONFIRMED);
        // Mockito의 Long 기본 반환값(0L)은 원거래 참조가 없는 정상 거래(null)와 다르다.
        when(row.getReversalOfId()).thenReturn(null);
        return row;
    }

    static BankTransaction refund(long id,long amount,OffsetDateTime at,long original) {
        var row = row(id, TRANSFER_DUPLICATE, IN, amount, at);
        when(row.getReversalOfId()).thenReturn(original);
        return row;
    }

    static List<Decision> decisions(List<BankTransaction> rows) {
        return rows.stream().filter(r -> r.getDedupStatus()!=DedupStatus.DUPLICATE)
                .map(r -> new Decision(new Ref(Source.BANK,r.getId()), r.getAccountId(), r.getTransDate(),
                        r.getCategory(), r.getCategory()==UNKNOWN ? ClassificationStatus.UNKNOWN : CONFIRMED,
                        false, 0L, r.getDirection()==OUT ? -r.getAmount() : r.getAmount(), null,
                        r.getCategory()==UNKNOWN, r.getCategory()==SALARY && r.getDirection()==IN))
                .toList();
    }

    private static SalaryRemainingCalculator.Result calc(BankAccount account, BankTransaction salary,
            OffsetDateTime asOf, LocalDate next, List<BankTransaction> rows) {
        return SalaryRemainingCalculator.calculate(account,salary,asOf,SYNC,next,rows,decisions(rows));
    }

    @Test
    @DisplayName("급여 입금 15일 뒤 기납부 월세·적금·생활비와 타 계좌 납부를 구분한다")
    void lateEntryRetainsOnlyUnspentSalary() {
        // TODO: 기대값 팀 확인 필요 — 노션 정책 예시이며 기존 승인 독립 fixture에는 없는 합성 경계.
        // 12/08 확정 정책의 합성 검산. 다른 계좌 지출과 기타 입금은 급여 귀속에서 제외.
        var salary = row(1, SALARY, IN, 3_200_000L, AS_OF.minusDays(15));
        var rent = row(2, FIXED_LIVING, OUT, 650_000L, AS_OF.minusDays(12));
        var variable = row(3, VARIABLE_INCLUDED, OUT, 250_000L, AS_OF.minusDays(8));
        var saving = row(4, FIXED_SAVING, OUT, 300_000L, AS_OF.minusDays(5));
        var otherIncome = row(5, OTHER_INCOME, IN, 100_000L, AS_OF.minusDays(4));
        var otherAccount = row(6, FIXED_DEBT, OUT, 50_000L, AS_OF.minusDays(2));
        when(otherAccount.getAccountId()).thenReturn(99L);
        var rows = List.of(salary, rent, variable, saving, otherIncome, otherAccount);
        assertEquals(new SalaryRemainingCalculator.Result(2_000_000L, 2_000_000L),
                calc(account(2_350_000L, 2_350_000L, AS_OF), salary, AS_OF, NEXT, rows));
        assertEquals(new SalaryRemainingCalculator.Result(2_000_000L, 1_800_000L),
                calc(account(2_350_000L, 1_800_000L, AS_OF), salary, AS_OF, NEXT, rows));
    }
}
