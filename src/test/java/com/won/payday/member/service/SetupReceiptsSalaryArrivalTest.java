package com.won.payday.member.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.OffsetDateTime;
import org.junit.jupiter.api.Test;

class SetupReceiptsSalaryArrivalTest {
    @Test
    void requiresActualCreditStrictlyAfterFirstCompletion() {
        var completed = OffsetDateTime.parse("2026-12-07T10:00:00+09:00");
        assertFalse(SetupReceipts.isNewSalary(null, completed));
        assertFalse(SetupReceipts.isNewSalary(completed, null));
        assertFalse(SetupReceipts.isNewSalary(completed.minusNanos(1), completed));
        assertFalse(SetupReceipts.isNewSalary(completed.withOffsetSameInstant(java.time.ZoneOffset.UTC), completed));
        assertTrue(SetupReceipts.isNewSalary(completed.plusNanos(1), completed));
    }
}
