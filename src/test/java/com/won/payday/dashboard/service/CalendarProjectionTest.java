package com.won.payday.dashboard.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.won.payday.allocation.domain.AllocationPlan;
import com.won.payday.dashboard.dto.DashboardDtos.*;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.domain.FinanceEnums.PaydayShiftRule;
import com.won.payday.global.domain.FinanceEnums.TransactionCategory;
import com.won.payday.payday.domain.PaydaySetting;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Decision;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.transaction.domain.BankTransaction;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CalendarProjectionTest {
    private static CalendarEntry entry(String id, String date, Direction direction, Long amount, State state, Certainty certainty) {
        return new CalendarEntry(id, LocalDate.parse(date), direction, amount, "합성 검증", state, certainty);
    }

    @Test
    @DisplayName("같은 날 수입 우선 마커, 실제·예정·추정 및 날짜별 목록 일치")
    void projectsSameDayBothDirections() {
        var out = entry("out", "2026-12-24", Direction.OUT, 100000L, State.SCHEDULED, Certainty.CONFIRMED);
        var in = entry("in", "2026-12-24", Direction.IN, null, State.ESTIMATED, Certainty.ESTIMATED);
        var earlier = entry("earlier", "2026-12-02", Direction.OUT, 10L, State.POSTED, Certainty.CONFIRMED);
        var other = entry("other", "2027-01-01", Direction.IN, 1L, State.POSTED, Certainty.CONFIRMED);
        var result = CalendarProjection.project(YearMonth.of(2026,12), List.of(out, other, in, earlier));
        assertEquals(List.of(earlier, in, out), result.entries());
        assertEquals(2, result.days().size());
        assertEquals(Marker.IN, result.days().getLast().marker());
        assertEquals(List.of(in,out), result.days().getLast().entries());
        assertEquals(result.entries(), result.days().stream().flatMap(d -> d.entries().stream()).toList());
        assertNull(result.entries().get(1).amountKrw());
        assertThrows(BusinessException.class, () -> CalendarProjection.project(YearMonth.of(2026,12), List.of(out,out)));
    }

    @Test
    @DisplayName("잘못된 월은 INVALID_MONTH이며 월경계 급여 회차를 구분한다")
    void validatesMonthAndPayrollCycle() {
        assertEquals(YearMonth.of(2026,12), CalendarProjection.month("2026-12"));
        for (String invalid : new String[]{null,"","2026-13","2026-1","0000-01","2026-12-01"," 2026-12"}) {
            var error = assertThrows(BusinessException.class, () -> CalendarProjection.month(invalid));
            assertEquals(ErrorCode.INVALID_MONTH, error.getErrorCode());
        }
        assertEquals(YearMonth.of(2027,1), DashboardReadService.salaryCycle(LocalDate.of(2026,12,31),1));
        assertEquals(YearMonth.of(2026,12), DashboardReadService.salaryCycle(LocalDate.of(2026,12,24),25));
    }

    @Test
    @DisplayName("급여일이 아닌 SALARY 거래는 배너와 급여 회차 후보에서 제외한다")
    void excludesOffCycleSalary() {
        var setting = mock(PaydaySetting.class);
        when(setting.getSalaryAccountId()).thenReturn(10L);
        when(setting.getPaydayDayOfMonth()).thenReturn(25);
        when(setting.getPaydayShiftRule()).thenReturn(PaydayShiftRule.PREVIOUS_BUSINESS_DAY);
        var november = salary(1L, "2026-11-25", "november");
        var bonus = salary(2L, "2026-12-10", "bonus");
        var december = salary(3L, "2026-12-24", "december");
        var classified = new Decision(null, 10L, LocalDate.of(2026, 11, 25), TransactionCategory.SALARY,
                null, null, null, null, null, false, true);
        var decisions = Map.of(1L, classified, 2L, classified, 3L, classified);

        var candidates = DashboardReadService.confirmedSalaries(List.of(bonus, november), decisions, setting);
        assertEquals(List.of(november), candidates);
        assertEquals("november", DashboardReadService.latestUnapplied(candidates, List.of()));
        assertFalse(candidates.stream().anyMatch(s -> DashboardReadService.salaryCycle(
                s.getTransDate(), 25).equals(YearMonth.of(2026, 12))));
        assertEquals(List.of(december, november), DashboardReadService.confirmedSalaries(
                List.of(november, bonus, december), decisions, setting));
        when(setting.getPaydayShiftRule()).thenReturn(PaydayShiftRule.CALENDAR_DAY);
        assertEquals(List.of(november), DashboardReadService.confirmedSalaries(
                List.of(november, bonus, december), decisions, setting));
    }

    private static BankTransaction salary(long id, String date, String ref) {
        var txn = mock(BankTransaction.class);
        when(txn.getId()).thenReturn(id);
        when(txn.getAccountId()).thenReturn(10L);
        when(txn.getTransDate()).thenReturn(LocalDate.parse(date));
        when(txn.getReversalOfId()).thenReturn(null);
        when(txn.getSourceRowKey()).thenReturn(ref);
        return txn;
    }

    @Test
    @DisplayName("최근 확인 급여 적용 이후 과거 급여 배너를 되살리지 않는다")
    void latestSalaryOnly() {
        var newest = mock(BankTransaction.class);
        when(newest.getId()).thenReturn(2L);
        when(newest.getSourceRowKey()).thenReturn("latest");
        var older = mock(BankTransaction.class);
        var applied = mock(AllocationPlan.class);
        when(applied.getDepositTxnId()).thenReturn(2L);
        assertEquals("latest", DashboardReadService.latestUnapplied(List.of(newest,older),List.of()));
        assertNull(DashboardReadService.latestUnapplied(List.of(newest,older),List.of(applied)));
        assertNull(DashboardReadService.latestUnapplied(List.of(),List.of(applied)));
    }
}
