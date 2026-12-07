package com.won.payday.payday.service;

import com.won.payday.ai.service.LivingCashflowCalculator;
import com.won.payday.ai.service.LivingCashflowCalculator.Account;
import com.won.payday.ai.service.LivingCashflowCalculator.Cycle;
import com.won.payday.ai.service.LivingCashflowCalculator.Flow;
import com.won.payday.ai.service.LivingCashflowCalculator.Input;
import com.won.payday.ai.service.LivingCashflowCalculator.Kind;
import com.won.payday.global.domain.FinanceEnums.TransactionCategory;
import com.won.payday.transaction.domain.BankTransaction;
import com.won.payday.transaction.service.TransactionClassificationPolicy;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Decision;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Ref;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Row;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Source;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import static com.won.payday.global.domain.FinanceEnums.TransactionCategory.*;
import static com.won.payday.global.domain.FinanceEnums.TransactionDirection.IN;
import static com.won.payday.global.domain.FinanceEnums.TransactionDirection.OUT;
import static com.won.payday.payday.service.SalaryRemainingCalculatorTest.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

/**
 * 분류기와 두 계산기의 합성 연결 검증. 공개 API·V5CashflowProjection·DB 통합 테스트는 아니다.
 * 기존 독립 P01 fixture를 변경하지 않는다. 기대값은 아래 원천으로 직접 산술한 검토값이다.
 */
class SalaryRemainingLivingIntegrationTest {
    private final TransactionClassificationPolicy classification = new TransactionClassificationPolicy();
    private final LivingCashflowCalculator living = new LivingCashflowCalculator();

    // TODO: 기대값 팀 확인 필요. 정책 승인 전 합성 예시.
    // 급여 100만원, 실제 출금 10만원, 직전 3주기의 평균 변동 생활비 40만원.
    // 생활비 출금이면 잔여 원금 90만원 - 남은 생활비 30만원 = 선택 60만원.
    @Test
    @DisplayName("같은 생활비 출금은 잔여 급여와 남은 변동 생활비에 한 번씩 반영된다")
    void includedDebitReducesBothPrincipalAndRemainingLiving() {
        var result = calculate(VARIABLE_INCLUDED);
        assertEquals(100_000L, result.debit().forecastConsumptionKrw());
        assertEquals(900_000L, result.remaining().selectableMaxKrw());
        assertEquals(300_000L, result.forecast().baseline().variableNeedKrw());
        assertEquals(300_000L, result.forecast().baseline().mandatoryNeedKrw());
        assertEquals(600_000L, result.discretionary());
        assertEquals(NEXT.minusDays(1), result.forecast().baseline().dailyBalances().getLast().day());
    }

    // 같은 현금 출금이지만 생활비 제외라면 전망 40만원은 유지한다.
    // 잔여 원금 90만원 - 남은 생활비 40만원 = 선택 50만원.
    @Test
    @DisplayName("생활비 제외 출금은 잔여 급여만 줄이고 생활비 전망을 줄이지 않는다")
    void excludedDebitReducesPrincipalOnly() {
        var result = calculate(VARIABLE_EXCLUDED);
        assertEquals(0L, result.debit().forecastConsumptionKrw());
        assertEquals(900_000L, result.remaining().selectableMaxKrw());
        assertEquals(400_000L, result.forecast().baseline().variableNeedKrw());
        assertEquals(400_000L, result.forecast().baseline().mandatoryNeedKrw());
        assertEquals(500_000L, result.discretionary());
    }

    // 고정 생활비 예정 20만원 중 동일한 은행 출금 10만원이 기납부로 검증되었다고 가정.
    // 90만원 - (변동 전망 40만원 + 고정 미납 10만원) = 선택 40만원.
    @Test
    @DisplayName("고정 생활비 부분 납부는 잔여 급여와 지급 예정액의 미납분에 연결된다")
    void fixedDebitOnlyLeavesOutstandingPayment() {
        var result = calculate(FIXED_LIVING);
        assertEquals(100_000L, result.debit().forecastConsumptionKrw());
        assertEquals(900_000L, result.remaining().selectableMaxKrw());
        assertEquals(400_000L, result.forecast().baseline().variableNeedKrw());
        assertEquals(500_000L, result.forecast().baseline().mandatoryNeedKrw());
        assertEquals(400_000L, result.discretionary());
    }

    private record ReviewResult(Decision debit, SalaryRemainingCalculator.Result remaining,
                                LivingCashflowCalculator.Result forecast, long discretionary) {}

    private ReviewResult calculate(TransactionCategory purpose) {
        var salary = row(1, SALARY, IN, 1_000_000, AS_OF.minusHours(3));
        var debit = row(2, purpose, OUT, 100_000, AS_OF.minusHours(1));
        when(salary.getConsumptionIncluded()).thenReturn(false);
        when(debit.getConsumptionIncluded()).thenReturn(purpose != VARIABLE_EXCLUDED);
        var bankRows = List.of(salary, debit);
        // 실제 분류기의 동일한 Decision 목록을 잔여 급여 계산과 생활비 계산 입력에 연결한다.
        var classified = classification.classify(bankRows.stream().map(SalaryRemainingLivingIntegrationTest::normalize).toList(),
                List.of(), List.of());
        var movement = classified.stream().filter(d -> d.ref().equals(new Ref(Source.BANK,2L)))
                .findFirst().orElseThrow();
        assertEquals(-100_000L, movement.accountMovementKrw());
        // 입금 전 잔액 25만원으로 10만원 출금 이후에도 계좌 잔액은 115만원.
        // 기존 min(급여 입금액, 잔액, 출금가능액)만으로는 100만원 전액을 선택하게 된다.
        var account = account(1_150_000,1_150_000,AS_OF);
        assertEquals(1_000_000L, Math.min(salary.getAmount(),
                Math.min(account.getBalance(),account.getWithdrawableAmount())));
        var remaining = SalaryRemainingCalculator.calculate(account,
                salary, AS_OF, SYNC, NEXT, bankRows, classified);
        assertNotNull(remaining);

        // 이 합성 원천에는 은행 거래만 있으며 환불·매칭 충돌이 없다.
        // V5CashflowProjection의 모든 원천/기간/기납부 연결을 대체하는 테스트는 아니다.
        long variableAlreadySpent = classified.stream()
                .filter(d -> d.category() == VARIABLE_INCLUDED)
                .mapToLong(Decision::forecastConsumptionKrw).sum();
        List<Flow> flows = purpose == FIXED_LIVING
                ? List.of(new Flow("fixed-bill", "salary", DAY.plusDays(3), Kind.FIXED_LIVING,
                        200_000L, Math.negateExact(movement.accountMovementKrw()), 0L,
                        "confirmed", List.of("ev-bank-2","ev-fixed-bill")))
                : List.of();
        var history = List.of(
                new Cycle(LocalDate.parse("2026-08-25"), LocalDate.parse("2026-09-23"), 300_000L, List.of("ev-cycle-1")),
                new Cycle(LocalDate.parse("2026-09-23"), LocalDate.parse("2026-10-23"), 400_000L, List.of("ev-cycle-2")),
                new Cycle(LocalDate.parse("2026-10-23"), DAY, 500_000L, List.of("ev-cycle-3")));
        var forecast = living.calculate(new Input(DAY, NEXT, remaining.selectableMaxKrw(),
                "salary", DAY.plusDays(1), List.of(new Account("salary",0L,List.of("ev-salary"))),
                history, flows, variableAlreadySpent, List.of("ev-bank-2"), false, List.of()));
        assertFalse(forecast.unresolved());
        assertEquals(0L, forecast.baseline().budgetShortfallKrw());
        return new ReviewResult(movement, remaining, forecast,
                Math.subtractExact(remaining.selectableMaxKrw(), forecast.baseline().mandatoryNeedKrw()));
    }

    private static Row normalize(BankTransaction row) {
        return new Row(new Ref(Source.BANK, row.getId()), row.getAccountId(), row.getSourceRowKey(),
                row.getTransDate(), row.getAmount(), row.getDirection(), row.getCategory(),
                row.getClassificationStatus(), row.getDedupStatus(), row.getConsumptionIncluded(),
                row.getReversalOfId(), row.getRawTransType(), null);
    }
}
