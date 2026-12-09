package com.won.payday.expense.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.won.payday.account.domain.CardUsage;
import com.won.payday.global.domain.FinanceEnums.ClassificationSource;
import com.won.payday.global.domain.FinanceEnums.ClassificationStatus;
import com.won.payday.global.domain.FinanceEnums.DedupStatus;
import com.won.payday.global.domain.FinanceEnums.TransactionCategory;
import com.won.payday.global.domain.FinanceEnums.TransactionDirection;
import com.won.payday.transaction.domain.BankTransaction;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 모호한 거래 확인 화면의 반복일 표시 규칙만 검증한다. 금액·분류 결과를 바꾸지 않는 표시용 추정이다.
 * TODO: 기대값 팀 확인 필요 — 반복 판단 기준(두 달 이상·같은 통장·같은 상대 또는 메모·같은 금액)은 12/02 검토안이다.
 */
class ExpenseClassificationServiceTest {

    private static BankTransaction tx(long account, long amount, String day, String token, String memo) {
        BankTransaction t = mock(BankTransaction.class);
        when(t.getAccountId()).thenReturn(account);
        when(t.getAmount()).thenReturn(amount);
        when(t.getTransDate()).thenReturn(LocalDate.parse(day));
        when(t.getCounterpartyToken()).thenReturn(token);
        when(t.getMemoMasked()).thenReturn(memo);
        when(t.getDirection()).thenReturn(TransactionDirection.OUT);
        when(t.getDedupStatus()).thenReturn(DedupStatus.CONFIRMED);
        when(t.getReversalOfId()).thenReturn(null);
        return t;
    }

    @Test
    @DisplayName("같은 메모·금액이 세 달 나가면 가장 자주 나온 날짜를 반복일로 본다")
    void usesMostFrequentDay() {
        var sep = tx(1, 200_000, "2026-09-21", null, "목적 확인 필요");
        var oct = tx(1, 200_000, "2026-10-20", null, "목적 확인 필요");
        var nov = tx(1, 200_000, "2026-11-20", null, "목적 확인 필요");
        assertEquals(20, ExpenseClassificationService.recurringDay(nov, List.of(sep, oct, nov)));
    }

    @Test
    @DisplayName("한 달만 있거나 금액·통장이 다르면 반복으로 보지 않는다")
    void requiresTwoMonthsSameAccountAndAmount() {
        var only = tx(1, 30_000, "2026-11-12", "token-a", null);
        assertNull(ExpenseClassificationService.recurringDay(only, List.of(only)));
        var otherAmount = tx(1, 31_000, "2026-10-12", "token-a", null);
        var otherAccount = tx(2, 30_000, "2026-09-12", "token-a", null);
        assertNull(ExpenseClassificationService.recurringDay(only, List.of(only, otherAmount, otherAccount)));
    }

    @Test
    @DisplayName("상대 토큰이 있으면 메모보다 우선하고 횟수가 같으면 최근 날짜를 쓴다")
    void prefersTokenAndLatestDayOnTie() {
        var oct = tx(1, 30_000, "2026-10-13", "token-a", "메모 A");
        var nov = tx(1, 30_000, "2026-11-12", "token-a", "메모 B");
        assertEquals(12, ExpenseClassificationService.recurringDay(nov, List.of(oct, nov)));
        var otherToken = tx(1, 30_000, "2026-09-12", "token-b", "메모 B");
        assertEquals(12, ExpenseClassificationService.recurringDay(nov, List.of(oct, nov, otherToken)));
    }

    @Test
    @DisplayName("상대와 메모가 모두 없으면 반복 여부를 판단하지 않는다")
    void needsCounterpartyOrMemo() {
        var oct = tx(1, 30_000, "2026-10-12", null, " ");
        var nov = tx(1, 30_000, "2026-11-12", null, null);
        assertNull(ExpenseClassificationService.recurringDay(nov, List.of(oct, nov)));
    }

    @Test
    @DisplayName("고객 답변으로 은행 거래 분류가 바뀌면 분류 출처를 CUSTOMER로 기록한다")
    void classifySetsCustomerSource() {
        BankTransaction t = mock(BankTransaction.class);
        ExpenseClassificationService.applyCustomerAnswer(t, TransactionCategory.FIXED_LIVING, ClassificationStatus.CONFIRMED, true);
        verify(t).setCategory(TransactionCategory.FIXED_LIVING);
        verify(t).setClassificationStatus(ClassificationStatus.CONFIRMED);
        verify(t).setClassificationSource(ClassificationSource.CUSTOMER);
    }

    @Test
    @DisplayName("고객 답변으로 카드 이용 분류가 바뀌면 분류 출처를 CUSTOMER로 기록한다")
    void classifySetsCustomerSourceOnCard() {
        CardUsage t = mock(CardUsage.class);
        ExpenseClassificationService.applyCustomerAnswer(t, TransactionCategory.VARIABLE_INCLUDED, ClassificationStatus.CONFIRMED, true);
        verify(t).setClassificationSource(ClassificationSource.CUSTOMER);
    }
}
