package com.won.payday.member.service;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DemoAccountBatchTest {
    private static final List<String> PERSONAS = List.of("P01", "P01", "P02", "P03", "P04", "P05");
    private static final LocalDate DATE = LocalDate.parse("2026-12-08");

    @Test
    @DisplayName("고정 여섯 슬롯은 서로 다른 예약 ID를 가지며 공개 가입 대상이 아니다")
    void reservedSlots() {
        var plan = new DemoAccountBatch.Plan("payday_seed_review", DATE, "ABCDE", PERSONAS, 20);
        var ids = java.util.stream.IntStream.rangeClosed(1, 6).mapToObj(plan::loginId).toList();
        assertEquals(6, ids.stream().distinct().count());
        assertTrue(ids.stream().allMatch(id -> id.length() == 10 && SignupService.reservedLoginId(id)));
        assertFalse(SignupService.reservedLoginId("D194ABCDE7"));
        assertThrows(IllegalArgumentException.class, () -> plan.loginId(0));
        assertThrows(IllegalArgumentException.class, () -> plan.loginId(7));
        assertFalse(plan.toString().contains("ABCDE"));
    }

    @Test
    @DisplayName("날짜·정원·배치·시나리오 불일치를 생성 전에 거절한다")
    void invalidPlan() {
        assertThrows(IllegalArgumentException.class, () -> new DemoAccountBatch.Plan("bad/db", DATE, "ABCDE", PERSONAS, 20));
        assertThrows(IllegalArgumentException.class, () -> new DemoAccountBatch.Plan("review", null, "ABCDE", PERSONAS, 20));
        assertThrows(IllegalArgumentException.class, () -> new DemoAccountBatch.Plan("review", DATE, "bad", PERSONAS, 20));
        assertThrows(IllegalArgumentException.class, () -> new DemoAccountBatch.Plan("review", DATE, "ABCDE", PERSONAS, 5));
        assertThrows(IllegalArgumentException.class, () -> new DemoAccountBatch.Plan("review", DATE, "ABCDE", PERSONAS.subList(0, 5), 20));
        assertThrows(IllegalArgumentException.class, () -> new DemoAccountBatch.Plan("review", DATE, "ABCDE",
                List.of("P01", "P01", "P02", "P03", "P04", "P99"), 20));
    }
}
