package com.won.payday.ai.service;

import com.won.payday.global.domain.WonAmount;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 적금 계산의 금액·기간·실적 검산. 고객 약정 및 조회 근거 확인은 호출부 책임이다. */
public final class SavingInvestmentCalculator {
    public static final String POLICY = "saving-installment-v1";
    public static final long MAX_KRW = WonAmount.MAX_KRW;

    public record Deposit(String ref, LocalDate day, Long principal, boolean completed) {}
    public record Interest(long daySum, long preTax, Long afterTax) {}
    public record BonusComparison(Long baseInterest, Long withBonusInterest, Long bonusDifference) {}
    public record Recognition(Integer recognizedCount, Integer projectedCount, BigDecimal eligibleRate,
                              boolean conditionalOnMaturity, boolean conditional) {}

    public Long additionalCapacity(String accumulation, Long limit, Long completed, Boolean allowed) {
        if (!Set.of("FREE","FLEXIBLE","FIXED").contains(accumulation==null?"":accumulation)
                || !money(limit) || !money(completed) || completed>limit) return null;
        if ("FIXED".equals(accumulation) || Boolean.FALSE.equals(allowed)) return 0L;
        return Boolean.TRUE.equals(allowed) ? limit-completed : null;
    }

    public Long newAllocation(Long scheduled,Long paid,Long existing) {
        if (!money(scheduled) || !money(paid) || !money(existing) || paid>scheduled || existing>scheduled-paid) return null;
        return scheduled-paid-existing;
    }

    /** 인정 완료와 앞으로 예정된 인정 후보를 분리한다. 미래 납입은 현재 실적에 반영하지 않는다. */
    public Recognition recognition(Integer recognized,Integer completedRecognized,Integer projected,Integer required,
                                   BigDecimal bonus,boolean maturityRequired) {
        if (recognized==null || completedRecognized==null || projected==null || required==null
                || recognized<0 || completedRecognized<0 || projected<0 || required<1 || !rate(bonus))
            return new Recognition(null,null,null,maturityRequired,true);
        long actual=(long)recognized+completedRecognized, possible=actual+projected;
        if (possible>Integer.MAX_VALUE) return new Recognition(null,null,null,maturityRequired,true);
        return new Recognition((int)actual,(int)possible,actual>=required?bonus:BigDecimal.ZERO,
                maturityRequired,actual<required && possible>=required || maturityRequired && actual>=required);
    }

    /** 각 입금일부터 만기 전일까지. 합산 후 원 미만 절사, 납입별 절사 금지. */
    public Interest interest(List<Deposit> deposits,LocalDate maturity,BigDecimal annualRate,
                             Integer basis,boolean includePlanned,BigDecimal taxRate) {
        if (maturity==null || !rate(annualRate) || basis==null || !Set.of(360,365,366).contains(basis)
                || taxRate!=null && !rate(taxRate)) return null;
        Set<String> seen=new HashSet<>();
        BigDecimal weighted=BigDecimal.ZERO;
        long daysTotal=0;
        for (Deposit d : deposits) {
            if (d.ref()==null || !seen.add(d.ref()) || d.day()==null || !d.day().isBefore(maturity)
                    || !positive(d.principal())) return null;
            if (!d.completed() && !includePlanned) continue;
            long days=ChronoUnit.DAYS.between(d.day(),maturity);
            if (days>36500) return null;
            daysTotal=Math.addExact(daysTotal,days);
            weighted=weighted.add(BigDecimal.valueOf(d.principal()).multiply(BigDecimal.valueOf(days)));
        }
        BigDecimal raw=weighted.multiply(annualRate).divide(BigDecimal.valueOf(basis),0,RoundingMode.DOWN);
        if (raw.compareTo(BigDecimal.valueOf(MAX_KRW))>0) return null;
        long gross=raw.longValueExact();
        // 과세율만 알려진 경우 원 단위 세후 추정값. 실제 지급 세금 절사 규칙은 별도 확인한다.
        Long net=taxRate==null?null:BigDecimal.valueOf(gross).multiply(BigDecimal.ONE.subtract(taxRate))
                .setScale(0,RoundingMode.DOWN).longValueExact();
        return new Interest(daysTotal,gross,net);
    }

    public BonusComparison bonusDifference(List<Deposit> deposits,LocalDate maturity,BigDecimal base,BigDecimal bonus,
                                           Integer basis,boolean includePlanned) {
        if (!rate(base)||!rate(bonus)||!rate(base.add(bonus))) return new BonusComparison(null,null,null);
        Interest a=interest(deposits,maturity,base,basis,includePlanned,null);
        Interest b=interest(deposits,maturity,base.add(bonus),basis,includePlanned,null);
        return a==null||b==null?new BonusComparison(null,null,null):new BonusComparison(a.preTax(),b.preTax(),b.preTax()-a.preTax());
    }

    /** 기존 독립 검산의 자산 비중 산식만 보존한다. 목표 위험 비중 기능이 아니다. */
    public BigDecimal hypotheticalRiskRatio(long stable,long risk,long assigned,long purchased,boolean alreadyIncluded) {
        if (!money(stable)||!money(risk)||!money(assigned)||!money(purchased)||purchased>assigned
                || alreadyIncluded && assigned>stable) return null;
        Long total=sum(stable,risk,alreadyIncluded?0L:assigned);
        Long afterRisk=sum(risk,purchased);
        if (total==null || total==0 || afterRisk==null || afterRisk>total) return null;
        return BigDecimal.valueOf(afterRisk).divide(BigDecimal.valueOf(total),16,RoundingMode.HALF_UP);
    }

    public static Long sum(Long... values) {
        long total=0;
        for (Long v:values) {
            if (!money(v)||v>MAX_KRW-total) return null;
            total+=v;
        }
        return total;
    }
    public static boolean money(Long value) { return WonAmount.isValid(value); }
    public static boolean positive(Long value) { return money(value)&&value>0; }
    public static boolean rate(BigDecimal rate) { return rate!=null&&rate.signum()>=0&&rate.compareTo(BigDecimal.ONE)<=0; }
}
