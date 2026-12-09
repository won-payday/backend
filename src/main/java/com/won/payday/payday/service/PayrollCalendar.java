package com.won.payday.payday.service;

import com.won.payday.global.domain.FinanceEnums.PaydayShiftRule;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 급여 예정일 전용 MVP 달력. 기관별 납부/만기 일정에는 적용하지 않는다.
 * 출처 및 갱신 절차: docs/api/PAYROLL_IMPLEMENTATION.md.
 * 검증된 2026~2027년 이외 날짜는 영업일로 추정하지 않는다.
 */
public final class PayrollCalendar {
    private PayrollCalendar() {}

    public static final PaydayShiftRule RULE = PaydayShiftRule.PREVIOUS_BUSINESS_DAY;
    public static final String POLICY_VERSION = "kr-payroll-2026-2027-v1";

    private static final Set<LocalDate> HOLIDAYS = Arrays.stream(("""
            2026-01-01 2026-02-16 2026-02-17 2026-02-18 2026-03-01 2026-03-02
            2026-05-01 2026-05-05 2026-05-24 2026-05-25 2026-06-03 2026-06-06
            2026-07-17 2026-08-15 2026-08-17 2026-09-24 2026-09-25 2026-09-26
            2026-10-03 2026-10-05 2026-10-09 2026-12-25
            2027-01-01 2027-02-06 2027-02-07 2027-02-08 2027-02-09 2027-03-01
            2027-05-01 2027-05-03 2027-05-05 2027-05-13 2027-06-06 2027-07-17
            2027-07-19 2027-08-15 2027-08-16 2027-09-14 2027-09-15 2027-09-16
            2027-10-03 2027-10-04 2027-10-09 2027-10-11 2027-12-25 2027-12-27
            """).strip().split("\\s+")).map(LocalDate::parse).collect(Collectors.toUnmodifiableSet());

    private static boolean covered(LocalDate date) {
        return date.getYear() == 2026 || date.getYear() == 2027;
    }

    private static boolean valid(Integer registered) {
        return registered != null && registered >= 1 && registered <= 31;
    }

    private static LocalDate nominal(YearMonth month, int registered) {
        return month.atDay(Math.min(registered, month.lengthOfMonth()));
    }

    /** 지정일이 없는 월은 말일로 보정한 뒤, 연속 휴일을 모두 건너뛴다. */
    public static Optional<LocalDate> expectedPayday(YearMonth month, Integer registered) {
        if (month == null || !valid(registered)) return Optional.empty();
        LocalDate day = nominal(month, registered);
        while (covered(day)) {
            if (isBusinessDay(day)) return Optional.of(day);
            day = day.minusDays(1);
        }
        return Optional.empty();
    }

    /** 주말·등록 공휴일이 아닌 날. 검증 범위(2026~2027) 밖은 영업일로 추정하지 않아 false다. */
    public static boolean isBusinessDay(LocalDate date) {
        return date != null && covered(date)
                && date.getDayOfWeek() != DayOfWeek.SATURDAY && date.getDayOfWeek() != DayOfWeek.SUNDAY
                && !HOLIDAYS.contains(date);
    }

    /** date 이전(step<0) 또는 이후(step>0)의 가장 가까운 영업일. 검증 범위를 벗어나면 비어 있다. */
    public static Optional<LocalDate> adjacentBusinessDay(LocalDate date, int step) {
        if (date == null || step == 0) return Optional.empty();
        int dir = step > 0 ? 1 : -1;
        LocalDate day = date.plusDays(dir);
        while (covered(day)) {
            if (isBusinessDay(day)) return Optional.of(day);
            day = day.plusDays(dir);
        }
        return Optional.empty();
    }

    /**
     * 기존 CALENDAR_DAY 행은 원래 날짜 검산용으로 읽을 수 있다.
     * 신규 설정은 RULE만 저장한다. 실제 원천 확인은 호출부에서 별도로 수행한다.
     * 검증된 실제 입금이 보정 전 지정일에 발생한 경우에도 그 거래의 실제 일자를 보존한다.
     */
    public static boolean matchesPayday(LocalDate actual, Integer registered, PaydayShiftRule rule) {
        if (actual == null || !valid(registered)) return false;
        YearMonth month = YearMonth.from(actual);
        if (rule == PaydayShiftRule.CALENDAR_DAY)
            return actual.equals(nominal(month, registered));
        if (rule != RULE || !covered(actual)) return false;
        var expected = expectedPayday(month, registered);
        if (expected.isPresent() && (actual.equals(expected.orElseThrow()) || actual.equals(nominal(month, registered))))
            return true;
        // 매월 1일 급여가 공휴일이면 직전 달에 입금될 수 있다.
        return expectedPayday(month.plusMonths(1), registered).filter(actual::equals).isPresent();
    }

    /**
     * 확인된 실제 입금이 속한 급여 회차의 다음 회차. 이미 도래한 다음 급여일은
     * 임의로 그 다음 달로 넘기지 않는다. 월경계 앞당김은 명목 회차를 구별한다.
     */
    public static Optional<LocalDate> nextPayday(LocalDate today, LocalDate credited,
                                                 Integer registered, String storedRule) {
        if (today == null || credited == null || credited.isAfter(today) || !valid(registered))
            return Optional.empty();
        YearMonth month = YearMonth.from(credited);
        if (PaydayShiftRule.CALENDAR_DAY.name().equals(storedRule)) {
            return Optional.of(nominal(month.plusMonths(1), registered)).filter(d -> d.isAfter(today));
        }
        if (!RULE.name().equals(storedRule) || !covered(credited)) return Optional.empty();
        YearMonth following = month.plusMonths(1);
        if (expectedPayday(following, registered).filter(credited::equals).isPresent())
            following = following.plusMonths(1);
        return expectedPayday(following, registered).filter(d -> d.isAfter(today));
    }
}
