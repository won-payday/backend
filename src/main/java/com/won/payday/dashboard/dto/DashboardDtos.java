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
                       List<Action> pending, String currentSalaryId, OffsetDateTime asOf) {}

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
}
