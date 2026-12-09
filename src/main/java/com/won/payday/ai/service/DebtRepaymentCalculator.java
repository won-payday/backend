package com.won.payday.ai.service;

import com.won.payday.global.domain.WonAmount;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/** 모의 견적의 출금액 및 동일 원금 대기 비용 검산. 실제 상환을 승인하지 않는다. */
public final class DebtRepaymentCalculator {
    public static final long MAX_KRW = WonAmount.MAX_KRW;
    public static final String POLICY = "debt-mock-quote-v1";
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    public enum QuoteStatus { MISSING, AMBIGUOUS, EXPIRED, PARTIAL, INVALID, UNKNOWN_BUDGET, INFEASIBLE, CONDITIONAL, VERIFIED }
    public enum Lookup { NOT_APPLICABLE_ALLOWED, UNKNOWN_NEEDS_CONFIRMATION, AVAILABLE }

    public record Quote(String ref, String loanRef, LocalDate executionDate, Long principal,
                        Long fee, Long accruedInterest, Long settlementInterest, Long otherCost,
                        Long reportedDebit, LocalDate comparisonEnd, Long comparisonInterest,
                        OffsetDateTime asOf, OffsetDateTime validUntil, String source, String verification) {
        @Override public String toString() { return "DebtQuote[redacted]"; }
    }

    /** feasible은 총출금 예산 검사만 뜻하며, 실행 승인이나 은행 실제 견적이 아니다. */
    public record Assessment(QuoteStatus status, Quote quote, Long totalDebit, Boolean feasible) {
        public boolean quoteUsableNow() { return status == QuoteStatus.VERIFIED; }
        @Override public String toString() { return "DebtAssessment[redacted]"; }
    }

    /** 대기이자 근사 및 비용 차이는 순금융효과와 구분한다. */
    public record Comparison(Long waitingInterestCost, Long todayCost, Long waitingCost,
                             Long comparisonCostDifference, LocalDate comparisonEnd,
                             boolean netFinancialEffectNeedsComparison) {}

    public Lookup lookup(String status, int loanCount) {
        if (loanCount < 0) throw new IllegalStateException("대출 건수 오류");
        if (!"SUCCESS".equals(status)) return Lookup.UNKNOWN_NEEDS_CONFIRMATION;
        return loanCount == 0 ? Lookup.NOT_APPLICABLE_ALLOWED : Lookup.AVAILABLE;
    }

    /** 원금+수수료+별도 정산이자+기타 정산. 발생이자는 참고값이며 다시 더하지 않는다. */
    public Long totalDebit(Quote q) {
        if (q == null || !"MOCK_BANK".equals(q.source()) || !"MOCK_CONFIRMED".equals(q.verification())
                || !positive(q.principal()) || !money(q.reportedDebit())
                || q.accruedInterest() != null && !money(q.accruedInterest())) return null;
        Long sum = sum(q.principal(), q.fee(), q.settlementInterest(), q.otherCost());
        return sum != null && sum.equals(q.reportedDebit()) ? sum : null;
    }

    /** 최신 동일 날짜·원금 견적만 검증한다. 누락·만료 시 과거 견적이나 보간으로 대체하지 않는다. */
    public Assessment assess(List<Quote> quotes, String loanRef, LocalDate executionDate, long principal,
                             OffsetDateTime now, Long assignedBudget, Long availableCash) {
        Objects.requireNonNull(quotes);
        Objects.requireNonNull(now);
        LocalDate today = now.atZoneSameInstant(SEOUL).toLocalDate();
        if (loanRef == null || executionDate == null || executionDate.isBefore(today) || !positive(principal))
            return new Assessment(QuoteStatus.INVALID, null, null, false);
        var exact = quotes.stream().filter(q -> loanRef.equals(q.loanRef())
                && executionDate.equals(q.executionDate()) && Long.valueOf(principal).equals(q.principal())).toList();
        if (exact.isEmpty()) return new Assessment(QuoteStatus.MISSING, null, null, false);
        if (exact.stream().anyMatch(q -> q.asOf() == null))
            return new Assessment(QuoteStatus.INVALID, null, null, false);
        var visible = exact.stream().filter(q -> !q.asOf().isAfter(now)).toList();
        if (visible.isEmpty()) return new Assessment(QuoteStatus.MISSING, null, null, false);
        OffsetDateTime latest = visible.stream().map(Quote::asOf)
                .max(Comparator.comparing(OffsetDateTime::toInstant)).orElseThrow();
        var latestQuotes = visible.stream().filter(q -> q.asOf().isEqual(latest)).toList();
        if (latestQuotes.size() != 1) return new Assessment(QuoteStatus.AMBIGUOUS, null, null, false);
        Quote q = latestQuotes.getFirst();
        if (q.validUntil() == null || q.validUntil().isBefore(q.asOf()))
            return new Assessment(QuoteStatus.INVALID, q, null, false);
        if (!now.isBefore(q.validUntil()))
            return new Assessment(QuoteStatus.EXPIRED, q, null, false);
        if (!"MOCK_CONFIRMED".equals(q.verification()))
            return new Assessment(QuoteStatus.PARTIAL, q, null, false);
        Long total = totalDebit(q);
        if (total == null) return new Assessment(QuoteStatus.INVALID, q, null, false);
        if (!money(assignedBudget) || !money(availableCash))
            return new Assessment(QuoteStatus.UNKNOWN_BUDGET, q, total, null);
        if (total > assignedBudget || total > availableCash)
            return new Assessment(QuoteStatus.INFEASIBLE, q, total, false);
        // 미래 날짜 견적은 지금의 모의 후보일 뿐. 실행일에 동일 원금으로 재견적해야 한다.
        return new Assessment(executionDate.equals(today) ? QuoteStatus.VERIFIED : QuoteStatus.CONDITIONAL,
                q, total, true);
    }

    /** 365일 기준 대기이자 근사, 원 단위 반올림. 고객 금리·적용기간 확인은 호출부의 책임이다. */
    public Long waitingInterest(long principal, BigDecimal rate, LocalDate from, LocalDate to) {
        if (!positive(principal) || !rate(rate) || from == null || to == null || to.isBefore(from)) return null;
        long days = ChronoUnit.DAYS.between(from, to);
        BigDecimal result = BigDecimal.valueOf(principal).multiply(rate).multiply(BigDecimal.valueOf(days))
                .divide(BigDecimal.valueOf(365), 0, RoundingMode.HALF_UP);
        return result.compareTo(BigDecimal.valueOf(MAX_KRW)) > 0 ? null : result.longValueExact();
    }

    /**
     * L02/L12의 수수료+대기 이자 비교. 동일 원금, 동일 종료일, 별도 정산 0원인 모의 견적만.
     * 비교 이자가 출처에서 제공되어도 포함 항목이 미확인인 경우 이 산식에 합치지 않는다.
     */
    public Comparison compare(List<Quote> quotes, String loanRef, long principal, LocalDate today,
                              LocalDate waitingDate, LocalDate comparisonEnd, BigDecimal rate, OffsetDateTime now) {
        var unknown = new Comparison(null, null, null, null, comparisonEnd, true);
        if (now == null || today == null || waitingDate == null || comparisonEnd == null
                || !waitingDate.isAfter(today) || comparisonEnd.isBefore(waitingDate)
                || !today.equals(now.atZoneSameInstant(SEOUL).toLocalDate())) return unknown;
        var first = assess(quotes, loanRef, today, principal, now, MAX_KRW, MAX_KRW);
        var later = assess(quotes, loanRef, waitingDate, principal, now, MAX_KRW, MAX_KRW);
        if (!Boolean.TRUE.equals(first.feasible()) || !Boolean.TRUE.equals(later.feasible())) return unknown;
        Quote a = first.quote(), b = later.quote();
        if (!compatibleEnd(a, comparisonEnd) || !compatibleEnd(b, comparisonEnd)) return unknown;
        Long interest = waitingInterest(principal, rate, today, waitingDate);
        if (interest == null) return unknown;
        if (!Long.valueOf(0).equals(a.settlementInterest()) || !Long.valueOf(0).equals(b.settlementInterest())
                || !Long.valueOf(0).equals(a.otherCost()) || !Long.valueOf(0).equals(b.otherCost())
                || a.comparisonInterest() != null || b.comparisonInterest() != null)
            return new Comparison(interest, null, null, null, comparisonEnd, true);
        Long waitingCost = sum(b.fee(), interest);
        return new Comparison(interest, a.fee(), waitingCost,
                waitingCost == null ? null : a.fee() - waitingCost, comparisonEnd, true);
    }

    private static boolean compatibleEnd(Quote q, LocalDate end) {
        return q.comparisonEnd() == null || end.equals(q.comparisonEnd());
    }

    /** 확인된 납부액에서 이미 낸 돈 및 같은 의무에 확인된 기존 재원을 한 번만 차감한다. */
    public Long newRequired(Long required, Long paid, Long existing) {
        if (!money(required) || !money(paid) || !money(existing) || paid > required || existing > required - paid)
            return null;
        return required - paid - existing;
    }

    public Long remainingExemption(Long total, Long used) {
        return money(total) && money(used) && used <= total ? total - used : null;
    }

    public Long remainingExemption(Long total, Long used, Long reported) {
        Long calculated = remainingExemption(total, used);
        return money(reported) && reported.equals(calculated) ? calculated : null;
    }

    static Long sum(Long... values) {
        long result = 0;
        for (Long v : values) {
            if (!money(v) || v > MAX_KRW - result) return null;
            result += v;
        }
        return result;
    }

    static boolean money(Long value) { return WonAmount.isValid(value); }
    static boolean positive(Long value) { return money(value) && value > 0; }
    static boolean rate(BigDecimal value) {
        return value != null && value.signum() >= 0 && value.compareTo(BigDecimal.ONE) <= 0;
    }
}
