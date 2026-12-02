package com.won.payday.ai.service;

import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.ai.contract.V5WireGuard;
import com.won.payday.ai.dto.FinancialSnapshot;
import com.won.payday.ai.dto.FinancialSnapshot.BankTransactionRow;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class V5RequestAssemblerTest {
    private final OffsetDateTime at = OffsetDateTime.parse("2026-11-25T12:00:00+09:00");
    private final V5RequestAssembler.Scope scope = new V5RequestAssembler.Scope(1, UUID.randomUUID(), 1, at);
    private final V5RequestAssembler assembler = new V5RequestAssembler(new V5JsonSchemaValidator(),
            mock(V5WireGuard.class), mock(V5InputProjection.class), mock(V5ReservationProjection.class));

    @Test
    void 고객또는스냅샷불일치는내부오류다() {
        var data = mock(FinancialSnapshot.class);
        when(data.userId()).thenReturn(2L);
        when(data.dataAsOf()).thenReturn(at);
        assertThrows(IllegalStateException.class, () -> assembler.registerSources(scope, data, refs()));
        when(data.userId()).thenReturn(1L);
        when(data.dataAsOf()).thenReturn(at.minusMinutes(1));
        assertThrows(IllegalStateException.class, () -> assembler.registerSources(scope, data, refs()));
    }

    @Test
    void 중복원천과외부근거는내부오류다() {
        var data = mock(FinancialSnapshot.class);
        when(data.userId()).thenReturn(1L);
        when(data.dataAsOf()).thenReturn(at);
        when(data.bankTransactions()).thenReturn(List.of(salary(), salary()));
        assertThrows(IllegalStateException.class, () -> assembler.registerSources(scope, data, refs()));
        assertThrows(IllegalStateException.class, () -> assembler.checked("common.analyze", scope,
                Map.of("evidence_ids", List.of("outside")), Set.of("inside")));
    }

    @Test
    void 고객이선택한원금이급여를초과하면입력오류다() {
        var data = mock(FinancialSnapshot.class);
        when(data.userId()).thenReturn(1L);
        when(data.dataAsOf()).thenReturn(at);
        when(data.bankTransactions()).thenReturn(List.of(salary()));
        var error = assertThrows(BusinessException.class, () -> assembler.analyze(scope, data, 2L,
                3200001L, Map.of(), refs(), null, List.of(), Optional.empty()));
        assertEquals(ErrorCode.INVALID_INPUT, error.getErrorCode());
    }

    private V5References refs() {
        return new V5References(1, scope.runId(), 1, at);
    }

    private BankTransactionRow salary() {
        return new BankTransactionRow(2L, 1L, 3L, "CONFIRMED", LocalDate.parse("2026-11-25"),
                at, "IN", 3200000L, 3450000L, "SALARY", "CONFIRMED", false, true, null, null, null);
    }
}
