package com.won.payday.transaction.classify;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BusinessDaysTest {

    private static LocalDate date(String value) {
        return LocalDate.parse(value);
    }

    @Test
    @DisplayName("영업일 판단과 앞뒤 영업일은 주말·공휴일을 건너뛰고 검증 범위 밖은 추정하지 않는다")
    void businessDayHelpers() {
        assertTrue(BusinessDays.isBusinessDay(date("2026-06-15")));
        assertFalse(BusinessDays.isBusinessDay(date("2026-06-13")));
        assertFalse(BusinessDays.isBusinessDay(date("2026-06-03")));
        assertFalse(BusinessDays.isBusinessDay(date("2028-06-15")));
        assertTrue(BusinessDays.isBusinessDay(date("2026-07-31")));
        assertFalse(BusinessDays.isBusinessDay(date("2026-01-31")));
        assertEquals(date("2026-06-15"), BusinessDays.adjacentBusinessDay(date("2026-06-13"), 1).orElseThrow());
        assertEquals(date("2026-06-12"), BusinessDays.adjacentBusinessDay(date("2026-06-13"), -1).orElseThrow());
        assertTrue(BusinessDays.adjacentBusinessDay(date("2027-12-31"), 1).isEmpty());
    }
}
