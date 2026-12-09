package com.won.payday.payday.service;

import static org.junit.jupiter.api.Assertions.*;
import com.won.payday.global.domain.FinanceEnums.PaydayShiftRule;
import java.time.LocalDate;
import java.time.YearMonth;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PayrollCalendarTest {
    private static LocalDate date(String value) { return LocalDate.parse(value); }
    private static LocalDate expected(String month, int day) {
        return PayrollCalendar.expectedPayday(YearMonth.parse(month), day).orElseThrow();
    }

    @Test
    @DisplayName("말일 보정, 주말·성탄절·대체공휴일 및 연속 휴일을 처리한다")
    void adjustsPayday() {
        assertEquals(date("2026-11-25"), expected("2026-11",25));
        assertEquals(date("2026-12-24"), expected("2026-12",25));
        assertEquals(date("2026-11-30"), expected("2026-11",31));
        assertEquals(date("2027-02-26"), expected("2027-02",31));
        assertEquals(date("2026-02-13"), expected("2026-02",18));
        assertEquals(date("2027-02-05"), expected("2027-02",9));
        assertEquals(date("2026-09-23"), expected("2026-09",25));
        assertEquals(date("2027-12-24"), expected("2027-12",27));
        assertEquals(date("2026-04-30"), expected("2026-05",1));
        assertEquals(date("2026-07-16"), expected("2026-07",17));
        assertEquals(date("2026-12-31"), expected("2027-01",1));
    }

    @Test
    @DisplayName("확인된 기간 밖·잘못된 급여일은 임의 확정하지 않는다")
    void rejectsUnknownCalendar() {
        assertTrue(PayrollCalendar.expectedPayday(YearMonth.of(2028,1),25).isEmpty());
        assertTrue(PayrollCalendar.expectedPayday(YearMonth.of(2026,1),1).isEmpty());
        assertTrue(PayrollCalendar.expectedPayday(YearMonth.of(2026,12),0).isEmpty());
        assertTrue(PayrollCalendar.expectedPayday(YearMonth.of(2026,12),32).isEmpty());
        assertTrue(PayrollCalendar.expectedPayday(YearMonth.of(2026,12),null).isEmpty());
    }

    @Test
    @DisplayName("실제 원천과 대조할 지급 예상일 및 월경계 회차를 구분한다")
    void matchesAdjustedAndActualNominal() {
        assertTrue(PayrollCalendar.matchesPayday(date("2026-12-24"),25,PayrollCalendar.RULE));
        assertTrue(PayrollCalendar.matchesPayday(date("2026-12-25"),25,PayrollCalendar.RULE));
        assertFalse(PayrollCalendar.matchesPayday(date("2026-12-23"),25,PayrollCalendar.RULE));
        assertTrue(PayrollCalendar.matchesPayday(date("2026-12-31"),1,PayrollCalendar.RULE));
        assertFalse(PayrollCalendar.matchesPayday(date("2026-12-24"),25,PaydayShiftRule.UNKNOWN));
        assertTrue(PayrollCalendar.matchesPayday(date("2026-12-25"),25,PaydayShiftRule.CALENDAR_DAY));
    }

    @Test
    @DisplayName("다음 급여 회차와 이전 검산 경계를 유지하고 지난 회차를 임의로 넘기지 않는다")
    void nextCycle() {
        assertEquals(date("2026-12-24"),PayrollCalendar.nextPayday(date("2026-11-25"),date("2026-11-25"),25,PayrollCalendar.RULE.name()).orElseThrow());
        assertEquals(date("2026-12-25"),PayrollCalendar.nextPayday(date("2026-11-25"),date("2026-11-25"),25,"CALENDAR_DAY").orElseThrow());
        assertEquals(date("2027-02-01"),PayrollCalendar.nextPayday(date("2026-12-31"),date("2026-12-31"),1,PayrollCalendar.RULE.name()).orElseThrow());
        assertTrue(PayrollCalendar.nextPayday(date("2026-12-24"),date("2026-11-25"),25,PayrollCalendar.RULE.name()).isEmpty());
        assertTrue(PayrollCalendar.nextPayday(date("2027-12-24"),date("2027-12-24"),25,PayrollCalendar.RULE.name()).isEmpty());
        assertTrue(PayrollCalendar.nextPayday(date("2026-11-25"),date("2026-11-25"),25,"UNKNOWN").isEmpty());
    }

    @Test
    @DisplayName("영업일 판단과 앞뒤 영업일은 주말·공휴일을 건너뛰고 검증 범위 밖은 추정하지 않는다")
    void businessDayHelpers() {
        assertTrue(PayrollCalendar.isBusinessDay(date("2026-06-15")));
        assertFalse(PayrollCalendar.isBusinessDay(date("2026-06-13")));
        assertFalse(PayrollCalendar.isBusinessDay(date("2026-06-03")));
        assertFalse(PayrollCalendar.isBusinessDay(date("2028-06-15")));
        assertEquals(date("2026-06-15"), PayrollCalendar.adjacentBusinessDay(date("2026-06-13"), 1).orElseThrow());
        assertEquals(date("2026-06-12"), PayrollCalendar.adjacentBusinessDay(date("2026-06-13"), -1).orElseThrow());
        assertTrue(PayrollCalendar.adjacentBusinessDay(date("2027-12-31"), 1).isEmpty());
    }
}
