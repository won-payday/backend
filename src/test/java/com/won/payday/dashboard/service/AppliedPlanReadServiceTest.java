package com.won.payday.dashboard.service;

import com.won.payday.account.domain.BankAccount;
import com.won.payday.account.domain.SavingsContract;
import com.won.payday.account.repository.*;
import com.won.payday.allocation.domain.AllocationItem;
import com.won.payday.allocation.domain.AllocationPlan;
import com.won.payday.allocation.repository.*;
import com.won.payday.allocation.service.AllocationPlanReference;
import com.won.payday.dashboard.dto.DashboardDtos.CalendarEntry;
import com.won.payday.dashboard.dto.DashboardDtos.Certainty;
import com.won.payday.dashboard.dto.DashboardDtos.Direction;
import com.won.payday.dashboard.dto.DashboardDtos.State;
import com.won.payday.execution.domain.AllocationExecution;
import com.won.payday.execution.repository.AllocationExecutionRepository;
import com.won.payday.expense.domain.PlannedCashflow;
import com.won.payday.expense.repository.PlannedCashflowRepository;
import com.won.payday.expense.service.SetupReferences;
import com.won.payday.global.domain.FinanceEnums.*;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.member.repository.PaydayUserRepository;
import com.won.payday.mydata.service.MockMydataService;
import com.won.payday.transaction.domain.BankTransaction;
import com.won.payday.transaction.repository.BankTransactionRepository;
import com.won.payday.transaction.service.TransactionClassificationPolicy.*;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AppliedPlanReadServiceTest {
    @Test
    @DisplayName("금융 조회 기준시각과 관계없이 실제 견적 만료 및 지난 실행일 차단")
    void quoteActualClockBoundary() {
        var issued = OffsetDateTime.parse("2026-12-06T09:00:00+09:00");
        var expires = issued.plusMinutes(5);
        var date = LocalDate.of(2026, 12, 6);
        assertTrue(AppliedPlanReadService.quoteCurrentlyValid(issued, expires, date, expires.minusNanos(1)));
        assertFalse(AppliedPlanReadService.quoteCurrentlyValid(issued, expires, date, expires));
        assertFalse(AppliedPlanReadService.quoteCurrentlyValid(issued, expires, date, issued.minusNanos(1)));
        assertFalse(AppliedPlanReadService.quoteCurrentlyValid(issued, expires, date.minusDays(1), issued));
    }

    @Test
    @DisplayName("부분 성공액만 미실행액에서 차감하고 캘린더의 원천 거래를 중복 합산하지 않는다")
    void partialSuccessAndVerifiedCalendar() {
        assertPartialSuccessAndVerifiedCalendar(100000L, 40000L, 60000L);
    }

    @Test
    @DisplayName("P01-EXEC 독립 검산의 계획 60만원·성공 40만원·잔여 20만원을 실제 조회 서비스에 대조한다")
    void independentPartialExecutionMatchesRemaining() throws Exception {
        var schema = new com.won.payday.ai.contract.V5JsonSchemaValidator();
        var source = schema.readObject(new org.springframework.core.io.ClassPathResource(
                "fixtures/verification/v1/case-inputs.json").getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        var expectations = schema.readObject(new org.springframework.core.io.ClassPathResource(
                "fixtures/verification/v1/expected-results.json").getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        var values = (Map<?, ?>) ((List<?>) source.get("cases")).stream().map(v -> (Map<?, ?>) v)
                .filter(v -> "P01-EXEC".equals(v.get("id"))).findFirst().orElseThrow().get("inputs");
        var expected = (Map<?, ?>) ((List<?>) expectations.get("cases")).stream().map(v -> (Map<?, ?>) v)
                .filter(v -> "P01-EXEC".equals(v.get("id"))).findFirst().orElseThrow().get("expected");
        assertPartialSuccessAndVerifiedCalendar(((Number) values.get("planned")).longValue(),
                ((Number) values.get("successful")).longValue(), ((Number) expected.get("remaining")).longValue());
    }

    private void assertPartialSuccessAndVerifiedCalendar(long planned, long successful, long remaining) {
        long owner = 7L;
        var items = mock(AllocationItemRepository.class);
        var executions = mock(AllocationExecutionRepository.class);
        var transactions = mock(BankTransactionRepository.class);
        var accounts = mock(BankAccountRepository.class);
        var savings = mock(SavingsContractRepository.class);
        var service = new AppliedPlanReadService(mock(PaydayUserRepository.class),
                mock(AllocationPlanRepository.class), items, executions, mock(AllocationApprovalRepository.class),
                transactions, accounts, mock(LoanRepository.class), savings, mock(SecuritiesAccountRepository.class),
                mock(PlannedCashflowRepository.class), mock(LoanRepaymentQuoteRepository.class),
                mock(MockMydataService.class), mock(org.springframework.jdbc.core.JdbcTemplate.class));
        var plan = mock(AllocationPlan.class);
        when(plan.getId()).thenReturn(1L);
        when(plan.getUserId()).thenReturn(owner);
        when(plan.getDepositTxnId()).thenReturn(2L);
        when(plan.getDepositAmount()).thenReturn(planned + 50000L);
        when(plan.getPrincipalAmount()).thenReturn(planned);
        when(plan.getPlanVersion()).thenReturn(1L);
        when(plan.getSelectedRole()).thenReturn("pudding");
        when(plan.getStatus()).thenReturn(PlanStatus.PARTIALLY_EXECUTED);

        var item = mock(AllocationItem.class);
        when(item.getId()).thenReturn(3L);
        when(item.getPlanId()).thenReturn(1L);
        when(item.getPlanVersion()).thenReturn(1L);
        when(item.getPlannedAmount()).thenReturn(planned);
        when(item.getExecutionTotalAmount()).thenReturn(planned);
        when(item.getPurpose()).thenReturn(AllocationPurpose.SAVING_DEPOSIT);
        when(item.getStatus()).thenReturn(ItemStatus.PARTIALLY_EXECUTED);
        when(item.getExecutionTiming()).thenReturn(ExecutionTiming.WAIT);
        when(item.getEffectStatus()).thenReturn(EffectStatus.ESTIMATED);
        when(item.getScheduledDate()).thenReturn(LocalDate.of(2026, 12, 24));
        when(item.getPaymentAccountId()).thenReturn(10L);
        when(item.getSavingsContractId()).thenReturn(11L);
        when(item.getLoanId()).thenReturn(null);
        when(item.getSecuritiesAccountId()).thenReturn(null);
        when(item.getPlannedCashflowId()).thenReturn(null);
        when(items.findOwnedByPlanIds(owner, List.of(1L))).thenReturn(List.of(item));
        var account = mock(BankAccount.class);
        when(account.getSourceAccountKey()).thenReturn("bank-owned");
        when(accounts.findOwnedById(10L, owner)).thenReturn(Optional.of(account));
        var saving = mock(SavingsContract.class);
        when(saving.getSourceAccountKey()).thenReturn("savings-owned");
        when(saving.getProductName()).thenReturn("적금");
        when(savings.findOwnedById(11L, owner)).thenReturn(Optional.of(saving));

        var receipt = mock(AllocationExecution.class);
        when(receipt.getId()).thenReturn(4L);
        when(receipt.getItemId()).thenReturn(3L);
        when(receipt.getPlanId()).thenReturn(1L);
        when(receipt.getPlanVersion()).thenReturn(1L);
        when(receipt.getRequestedAmount()).thenReturn(planned);
        when(receipt.getExecutedAmount()).thenReturn(successful);
        when(receipt.getStatus()).thenReturn(ExecutionStatus.PARTIALLY_EXECUTED);
        when(receipt.getExecutionKind()).thenReturn(ExecutionKind.MOCK_APPROVED);
        var executedAt = OffsetDateTime.parse("2026-12-21T12:00:00+09:00");
        when(receipt.getAcceptedAt()).thenReturn(executedAt);
        when(receipt.getExecutedAt()).thenReturn(executedAt);
        when(receipt.getMockResultKey()).thenReturn("result");
        when(receipt.getMockTransactionId()).thenReturn(12L);
        when(executions.findOwnedByPlanIds(owner, List.of(1L))).thenReturn(List.of(receipt));

        var txn = mock(BankTransaction.class);
        var postedDate = LocalDate.of(2026, 12, 21);
        when(txn.getId()).thenReturn(12L);
        when(txn.getAccountId()).thenReturn(10L);
        when(txn.getAmount()).thenReturn(successful);
        when(txn.getDirection()).thenReturn(TransactionDirection.OUT);
        when(txn.getDedupStatus()).thenReturn(DedupStatus.CONFIRMED);
        when(txn.getReversalOfId()).thenReturn(null);
        when(txn.getTransDate()).thenReturn(postedDate);
        when(transactions.findOwnedByIds(eq(owner), anyCollection())).thenReturn(List.of(txn));
        var decision = new Decision(new Ref(Source.BANK, 12L), 10L, postedDate, TransactionCategory.FIXED_SAVING,
                ClassificationStatus.CONFIRMED, false, 0L, -successful, -successful, false, false);
        var existing = new CalendarEntry(SetupReferences.ref(owner, "calendar-bank", 12L), postedDate,
                Direction.OUT, successful, "적금 출금", State.POSTED, Certainty.CONFIRMED);
        var month = YearMonth.of(2026, 12);
        var asOf = LocalDate.of(2026, 12, 22);

        var pending = service.pending(owner, List.of(plan));
        assertEquals(1, pending.size());
        assertEquals(remaining, pending.getFirst().remainingKrw());
        var additions = service.calendarEntries(owner, List.of(plan), month, asOf, List.of(txn),
                Map.of(12L, decision), List.of(), Set.of(), List.of(existing));
        assertEquals(1, additions.size());
        assertEquals(pending.getFirst().lineId(), additions.getFirst().entryId());
        assertEquals(remaining, additions.getFirst().amountKrw());
        assertEquals(State.ESTIMATED, additions.getFirst().state());
        var all = service.calendarEntries(owner, List.of(plan), month, asOf, List.of(txn),
                Map.of(12L, decision), List.of(), Set.of(), List.of());
        assertEquals(2, all.size());
        assertEquals(existing.entryId(), all.getFirst().entryId());
        assertEquals(successful, all.getFirst().amountKrw());
        assertEquals(State.POSTED, all.getFirst().state());

        var missing = assertThrows(BusinessException.class, () -> service.calendarEntries(owner, List.of(plan), month,
                asOf, List.of(txn), Map.of(), List.of(), Set.of(), List.of(existing)));
        assertEquals(ErrorCode.TEMPORARILY_UNAVAILABLE, missing.getErrorCode());
        var inconsistent = new CalendarEntry(existing.entryId(), postedDate, Direction.OUT, successful - 1L,
                "적금 출금", State.POSTED, Certainty.CONFIRMED);
        var mismatch = assertThrows(BusinessException.class, () -> service.calendarEntries(owner, List.of(plan), month,
                asOf, List.of(txn), Map.of(12L, decision), List.of(), Set.of(), List.of(inconsistent)));
        assertEquals(ErrorCode.TEMPORARILY_UNAVAILABLE, mismatch.getErrorCode());

        // 12월 성공 출금이 아직 원천 snapshot에 없더라도 관계없는 1월 조회는 막지 않는다.
        assertEquals(List.of(), service.calendarEntries(owner, List.of(plan), YearMonth.of(2027, 1),
                asOf, List.of(), Map.of(), List.of(), Set.of(), List.of()));

        // 취소 계획의 실행 투영은 제외하고 이미 존재하는 원천 이벤트는 그대로 보존한다.
        when(plan.getStatus()).thenReturn(PlanStatus.CANCELLED);
        assertEquals(List.of(), service.calendarEntries(owner, List.of(plan), month,
                asOf, List.of(), Map.of(), List.of(), Set.of(), List.of(existing)));
        when(plan.getStatus()).thenReturn(PlanStatus.PARTIALLY_EXECUTED);

        // 전월 출금은 이번 달 예정 잔여액의 산정에는 필요하지만 이번 달의 실제 거래로
        // 중복 표시하지 않는다. 원천 행은 존재하고 날짜/계좌/금액이 일치한다.
        when(txn.getTransDate()).thenReturn(LocalDate.of(2026, 11, 30));
        var carried = service.calendarEntries(owner, List.of(plan), month,
                asOf, List.of(), Map.of(), List.of(), Set.of(), List.of());
        assertEquals(1, carried.size());
        assertEquals(remaining, carried.getFirst().amountKrw());
        assertEquals(State.ESTIMATED, carried.getFirst().state());
    }

    @Test
    @DisplayName("당월 기관 일정에 연결된 전월 출금 금액 불일치는 캘린더에서 503, 홈에서 409로 처리한다")
    void priorMonthDebitMismatchForCurrentInstitutionSchedule() {
        long owner = 7L;
        var items = mock(AllocationItemRepository.class);
        var executions = mock(AllocationExecutionRepository.class);
        var transactions = mock(BankTransactionRepository.class);
        var service = new AppliedPlanReadService(mock(PaydayUserRepository.class),
                mock(AllocationPlanRepository.class), items, executions, mock(AllocationApprovalRepository.class),
                transactions, mock(BankAccountRepository.class), mock(LoanRepository.class),
                mock(SavingsContractRepository.class), mock(SecuritiesAccountRepository.class),
                mock(PlannedCashflowRepository.class), mock(LoanRepaymentQuoteRepository.class),
                mock(MockMydataService.class), mock(org.springframework.jdbc.core.JdbcTemplate.class));

        var plan = mock(AllocationPlan.class);
        when(plan.getId()).thenReturn(1L);
        when(plan.getUserId()).thenReturn(owner);
        when(plan.getDepositAmount()).thenReturn(150000L);
        when(plan.getPrincipalAmount()).thenReturn(100000L);
        when(plan.getPlanVersion()).thenReturn(1L);
        when(plan.getSelectedRole()).thenReturn("pudding");
        when(plan.getStatus()).thenReturn(PlanStatus.PARTIALLY_EXECUTED);

        var item = mock(AllocationItem.class);
        when(item.getId()).thenReturn(3L);
        when(item.getPlanId()).thenReturn(1L);
        when(item.getPlanVersion()).thenReturn(1L);
        when(item.getPlannedAmount()).thenReturn(100000L);
        when(item.getExecutionTotalAmount()).thenReturn(100000L);
        when(item.getPurpose()).thenReturn(AllocationPurpose.SAVING_DEPOSIT);
        when(item.getStatus()).thenReturn(ItemStatus.PARTIALLY_EXECUTED);
        when(item.getExecutionTiming()).thenReturn(ExecutionTiming.WAIT);
        when(item.getEffectStatus()).thenReturn(EffectStatus.ESTIMATED);
        when(item.getScheduledDate()).thenReturn(LocalDate.of(2026, 11, 30));
        when(item.getPaymentAccountId()).thenReturn(10L);
        when(item.getPlannedCashflowId()).thenReturn(13L);
        when(items.findOwnedByPlanIds(owner, List.of(1L))).thenReturn(List.of(item));

        // 항목 자체의 예정일은 전월이지만 연결된 기관 일정의 처리일은 조회 월이다.
        var flow = mock(PlannedCashflow.class);
        when(flow.getId()).thenReturn(13L);
        when(flow.getExpectedProcessingDate()).thenReturn(LocalDate.of(2026, 12, 24));

        var receipt = mock(AllocationExecution.class);
        when(receipt.getId()).thenReturn(4L);
        when(receipt.getItemId()).thenReturn(3L);
        when(receipt.getPlanId()).thenReturn(1L);
        when(receipt.getPlanVersion()).thenReturn(1L);
        when(receipt.getRequestedAmount()).thenReturn(100000L);
        when(receipt.getExecutedAmount()).thenReturn(40000L);
        when(receipt.getStatus()).thenReturn(ExecutionStatus.PARTIALLY_EXECUTED);
        when(receipt.getExecutionKind()).thenReturn(ExecutionKind.MOCK_APPROVED);
        var executedAt = OffsetDateTime.parse("2026-11-30T12:00:00+09:00");
        when(receipt.getAcceptedAt()).thenReturn(executedAt);
        when(receipt.getExecutedAt()).thenReturn(executedAt);
        when(receipt.getMockResultKey()).thenReturn("result");
        when(receipt.getMockTransactionId()).thenReturn(12L);
        when(executions.findOwnedByPlanIds(owner, List.of(1L))).thenReturn(List.of(receipt));

        var txn = mock(BankTransaction.class);
        when(txn.getId()).thenReturn(12L);
        when(txn.getAccountId()).thenReturn(10L);
        when(txn.getAmount()).thenReturn(39999L);
        when(txn.getDirection()).thenReturn(TransactionDirection.OUT);
        when(txn.getDedupStatus()).thenReturn(DedupStatus.CONFIRMED);
        when(txn.getReversalOfId()).thenReturn(null);
        when(txn.getTransDate()).thenReturn(LocalDate.of(2026, 11, 30));
        when(transactions.findOwnedByIds(eq(owner), anyCollection())).thenReturn(List.of(txn));

        var calendarError = assertThrows(BusinessException.class, () -> service.calendarEntries(owner,
                List.of(plan), YearMonth.of(2026, 12), LocalDate.of(2026, 12, 1),
                List.of(), Map.of(), List.of(flow), Set.of(), List.of()));
        assertEquals(ErrorCode.TEMPORARILY_UNAVAILABLE, calendarError.getErrorCode());
        var homeError = assertThrows(BusinessException.class, () -> service.pending(owner, List.of(plan)));
        assertEquals(ErrorCode.SYNC_CONFLICT, homeError.getErrorCode());
        assertEquals(List.of(), service.calendarEntries(owner, List.of(plan), YearMonth.of(2027, 1),
                LocalDate.of(2026, 12, 1), List.of(), Map.of(), List.of(flow), Set.of(), List.of()));
    }
}
