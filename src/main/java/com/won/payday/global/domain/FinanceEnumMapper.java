package com.won.payday.global.domain;

import java.util.Objects;
import static com.won.payday.global.domain.FinanceEnums.*;

/** Explicit DB to REST/AI boundary adapters. Never silently confirm incomplete data. */
public final class FinanceEnumMapper {
    private FinanceEnumMapper() {}
    public enum AiAgentType { CASHFLOW, LOAN, SAVING_INVESTMENT, SUPERVISOR }
    public enum RestExpenseSource { CUSTOMER, DETECTED, MOCK }
    public enum RestExpenseConfirmation { CONFIRMED, NEEDS_CONFIRMATION, UNKNOWN }
    public enum RestCalendarStatus { PLANNED, COMPLETED, FAILED, DEFERRED, UNKNOWN }
    public record CalendarProjection(RestCalendarStatus status, PlannedCashflowStatus domainStatus) {}

    public static AiAgentType toAiAgent(AgentType value) {
        return switch (Objects.requireNonNull(value)) {
            case CASHFLOW -> AiAgentType.CASHFLOW;
            case DEBT -> AiAgentType.LOAN;
            case SAVING_INVESTMENT -> AiAgentType.SAVING_INVESTMENT;
            case SUPERVISOR -> AiAgentType.SUPERVISOR;
            default -> throw new IllegalArgumentException("Unsupported MVP specialist: " + value);
        };
    }
    public static AgentType fromAiAgent(AiAgentType value) {
        return switch (Objects.requireNonNull(value)) {
            case CASHFLOW -> AgentType.CASHFLOW;
            case LOAN -> AgentType.DEBT;
            case SAVING_INVESTMENT -> AgentType.SAVING_INVESTMENT;
            case SUPERVISOR -> AgentType.SUPERVISOR;
        };
    }
    public static RestExpenseSource toRestExpenseSource(ExpenseSourceType value) {
        return switch (Objects.requireNonNull(value)) {
            case USER_INPUT -> RestExpenseSource.CUSTOMER;
            case HISTORY_INFERRED -> RestExpenseSource.DETECTED;
            case MOCK -> RestExpenseSource.MOCK;
        };
    }
    public static ExpenseSourceType fromRestExpenseSource(RestExpenseSource value) {
        return switch (Objects.requireNonNull(value)) {
            case CUSTOMER -> ExpenseSourceType.USER_INPUT;
            case DETECTED -> ExpenseSourceType.HISTORY_INFERRED;
            case MOCK -> ExpenseSourceType.MOCK;
        };
    }
    public static RestExpenseConfirmation toRestExpenseConfirmation(ExpenseConfirmationStatus value, boolean needsConfirmation) {
        return switch (Objects.requireNonNull(value)) {
            case CONFIRMED -> RestExpenseConfirmation.CONFIRMED;
            case ESTIMATED -> needsConfirmation ? RestExpenseConfirmation.NEEDS_CONFIRMATION : RestExpenseConfirmation.UNKNOWN;
            case UNKNOWN -> RestExpenseConfirmation.UNKNOWN;
        };
    }
    public static CalendarProjection toRestCalendar(PlannedCashflowStatus value, boolean explicitlyDeferred) {
        Objects.requireNonNull(value);
        var status = switch (value) {
            case SCHEDULED -> explicitlyDeferred ? RestCalendarStatus.DEFERRED : RestCalendarStatus.PLANNED;
            case PAID -> RestCalendarStatus.COMPLETED;
            case FAILED -> RestCalendarStatus.FAILED;
            case PARTIALLY_PAID, CANCELLED, UNKNOWN -> RestCalendarStatus.UNKNOWN;
        };
        return new CalendarProjection(status, value);
    }
    public static AccumulationType fromFssAccumulation(String rawCode) {
        if (rawCode == null) return AccumulationType.UNKNOWN;
        return switch (rawCode) {
            case "S" -> AccumulationType.FIXED;
            case "F" -> AccumulationType.FLEXIBLE;
            default -> AccumulationType.UNKNOWN;
        };
    }
}
