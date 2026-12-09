package com.won.payday.transaction.classify;

import com.won.payday.payday.service.PayrollCalendar;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/** 반복 거래 판단에 쓰는 순수 규칙 모음. 반복 출금 표시와 급여일 추천이 같은 기준을 쓰도록 한곳에 둔다. */
public final class PatternRules {
    private PatternRules() {}

    /** 같은 상대로 볼 키. 거래처 토큰이 우선이고 없으면 마스킹 메모, 둘 다 없으면 null. */
    public static String recurrenceKey(String counterpartyToken,String memoMasked) {
        if(counterpartyToken!=null && !counterpartyToken.isBlank()) return "token:"+counterpartyToken;
        if(memoMasked!=null && !memoMasked.isBlank()) return "memo:"+memoMasked.strip();
        return null;
    }

    /** 정렬했을 때 빈 달 없이 한 달씩 이어지는지 본다. */
    public static boolean consecutive(List<YearMonth> months) {
        var sorted=months.stream().sorted().toList();
        for(int i=1;i<sorted.size();i++) if(!sorted.get(i-1).plusMonths(1).equals(sorted.get(i))) return false;
        return true;
    }

    /** |amount-base| 가 base*ratio 이내인지 본다. 비율 곱셈은 부동소수 오차를 피하려 BigDecimal로 계산한다. */
    public static boolean withinRatio(long amount,long base,double ratio) {
        BigDecimal diff=BigDecimal.valueOf(amount).subtract(BigDecimal.valueOf(base)).abs();
        return diff.compareTo(BigDecimal.valueOf(base).multiply(BigDecimal.valueOf(ratio)))<=0;
    }

    /** 중앙값. 짝수 개면 아래쪽 값을 쓴다. */
    public static long median(List<Long> amounts) {
        var sorted=amounts.stream().sorted(Comparator.naturalOrder()).toList();
        return sorted.get((sorted.size()-1)/2);
    }

    /** 모든 날짜를 연속된 급여 회차로 설명하는 명목 급여일(1~31) 전부. 말일·주말·공휴일 보정은 PayrollCalendar를 따른다. */
    public static List<Integer> paydayCandidates(List<LocalDate> dates) {
        var sortedDates=dates.stream().sorted().toList();
        List<Integer> candidates=new ArrayList<>();
        for(int day=1;day<=31;day++) {
            final int candidate=day;
            List<YearMonth> cycles=new ArrayList<>();
            for(LocalDate date:sortedDates) {
                var month=YearMonth.from(date);
                var matching=List.of(month,month.plusMonths(1)).stream()
                        .filter(m->PayrollCalendar.expectedPayday(m,candidate).filter(date::equals).isPresent()).toList();
                if(matching.size()!=1) break;
                cycles.add(matching.getFirst());
            }
            if(cycles.size()==sortedDates.size()&&consecutive(cycles)) candidates.add(day);
        }
        return candidates;
    }

    /** 급여일 후보가 정확히 하나일 때만 값을 돌려준다. */
    public static Optional<Integer> inferPayday(List<LocalDate> dates) {
        var candidates=paydayCandidates(dates);
        return candidates.size()==1?Optional.of(candidates.getFirst()):Optional.empty();
    }
}
