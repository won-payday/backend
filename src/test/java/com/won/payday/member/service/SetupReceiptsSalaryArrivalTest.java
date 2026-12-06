package com.won.payday.member.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.OffsetDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SetupReceiptsSalaryArrivalTest {
    @Test
    @DisplayName("최초 설정 완료 이후 실제 입금 시각이 확인된 급여만 신규 급여로 판단한다")
    void requiresActualCreditStrictlyAfterFirstCompletion() {
        var completed = OffsetDateTime.parse("2026-12-07T10:00:00+09:00");
        assertFalse(SetupReceipts.isNewSalary(null, completed));
        assertFalse(SetupReceipts.isNewSalary(completed, null));
        assertFalse(SetupReceipts.isNewSalary(completed.minusNanos(1), completed));
        assertFalse(SetupReceipts.isNewSalary(completed.withOffsetSameInstant(java.time.ZoneOffset.UTC), completed));
        assertTrue(SetupReceipts.isNewSalary(completed.plusNanos(1), completed));
    }
}
