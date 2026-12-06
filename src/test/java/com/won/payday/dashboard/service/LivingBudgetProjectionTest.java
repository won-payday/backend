package com.won.payday.dashboard.service;

import com.won.payday.account.domain.CardBill;
import com.won.payday.allocation.domain.AllocationItem;
import com.won.payday.allocation.domain.AllocationPlan;
import com.won.payday.expense.domain.ExpenseSchedule;
import com.won.payday.expense.domain.PlannedCashflow;
import com.won.payday.global.domain.FinanceEnums.*;
import com.won.payday.transaction.domain.BankTransaction;
import com.won.payday.transaction.domain.TransactionMatch;
import com.won.payday.transaction.service.TransactionClassificationPolicy.*;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LivingBudgetProjectionTest {
    private static final LocalDate FIRST = LocalDate.of(2026, 11, 25);
    private static final OffsetDateTime CUTOFF = OffsetDateTime.parse("2026-11-25T12:00:00+09:00");
    private static final OffsetDateTime NOW = CUTOFF.plusDays(5);
    private static final long ACCOUNT = 10L;

    private final AllocationPlan plan = mock(AllocationPlan.class);
    private final AllocationItem living = mock(AllocationItem.class);
    private final AllocationItem extra = mock(AllocationItem.class);
    private final ExpenseSchedule rent = mock(ExpenseSchedule.class);
    private final PlannedCashflow rentFlow = mock(PlannedCashflow.class);
    private final CardBill bill = mock(CardBill.class);
    private final PlannedCashflow cardFlow = mock(PlannedCashflow.class);
    private final BankTransaction rentDebit = debit(11L, 150L, NOW.minusDays(1));
    private final BankTransaction cardDebit = debit(12L, 50L, NOW.minusDays(1));
    private final BankTransaction variableDebit = debit(13L, 100L, NOW.minusDays(2));
    private final TransactionMatch rentMatch = link(11L, 150L, TransactionMatchType.SCHEDULE_PAYMENT);
    private final TransactionMatch cardMatch = link(12L, 50L, TransactionMatchType.CARD_SETTLEMENT);

    LivingBudgetProjectionTest() {
        when(plan.getStatus()).thenReturn(PlanStatus.READY_FOR_CONFIRMATION);
        when(plan.getAppliedSourceAsOf()).thenReturn(CUTOFF);
        when(plan.getThisPayday()).thenReturn(FIRST);
        when(plan.getNextPayday()).thenReturn(FIRST.plusMonths(1));
        when(plan.getPlanVersion()).thenReturn(1L);
        when(living.getPlanVersion()).thenReturn(1L);
        when(living.getPurpose()).thenReturn(AllocationPurpose.LIVING_RESERVE);
        when(living.getPaymentAccountId()).thenReturn(ACCOUNT);
        when(living.getPlannedAmount()).thenReturn(1000L);
        when(living.getExecutionTiming()).thenReturn(ExecutionTiming.KEEP);
        when(living.getStatus()).thenReturn(ItemStatus.PENDING);
        when(extra.getPlanVersion()).thenReturn(1L);
        when(extra.getPurpose()).thenReturn(AllocationPurpose.EXTRA_CASH_RESERVE);
        when(extra.getPlannedAmount()).thenReturn(999L);
        when(rent.getId()).thenReturn(21L);
        when(rent.getActive()).thenReturn(true);
        when(rent.getPurpose()).thenReturn(ExpensePurpose.LIVING);
        when(rent.getPaymentMethod()).thenReturn(PaymentMethod.BANK);
        when(rent.getPaymentCardId()).thenReturn(null);
        when(rent.getOriginCashflowId()).thenReturn(null);
        when(rent.getPaymentAccountId()).thenReturn(ACCOUNT);
        when(rent.getScheduleType()).thenReturn(ExpenseScheduleType.ONE_TIME);
        when(rent.getExpenseDate()).thenReturn(FIRST.plusDays(10));
        configureFlow(rentFlow, 31L, 600L, CashflowSourceKind.EXPENSE);
        when(rentFlow.getExpenseScheduleId()).thenReturn(21L);
        when(rentMatch.getPlannedCashflowId()).thenReturn(31L);
        when(rentFlow.getMatchedTransactionId()).thenReturn(11L);
        configureFlow(cardFlow, 32L, 200L, CashflowSourceKind.CARD);
        when(cardFlow.getCardBillId()).thenReturn(41L);
        when(cardFlow.getMatchedTransactionId()).thenReturn(12L);
        when(cardMatch.getCardBillId()).thenReturn(41L);
        when(bill.getId()).thenReturn(41L);
        when(bill.getAsOf()).thenReturn(NOW);
        when(bill.getSettlementAccountId()).thenReturn(ACCOUNT);
        when(bill.getPaymentDueDate()).thenReturn(FIRST.plusDays(10));
        when(bill.getStatus()).thenReturn(CardBillStatus.PARTIALLY_PAID);
        when(bill.getConfirmedAmount()).thenReturn(200L);
        when(bill.getPaidAmount()).thenReturn(50L);
        when(bill.getUnpaidAmount()).thenReturn(150L);
        when(bill.getUnpaidInConfirmedAmount()).thenReturn(true);
    }

    @Test
    void partialRentAndCardPaymentsAreCountedOnce() {
        // 합성 독립 산술: 원금 내 생활비 1000, 예정 잔여 450+150, 사용 150+50+100, 자유 잔여 100.
        assertEquals(new LivingBudgetProjection.Amounts(600L, 100L, 300L), project());
    }

    @Test
    void missingOrAmbiguousProofIsNotZero() {
        when(rentMatch.getMatchStatus()).thenReturn(TransactionMatchStatus.CANDIDATE);
        assertEquals(LivingBudgetProjection.Amounts.unknown(), project());
    }

    @Test
    void dateOnlyDebitOnApplicationDayIsUnknown() {
        when(variableDebit.getTransAt()).thenReturn(null);
        when(variableDebit.getTransDate()).thenReturn(FIRST);
        assertEquals(LivingBudgetProjection.Amounts.unknown(), project());
    }

    @Test
    void preApplicationDebitDoesNotConsumeAppliedBudget() {
        when(variableDebit.getTransAt()).thenReturn(CUTOFF.minusHours(1));
        when(variableDebit.getTransDate()).thenReturn(FIRST);
        assertEquals(new LivingBudgetProjection.Amounts(600L, 200L, 200L), project());
    }

    @Test
    void oldPlanAndBudgetShortfallRemainUnknown() {
        when(living.getPlannedAmount()).thenReturn(800L);
        assertEquals(LivingBudgetProjection.Amounts.unknown(), project());
        when(plan.getAppliedSourceAsOf()).thenReturn(null);
        assertEquals(LivingBudgetProjection.Amounts.unknown(), project());
    }

    @Test
    void reversedPaymentIsNotVerifiedPartialSettlement() {
        var reversal = debit(14L, 150L, NOW);
        when(reversal.getDirection()).thenReturn(TransactionDirection.IN);
        when(reversal.getReversalOfId()).thenReturn(11L);
        var payments = new VerifiedPlannedPayments(List.of(rentDebit, cardDebit, variableDebit, reversal),
                decisions(), List.of(bill), List.of(rentFlow, cardFlow), List.of(rentMatch, cardMatch), NOW);
        assertNull(payments.remaining(rentFlow));
        assertEquals(150L, payments.remaining(cardFlow));
    }

    @Test
    void cardProcessingDateDefinesCycleForBothReservedAndSpent() {
        when(bill.getPaymentDueDate()).thenReturn(FIRST.minusDays(1));
        when(cardFlow.getExpectedProcessingDate()).thenReturn(FIRST);
        assertEquals(new LivingBudgetProjection.Amounts(600L, 100L, 300L), project());
    }

    @Test
    void verifiedPaidCardOnOtherAccountDoesNotBlockLiving() {
        when(bill.getSettlementAccountId()).thenReturn(20L);
        when(cardFlow.getPaymentAccountId()).thenReturn(20L);
        when(cardDebit.getAccountId()).thenReturn(20L);
        when(cardFlow.getAmount()).thenReturn(50L);
        when(cardFlow.getStatus()).thenReturn(PlannedCashflowStatus.PAID);
        when(bill.getConfirmedAmount()).thenReturn(50L);
        when(bill.getUnpaidAmount()).thenReturn(0L);
        when(bill.getStatus()).thenReturn(CardBillStatus.PAID);
        assertEquals(new LivingBudgetProjection.Amounts(450L, 300L, 250L), project());
        when(cardMatch.getMatchStatus()).thenReturn(TransactionMatchStatus.CANDIDATE);
        assertEquals(LivingBudgetProjection.Amounts.unknown(), project());
    }

    @Test
    void nonLivingDebitCannotReduceLivingObligation() {
        var changed = new java.util.HashMap<>(decisions());
        changed.put(11L, decision(11L, 150L, TransactionCategory.FIXED_SAVING, false));
        assertEquals(LivingBudgetProjection.Amounts.unknown(), project(changed, List.of(rentMatch, cardMatch)));
    }

    @Test
    void unrelatedCrossKindLinksAreRejectedButExactCardAliasCountsOnce() {
        var extraMatch = link(12L, 50L, TransactionMatchType.SCHEDULE_PAYMENT);
        when(extraMatch.getPlannedCashflowId()).thenReturn(31L);
        assertEquals(LivingBudgetProjection.Amounts.unknown(), project(decisions(), List.of(rentMatch, cardMatch, extraMatch)));
        when(extraMatch.getPlannedCashflowId()).thenReturn(32L);
        assertEquals(new LivingBudgetProjection.Amounts(600L, 100L, 300L),
                project(decisions(), List.of(rentMatch, cardMatch, extraMatch)));
    }

    @Test
    void forecastIsFreeBudgetButCustomerInputIsNot() {
        var forecast = mock(ExpenseSchedule.class);
        var flow = mock(PlannedCashflow.class);
        when(forecast.getId()).thenReturn(22L);
        when(forecast.getActive()).thenReturn(true);
        when(forecast.getPurpose()).thenReturn(ExpensePurpose.LIVING);
        when(forecast.getPaymentMethod()).thenReturn(PaymentMethod.BANK);
        when(forecast.getPaymentAccountId()).thenReturn(ACCOUNT);
        when(forecast.getPaymentCardId()).thenReturn(null);
        when(forecast.getOriginCashflowId()).thenReturn(null);
        when(forecast.getScheduleType()).thenReturn(ExpenseScheduleType.ONE_TIME);
        when(forecast.getExpenseDate()).thenReturn(FIRST.plusDays(10));
        when(forecast.getName()).thenReturn("변동 생활비 예상");
        when(forecast.getAmount()).thenReturn(200L);
        when(forecast.getSourceType()).thenReturn(ExpenseSourceType.MOCK);
        when(forecast.getConfirmationStatus()).thenReturn(ExpenseConfirmationStatus.ESTIMATED);
        configureFlow(flow, 33L, 200L, CashflowSourceKind.EXPENSE);
        when(flow.getExpenseScheduleId()).thenReturn(22L);
        when(flow.getSourceType()).thenReturn(PlannedCashflowSourceType.MOCK);
        when(flow.getStatus()).thenReturn(PlannedCashflowStatus.SCHEDULED);
        when(flow.getCertainty()).thenReturn(Certainty.ESTIMATED);
        when(living.getPlannedAmount()).thenReturn(1200L);
        var bank = List.of(rentDebit, cardDebit, variableDebit);
        var decisions = decisions();
        var flows = List.of(rentFlow, cardFlow, flow);
        var payments = new VerifiedPlannedPayments(bank, decisions, List.of(bill), flows, List.of(rentMatch, cardMatch), NOW);
        assertEquals(new LivingBudgetProjection.Amounts(600L, 300L, 300L),
                LivingBudgetProjection.project(plan, List.of(living, extra), NOW, Set.of(ACCOUNT), bank, decisions,
                        Map.of(), List.of(rent, forecast), flows, List.of(bill), payments));
        when(forecast.getSourceType()).thenReturn(ExpenseSourceType.USER_INPUT);
        assertEquals(new LivingBudgetProjection.Amounts(800L, 100L, 300L),
                LivingBudgetProjection.project(plan, List.of(living, extra), NOW, Set.of(ACCOUNT), bank, decisions,
                        Map.of(), List.of(rent, forecast), flows, List.of(bill), payments));
    }

    private LivingBudgetProjection.Amounts project() {
        return project(decisions(), List.of(rentMatch, cardMatch));
    }

    private LivingBudgetProjection.Amounts project(Map<Long, Decision> decisions, List<TransactionMatch> matches) {
        var bank = List.of(rentDebit, cardDebit, variableDebit);
        var payments = new VerifiedPlannedPayments(bank, decisions, List.of(bill), List.of(rentFlow, cardFlow), matches, NOW);
        return LivingBudgetProjection.project(plan, List.of(living, extra), NOW, Set.of(ACCOUNT), bank, decisions,
                Map.of(), List.of(rent), List.of(rentFlow, cardFlow), List.of(bill), payments);
    }

    private Map<Long, Decision> decisions() {
        return Map.of(11L, decision(11L, 150L, TransactionCategory.FIXED_LIVING, true),
                12L, decision(12L, 50L, TransactionCategory.TRANSFER_DUPLICATE, false),
                13L, decision(13L, 100L, TransactionCategory.VARIABLE_INCLUDED, true));
    }

    private static Decision decision(long id, long amount, TransactionCategory category, boolean consumption) {
        return new Decision(new Ref(Source.BANK, id), ACCOUNT, FIRST.plusDays(2), category,
                ClassificationStatus.CONFIRMED, consumption, consumption ? amount : 0L, -amount, -amount, false, false);
    }

    private static BankTransaction debit(long id, long amount, OffsetDateTime at) {
        var t = mock(BankTransaction.class);
        when(t.getId()).thenReturn(id);
        when(t.getAccountId()).thenReturn(ACCOUNT);
        when(t.getAmount()).thenReturn(amount);
        when(t.getDirection()).thenReturn(TransactionDirection.OUT);
        when(t.getDedupStatus()).thenReturn(DedupStatus.CONFIRMED);
        when(t.getReversalOfId()).thenReturn(null);
        when(t.getTransAt()).thenReturn(at);
        when(t.getTransDate()).thenReturn(at.toLocalDate());
        return t;
    }

    private static TransactionMatch link(long id, long amount, TransactionMatchType type) {
        var m = mock(TransactionMatch.class);
        when(m.getBankTransactionId()).thenReturn(id);
        when(m.getMatchedAmount()).thenReturn(amount);
        when(m.getMatchType()).thenReturn(type);
        when(m.getMatchStatus()).thenReturn(TransactionMatchStatus.CONFIRMED);
        when(m.getPlannedCashflowId()).thenReturn(null);
        when(m.getCardBillId()).thenReturn(null);
        return m;
    }

    private static void configureFlow(PlannedCashflow f, long id, long amount, CashflowSourceKind kind) {
        when(f.getId()).thenReturn(id);
        when(f.getPaymentAccountId()).thenReturn(ACCOUNT);
        when(f.getAmount()).thenReturn(amount);
        when(f.getSourceKind()).thenReturn(kind);
        when(f.getCardBillId()).thenReturn(null);
        when(f.getExpenseScheduleId()).thenReturn(null);
        // Mockito returns zero for unstubbed boxed numeric getters; absent foreign keys are null in the DB.
        when(f.getMatchedTransactionId()).thenReturn(null);
        when(f.getAutoTransferId()).thenReturn(null);
        when(f.getLoanScheduleId()).thenReturn(null);
        when(f.getSavingsContractId()).thenReturn(null);
        when(f.getDirection()).thenReturn(PlannedCashflowDirection.OUT);
        when(f.getScheduledDate()).thenReturn(FIRST.plusDays(10));
        when(f.getExpectedProcessingDate()).thenReturn(FIRST.plusDays(10));
        when(f.getStatus()).thenReturn(PlannedCashflowStatus.PARTIALLY_PAID);
        when(f.getCertainty()).thenReturn(Certainty.CONFIRMED);
    }
}
