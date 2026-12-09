package com.won.payday.transaction.classify;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 반복 거래 판단 공통 규칙 검증. 기존 반복 출금·급여일 추론 동작을 그대로 옮긴 것이다. */
class PatternRulesTest {

    @Test
    @DisplayName("거래처 토큰이 있으면 메모보다 토큰을 반복 키로 쓴다")
    void recurrenceKeyPrefersToken() {
        assertEquals("token:T", PatternRules.recurrenceKey("T", "월세"));
    }

    @Test
    @DisplayName("토큰이 없으면 앞뒤 공백을 뺀 메모를 반복 키로 쓰고 둘 다 없으면 null")
    void recurrenceKeyFallsBackToStrippedMemo() {
        assertEquals("memo:월세", PatternRules.recurrenceKey(null, " 월세 "));
        assertEquals("memo:월세", PatternRules.recurrenceKey(" ", " 월세 "));
        assertNull(PatternRules.recurrenceKey(null, " "));
        assertNull(PatternRules.recurrenceKey(null, null));
    }

    @Test
    @DisplayName("빈 달이 있으면 연속이 아니다")
    void consecutiveDetectsGap() {
        assertFalse(PatternRules.consecutive(List.of(YearMonth.of(2026, 1), YearMonth.of(2026, 3))));
        assertTrue(PatternRules.consecutive(List.of(YearMonth.of(2026, 1), YearMonth.of(2026, 2))));
    }

    @Test
    @DisplayName("금액 허용 비율은 경계값을 포함한다")
    void withinRatioBoundary() {
        assertTrue(PatternRules.withinRatio(110, 100, 0.10));
        assertFalse(PatternRules.withinRatio(111, 100, 0.10));
        assertTrue(PatternRules.withinRatio(90, 100, 0.10));
    }

    @Test
    @DisplayName("중앙값은 짝수 개일 때 아래쪽 값을 쓴다")
    void medianEvenTakesLower() {
        assertEquals(2L, PatternRules.median(List.of(1L, 2L, 3L, 4L)));
        assertEquals(3L, PatternRules.median(List.of(5L, 1L, 3L)));
    }

    @Test
    @DisplayName("주말·공휴일로 당겨진 입금일도 같은 급여일로 본다")
    void inferPaydayHandlesWeekendShift() {
        var dates = List.of(LocalDate.of(2026, 10, 23), LocalDate.of(2026, 11, 25), LocalDate.of(2026, 12, 24));
        assertEquals(Optional.of(25), PatternRules.inferPayday(dates));
    }

    @Test
    @DisplayName("후보가 여럿이거나 없으면 급여일을 정하지 않는다")
    void inferPaydayEmptyWhenAmbiguous() {
        var dates = List.of(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 11, 2), LocalDate.of(2026, 12, 1));
        assertEquals(Optional.empty(), PatternRules.inferPayday(dates));
        assertTrue(PatternRules.paydayCandidates(List.of(LocalDate.of(2026, 10, 5), LocalDate.of(2026, 12, 5))).isEmpty());
    }
}
