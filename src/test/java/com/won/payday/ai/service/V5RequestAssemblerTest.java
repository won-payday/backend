package com.won.payday.ai.service;

import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.ai.contract.V5WireGuard;
import com.won.payday.ai.dto.FinancialSnapshot;
import com.won.payday.ai.dto.FinancialSnapshot.BankTransactionRow;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Objects;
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
    @DisplayName("고객 또는 스냅샷 불일치는 서버 내부 오류로 처리한다")
    void ownerOrSnapshotMismatchIsInternalError() {
        var data = mock(FinancialSnapshot.class);
        when(data.userId()).thenReturn(2L);
        when(data.dataAsOf()).thenReturn(at);
        assertThrows(IllegalStateException.class, () -> assembler.registerSources(scope, data, refs()));
        when(data.userId()).thenReturn(1L);
        when(data.dataAsOf()).thenReturn(at.minusMinutes(1));
        assertThrows(IllegalStateException.class, () -> assembler.registerSources(scope, data, refs()));
    }

    @Test
    @DisplayName("중복 원천과 세션 외부 근거는 서버 내부 오류로 처리한다")
    void duplicateSourceAndExternalEvidenceAreInternalErrors() throws Exception {
        var data = mock(FinancialSnapshot.class);
        when(data.userId()).thenReturn(1L);
        when(data.dataAsOf()).thenReturn(at);
        when(data.bankTransactions()).thenReturn(List.of(salary(), salary()));
        assertThrows(IllegalStateException.class, () -> assembler.registerSources(scope, data, refs()));
        assertThrows(IllegalStateException.class, () -> assembler.checked("common.analyze", scope,
                Map.of("evidence_ids", List.of("outside")), Set.of("inside")));
    }

    @Test
    @DisplayName("고객이 선택한 원금이 급여를 초과하면 입력 오류로 처리한다")
    void budgetExceedingSalaryIsInvalidInput() throws Exception {
        var data = mock(FinancialSnapshot.class);
        when(data.userId()).thenReturn(1L);
        when(data.dataAsOf()).thenReturn(at);
        var salary = salary();
        when(data.bankTransactions()).thenReturn(List.of(salary));
        var error = assertThrows(BusinessException.class, () -> assembler.analyze(scope, data, 2L,
                salary.amount() + 1L, Map.of(), refs(), null, List.of(), Optional.empty()));
        assertEquals(ErrorCode.INVALID_INPUT, error.getErrorCode());
    }

    private V5References refs() {
        return new V5References(1, scope.runId(), 1, at);
    }

    private BankTransactionRow salary() throws Exception {
        try (var in = getClass().getResourceAsStream("/fixtures/verification/v2.1/seed-read-expected.json")) {
            var fixture = new V5JsonSchemaValidator().readObject(
                    new String(Objects.requireNonNull(in).readAllBytes(), StandardCharsets.UTF_8));
            var inputs = (Map<?, ?>) fixture.get("p01ReservationInputs");
            var account = (Map<?, ?>) fixture.get("salaryAccount");
            return new BankTransactionRow(2L, 1L, 3L, "CONFIRMED", LocalDate.parse("2026-11-25"),
                    at, "IN", ((Number) inputs.get("salaryAmount")).longValue(),
                    ((Number) account.get("balance")).longValue(),
                    "SALARY", "CONFIRMED", false, true, null, null, null);
        }
    }
}
