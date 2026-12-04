package com.won.payday.dashboard.service;

import com.won.payday.dashboard.dto.DashboardDtos.Calendar;
import com.won.payday.dashboard.dto.DashboardDtos.CalendarDay;
import com.won.payday.dashboard.dto.DashboardDtos.CalendarEntry;
import com.won.payday.dashboard.dto.DashboardDtos.Direction;
import com.won.payday.dashboard.dto.DashboardDtos.Marker;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** 월간 평탄 목록과 날짜별 그룹은 반드시 동일한 원천 항목을 사용한다. */
final class CalendarProjection {
    private CalendarProjection() {}

    static YearMonth month(String input) {
        if (input == null || !input.matches("[0-9]{4}-(0[1-9]|1[0-2])") || input.startsWith("0000"))
            throw new BusinessException(ErrorCode.INVALID_MONTH);
        try {
            return YearMonth.parse(input);
        } catch (DateTimeParseException e) {
            throw new BusinessException(ErrorCode.INVALID_MONTH);
        }
    }

    static Calendar project(YearMonth month, List<CalendarEntry> candidates) {
        var entries = candidates.stream()
                .filter(e -> YearMonth.from(e.date()).equals(month))
                .sorted(Comparator.comparing(CalendarEntry::date)
                    .thenComparing(e -> e.direction() == Direction.IN ? 0 : 1)
                    .thenComparing(CalendarEntry::entryId))
                .toList();
        var ids = new HashSet<String>();
        if (entries.stream().anyMatch(e -> !ids.add(e.entryId())))
            throw new BusinessException(ErrorCode.SYNC_CONFLICT);
        var grouped = entries.stream().collect(Collectors.groupingBy(CalendarEntry::date,
                TreeMap<LocalDate, List<CalendarEntry>>::new, Collectors.toList()));
        var days = grouped.entrySet().stream()
                .map(e -> new CalendarDay(e.getKey(),
                        e.getValue().stream().anyMatch(x -> x.direction() == Direction.IN) ? Marker.IN : Marker.OUT,
                        List.copyOf(e.getValue()))).toList();
        return new Calendar(month.toString(), entries, days);
    }
}
