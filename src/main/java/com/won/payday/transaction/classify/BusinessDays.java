package com.won.payday.transaction.classify;

import com.won.payday.payday.service.PayrollCalendar;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Optional;

/**
 * 자동 분류용 영업일 판정. 급여 달력(PayrollCalendar)의 공개 계산만 사용한다.
 * PayrollCalendar 원문은 시연 날짜 검증 스크립트가 해시로 고정하므로 수정하지 않는다.
 * 검증 범위(2026~2027) 밖은 영업일로 추정하지 않는다.
 */
final class BusinessDays {
    private BusinessDays() {}

    /** 주말·등록 공휴일이 아닌 날. 그날을 급여일로 지정했을 때 당겨지지 않으면 영업일이다. */
    static boolean isBusinessDay(LocalDate date) {
        return date != null && PayrollCalendar.expectedPayday(YearMonth.from(date), date.getDayOfMonth())
                .filter(date::equals).isPresent();
    }

    /** date 이전(step<0) 또는 이후(step>0)의 가장 가까운 영업일. 검증 범위를 벗어나면 비어 있다. */
    static Optional<LocalDate> adjacentBusinessDay(LocalDate date, int step) {
        if (date == null || step == 0) return Optional.empty();
        int dir = step > 0 ? 1 : -1;
        LocalDate day = date.plusDays(dir);
        while (covered(day)) {
            if (isBusinessDay(day)) return Optional.of(day);
            day = day.plusDays(dir);
        }
        return Optional.empty();
    }

    private static boolean covered(LocalDate date) {
        return date.getYear() == 2026 || date.getYear() == 2027;
    }
}
