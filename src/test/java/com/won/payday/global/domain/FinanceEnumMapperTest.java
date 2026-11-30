package com.won.payday.global.domain;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.won.payday.global.domain.FinanceEnums.*;
import static com.won.payday.global.domain.FinanceEnumMapper.*;

class FinanceEnumMapperTest {
    @Test void roleRoundTrip() {
        assertEquals(AiAgentType.LOAN, toAiAgent(AgentType.DEBT));
        assertEquals(AgentType.DEBT, fromAiAgent(AiAgentType.LOAN));
        assertThrows(IllegalArgumentException.class, () -> toAiAgent(AgentType.SINGLE));
    }
    @Test void partialAndCancelledAreNotComplete() {
        for (var state : new PlannedCashflowStatus[]{PlannedCashflowStatus.PARTIALLY_PAID, PlannedCashflowStatus.CANCELLED}) {
            var view = toRestCalendar(state, false);
            assertEquals(RestCalendarStatus.UNKNOWN, view.status());
            assertEquals(state, view.domainStatus());
        }
        assertEquals(RestCalendarStatus.COMPLETED, toRestCalendar(PlannedCashflowStatus.PAID, false).status());
    }
    @Test void providerCodesAndSources() {
        assertEquals(AccumulationType.FIXED, fromFssAccumulation("S"));
        assertEquals(AccumulationType.FLEXIBLE, fromFssAccumulation("F"));
        assertEquals(AccumulationType.UNKNOWN, fromFssAccumulation(null));
        for (var value : ExpenseSourceType.values()) assertEquals(value, fromRestExpenseSource(toRestExpenseSource(value)));
        assertEquals(RestExpenseConfirmation.NEEDS_CONFIRMATION, toRestExpenseConfirmation(ExpenseConfirmationStatus.ESTIMATED, true));
        assertEquals(RestExpenseConfirmation.UNKNOWN, toRestExpenseConfirmation(ExpenseConfirmationStatus.ESTIMATED, false));
    }
}
