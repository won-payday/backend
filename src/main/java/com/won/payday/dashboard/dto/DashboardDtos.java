package com.won.payday.dashboard.dto;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/** REST 조회 전용 응답. 내부 PK, 분석 세션, 원문 거래/계좌 정보는 반환하지 않는다. */
public final class DashboardDtos {
    private DashboardDtos() {}

    public record Action(String lineId, String planId, String label, LocalDate dueDate,
                         long amountKrw, long remainingKrw, String status) {}
    public record Home(boolean hasPlan, Long reservedKrw, Long remainingLivingKrw, Long spentKrw,
                       List<Action> pending, String currentSalaryId, String availableSalaryId, OffsetDateTime asOf) {}

    public enum Direction { IN, OUT }
    public enum State { SCHEDULED, POSTED, ESTIMATED }
    public enum Certainty { CONFIRMED, ESTIMATED, CONDITIONAL, UNKNOWN }
    public enum Marker { IN, OUT, NONE }

    public record CalendarEntry(String entryId, LocalDate date, Direction direction, Long amountKrw,
                                String label, State state, Certainty certainty) {}
    public record CalendarDay(LocalDate date, Marker marker, List<CalendarEntry> entries) {}
    public record Calendar(String month, List<CalendarEntry> entries, List<CalendarDay> days) {}

    public record HistoryRow(String planId, String salaryId, String selectedRole, long principalKrw,
                             long actualExecutedKrw, String status, LocalDate salaryDate) {}
    public record History(List<HistoryRow> items, String nextCursor) {}

    public record Plan(String planId, String salaryId, long principalKrw, long unallocatedKrw,
                       long version, String status, String approvalId) {}
    public record Line(String lineId, String category, String purpose, String targetAccountRef,
                       String targetLabel, String targetRef, long amountKrw, long existingFundingKrw,
                       Long executionTotalKrw, LocalDate executionDate, LocalDate deadline,
                       String timing, String quoteRef, List<String> conditions, List<Object> effects,
                       Certainty certainty) {}
    public record Receipt(String executionId, String lineId, String status, long requestedKrw,
                          Long executedKrw, Long remainingKrw, OffsetDateTime asOf, String reason,
                          boolean investmentFollowupAvailable) {}
    public record QuoteView(String quoteRef, long principalKrw, Long feeKrw, Long settlementInterestKrw,
                            Long otherCostKrw, Long totalDebitKrw, LocalDate executionDate,
                            OffsetDateTime validUntil, String source, Certainty certainty) {}
    public record ApprovalQuote(String lineId, QuoteView quote) {}
    public record Detail(Plan plan, List<Line> latest, String selectedRole, List<Receipt> executions,
                         List<ApprovalQuote> approvalQuotes) {}
}
