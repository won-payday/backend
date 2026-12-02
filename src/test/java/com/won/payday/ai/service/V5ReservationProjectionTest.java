package com.won.payday.ai.service;

import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.ai.contract.V5WireGuard;
import com.won.payday.ai.dto.FinancialSnapshot;
import com.won.payday.ai.dto.FinancialSnapshot.BankAccountRow;
import com.won.payday.ai.dto.FinancialSnapshot.BankTransactionRow;
import com.won.payday.ai.dto.FinancialSnapshot.FinanceSyncRow;
import com.won.payday.ai.dto.FinancialSnapshot.FundReservationRow;
import com.won.payday.ai.dto.FinancialSnapshot.PlannedCashflowRow;
import com.won.payday.ai.dto.FinancialSnapshot.SavingsContractRow;
import com.won.payday.ai.dto.FinancialSnapshot.AllocationItemFundingRow;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class V5ReservationProjectionTest {
    private static final OffsetDateTime AS_OF = OffsetDateTime.parse("2026-11-25T12:00:00+09:00");
    private final V5JsonSchemaValidator schema = new V5JsonSchemaValidator();
    private final V5ReservationProjection projection =
            new V5ReservationProjection(schema, new V5InputProjection(schema, new V5WireGuard(schema)));

    private Map<String, Object> expected() throws Exception {
        try (var in = getClass().getResourceAsStream("/fixtures/verification/v2.1/seed-read-expected.json")) {
            return schema.readObject(new String(java.util.Objects.requireNonNull(in).readAllBytes(),
                    StandardCharsets.UTF_8));
        }
    }

    private long amount(Map<String, Object> row, String key) {
        return ((Number) row.get(key)).longValue();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> object(Object value) {
        return (Map<String, Object>) value;
    }

    private V5ReservationProjection.Result project(long balanceDelta, long withdrawableDelta,
                                                     boolean linked, boolean approved) throws Exception {
        var expected = expected();
        var account = object(expected.get("salaryAccount"));
        var reservation = object(object(expected.get("reservations")).get("P01"));
        long balance = amount(account, "balance");
        long reserved = amount(reservation, "remainingAmount");
        String key = (String) reservation.get("key");
        // 급여 및 예정 납입액은 #60 customer_seed.json의 P01 원천 값이다.
        var salary = new BankTransactionRow(2L, 1L, 3L, "CONFIRMED", AS_OF.toLocalDate(),
                AS_OF.minusHours(3), "IN", 3200000L, balance, "SALARY", "CONFIRMED",
                false, true, null, null, null);
        var bank = new BankAccountRow(1L, "0010001", "DEMAND_DEPOSIT", "ACTIVE", false,
                balance + balanceDelta, amount(account, "withdrawableAmount") + withdrawableDelta,
                "KRW", AS_OF, 3L);
        var sync = new FinanceSyncRow(3L, "0010001", "BANK", null, "MOCK_MYDATA",
                null, "SUCCESS", AS_OF, AS_OF, null, null, null, true);
        var flow = new PlannedCashflowRow(4L, 1L, null, null, null, null, 5L,
                "AUTO_TRANSFER", "P01-SAVE-DEC", LocalDate.parse("2026-12-05"),
                LocalDate.parse("2026-12-07"), null, null, 300000L, "SCHEDULED",
                "ESTIMATED", "MOCK", null, null, "OUT");
        var saving = mock(SavingsContractRow.class);
        when(saving.id()).thenReturn(5L);
        when(saving.paymentAccountId()).thenReturn(1L);
        var fund = new FundReservationRow(6L, 1L, 4L, key, "SAVING", reserved, reserved,
                "ACTIVE", (String) reservation.get("sourceType"), schema.writeJson(Map.of(
                "source", "SYNTHETIC_PROFILE", "snapshotId", "P01-20261125",
                "sourceIds", List.of(key), "matchedOccurrenceKey", "P01-SAVE-DEC",
                "scheduledNominalDate", "2026-12-05", "scheduledDate", "2026-12-07",
                "expectedProcessingDate", "2026-12-07", "actualBankOrCustomerConfirmation", false)), AS_OF);
        var snapshot = mock(FinancialSnapshot.class);
        when(snapshot.userId()).thenReturn(1L);
        when(snapshot.dataAsOf()).thenReturn(AS_OF);
        when(snapshot.bankAccounts()).thenReturn(List.of(bank));
        when(snapshot.bankTransactions()).thenReturn(List.of(salary));
        when(snapshot.financeSyncs()).thenReturn(List.of(sync));
        when(snapshot.plannedCashflows()).thenReturn(List.of(flow));
        when(snapshot.savingsContracts()).thenReturn(List.of(saving));
        when(snapshot.fundReservations()).thenReturn(List.of(fund));
        when(snapshot.currentAllocationItems()).thenReturn(List.of());
        when(snapshot.transactionMatches()).thenReturn(List.of());
        when(snapshot.allocationItemFundings()).thenReturn(linked
                ? List.of(new AllocationItemFundingRow(7L, 8L, 6L, null, reserved, 0L, 0L, AS_OF))
                : List.of());
        var refs = new V5References(1L, UUID.randomUUID(), 1L, AS_OF);
        refs.register("bank", 1L);
        refs.register("flow", 4L);
        refs.register("reservation", 6L);
        var scope = approved
                ? Optional.of(new V5ReservationProjection.SyntheticScope(1L, "P01-20261125", AS_OF))
                : Optional.<V5ReservationProjection.SyntheticScope>empty();
        return projection.project(snapshot, salary, refs, scope);
    }

    @Test
    void 승인된합성확보금은조건부로만인정한다() throws Exception {
        var result = project(0, 0, false, true);
        var row = result.existingFunds().getFirst();
        var expected = object(object(expected().get("reservations")).get("P01"));
        assertEquals("conditional", row.get("certainty"));
        assertEquals(amount(expected, "remainingAmount"), amount(row, "remaining_krw"));
        assertFalse(result.unresolved());
        assertEquals(1, result.recognizedByRef().size());
    }

    @Test
    void 잔액또는출금가능액이일원부족하면인정하지않는다() throws Exception {
        assertUnknown(project(-1, 0, false, true));
        assertUnknown(project(0, -1, false, true));
    }

    @Test
    void 이전계획에연결된확보금은인정하지않는다() throws Exception {
        assertUnknown(project(0, 0, true, true));
    }

    @Test
    void 서버승인없는합성자료는미확인으로남긴다() throws Exception {
        assertUnknown(project(0, 0, false, false));
    }

    private void assertUnknown(V5ReservationProjection.Result result) {
        assertTrue(result.unresolved());
        assertTrue(result.recognizedByRef().isEmpty());
        assertEquals("unknown", result.existingFunds().getFirst().get("certainty"));
        assertNull(result.existingFunds().getFirst().get("remaining_krw"));
    }
}
