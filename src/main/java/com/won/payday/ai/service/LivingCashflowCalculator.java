package com.won.payday.ai.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * 이번 급여 주기의 생활비 및 필수 납부에 필요한 신규 재원을 계산한다.
 * 조회·분류·소유권·기존 재원 검증은 호출자가 완료해야 한다. DB나 AI를 호출하지 않는다.
 */
@Component
public class LivingCashflowCalculator {
    /** 2026-12-02 MVP 확정 정책. 변경 시 정책 ID와 독립 검산 근거를 함께 갱신한다. */
    public static final String POLICY = "cashflow-mean-max-v1";

    public enum Kind {
        FIXED_LIVING, VARIABLE_LIVING, CARD, LOAN, OTHER_REQUIRED, OPTIONAL_SAVING, CONFIRMED_INFLOW;

        boolean living() {
            return this == FIXED_LIVING || this == VARIABLE_LIVING || this == CARD;
        }

        boolean mandatory() {
            return living() || this == LOAN || this == OTHER_REQUIRED;
        }
    }

    /** 선택한 급여 원금과 타 목적 확보금을 제외한, 검증된 자유 생활 재원. */
    public record Account(String ref, Long freeKrw, List<String> evidenceIds) {
        public Account {
            Objects.requireNonNull(ref);
            evidenceIds = List.copyOf(evidenceIds);
            if (freeKrw != null && freeKrw < 0) throw new IllegalStateException("자유 재원 음수");
        }
    }

    /**
     * 하나의 실제 지급 건. 이미 지급한 금액과 그 건에만 연결된 기존 확보금을 별도로 기록한다.
     * inflow는 별도 검증된 유입만 허용하며 예측 수익률은 사용하지 않는다.
     */
    public record Flow(String ref, String accountRef, LocalDate day, Kind kind,
                       Long amountKrw, Long paidKrw, Long existingKrw,
                       String certainty, List<String> evidenceIds) {
        public Flow {
            Objects.requireNonNull(ref);
            Objects.requireNonNull(kind);
            Objects.requireNonNull(certainty);
            evidenceIds = List.copyOf(evidenceIds);
            if (!Set.of("confirmed", "estimated", "conditional", "unknown").contains(certainty))
                throw new IllegalStateException("현금흐름 확실성 오류");
            if (amountKrw != null && amountKrw < 0 || paidKrw != null && paidKrw < 0
                    || existingKrw != null && existingKrw < 0)
                throw new IllegalStateException("예정 금액 음수");
            if (amountKrw != null && paidKrw != null && paidKrw > amountKrw)
                throw new IllegalStateException("기납부 금액 초과");
            if (amountKrw != null && paidKrw != null && existingKrw != null
                    && existingKrw > amountKrw - paidKrw)
                throw new IllegalStateException("기존 확보금이 미납액을 초과");
            if (kind == Kind.CONFIRMED_INFLOW && (!"confirmed".equals(certainty)
                    || !Objects.equals(paidKrw, 0L) || !Objects.equals(existingKrw, 0L)))
                throw new IllegalStateException("미확인 유입은 자유 재원이 아니다");
        }

        public Long newRequiredKrw() {
            if (amountKrw == null || paidKrw == null || existingKrw == null
                    || "unknown".equals(certainty)) return null;
            return Math.subtractExact(Math.subtractExact(amountKrw, paidKrw), existingKrw);
        }
    }

    /** 각 주기는 시작일 포함, 종료일(다음 급여일) 미포함이다. */
    public record Cycle(LocalDate start, LocalDate end, Long variableCashKrw, List<String> evidenceIds) {
        public Cycle {
            Objects.requireNonNull(start);
            Objects.requireNonNull(end);
            evidenceIds = List.copyOf(evidenceIds);
            if (!end.isAfter(start) || variableCashKrw != null && variableCashKrw < 0)
                throw new IllegalStateException("완료 급여 주기 오류");
        }
    }

    /** 기존 예정 변동 생활비에 없는 전망 차액을 어느 계좌·날짜에 반영할지 서버 정책에서 결정한다. */
    public record Input(LocalDate asOf, LocalDate nextPayday, long budgetKrw,
                        String variableAccountRef, LocalDate variableForecastDay,
                        List<Account> accounts, List<Cycle> cycles, List<Flow> flows,
                        Long variableAlreadySpentKrw, List<String> currentEvidenceIds,
                        boolean conditionalFunds, List<String> unknownReasons) {
        public Input {
            Objects.requireNonNull(asOf);
            Objects.requireNonNull(nextPayday);
            accounts = List.copyOf(accounts);
            cycles = List.copyOf(cycles);
            flows = List.copyOf(flows);
            currentEvidenceIds = List.copyOf(currentEvidenceIds);
            if (variableAlreadySpentKrw != null && variableAlreadySpentKrw < 0)
                throw new IllegalStateException("이번 주기 사용액 오류");
            unknownReasons = List.copyOf(unknownReasons);
            long days = ChronoUnit.DAYS.between(asOf, nextPayday);
            if (days <= 0 || days > 366 || budgetKrw <= 0)
                throw new IllegalStateException("전망 기간 또는 원금 오류");
        }
    }

    /**
     * 같은 분석 버전의 고객 답변에서 서버가 검증·정규화한 이번 주기 전체 변동 생활비.
     * 개별 지출 항목의 답변 또는 남은 금액을 그대로 넘기면 안 된다.
     * 고객의 모름/건너뛰기는 Optional.empty()로 전달하고 0원으로 해석하지 않는다.
     */
    public record ConfirmedVariablePlan(long totalKrw, List<String> evidenceIds) {
        public ConfirmedVariablePlan {
            evidenceIds = List.copyOf(evidenceIds);
            if (totalKrw < 0 || evidenceIds.isEmpty() || evidenceIds.stream().anyMatch(String::isBlank))
                throw new IllegalStateException("고객 확인 변동생활비 또는 근거 오류");
        }

        @Override public String toString() { return "ConfirmedVariablePlan[redacted]"; }
    }

    public record DailyBalance(String accountRef, LocalDate day, Long balanceKrw, List<String> evidenceIds) {
        public DailyBalance {
            evidenceIds = List.copyOf(evidenceIds);
        }
    }

    /**
     * 잔액은 선택 원금을 아직 신규 배정하지 않은 상태의 자유재원 전망이다.
     * 음수는 그 계좌에 신규 확보해야 할 금액이며 실제 마이너스 출금을 의미하지 않는다.
     */
    public record Scenario(String id, String certainty, Long variableNeedKrw, Long newLivingNeedKrw,
                           Long mandatoryNeedKrw, Long budgetShortfallKrw, LocalDate firstShortfall,
                           LocalDate firstBudgetShortfall, Long maxShortfallKrw, List<DailyBalance> dailyBalances, List<String> evidenceIds) {
        public Scenario {
            dailyBalances = List.copyOf(dailyBalances);
            evidenceIds = List.copyOf(evidenceIds);
        }
    }

    /** 현재 주기 사용액을 빼기 전, 완료 세 주기의 실제 변동생활비 관측 기준. */
    public record VariableBasis(long averageTotalKrw, long maxTotalKrw) {}

    /** 관측된 지출액에 대한 조건부 대안이다. 고객의 동의나 실제 지출로 간주하지 않는다. */
    public record Reduction(long maintainedTotalKrw,long reducedTotalKrw,Scenario scenario) {}

    public record Result(Scenario baseline, Scenario upper, List<String> unknownReasons, VariableBasis observedBasis,
                         Reduction reduction) {
        public Result(Scenario baseline, Scenario upper, List<String> unknownReasons, VariableBasis observedBasis) {
            this(baseline,upper,unknownReasons,observedBasis,null);
        }
        public Result(Scenario baseline, Scenario upper, List<String> unknownReasons) {
            this(baseline,upper,unknownReasons,null,null);
        }

        public Result {
            unknownReasons = List.copyOf(unknownReasons);
        }

        public boolean unresolved() {
            return baseline.newLivingNeedKrw() == null || !unknownReasons.isEmpty();
        }
    }

    public Result calculate(Input in) {
        return calculate(in, Optional.empty());
    }

    public Result calculate(Input in, Optional<ConfirmedVariablePlan> confirmedPlan) {
        Objects.requireNonNull(confirmedPlan);
        Map<String, Account> accounts = new LinkedHashMap<>();
        for (Account account : in.accounts()) {
            if (accounts.putIfAbsent(account.ref(), account) != null)
                throw new IllegalStateException("전망 계좌 중복");
        }
        if (accounts.isEmpty()) throw new IllegalStateException("전망 계좌 없음");
        Set<String> unique = new HashSet<>();
        Set<String> evidence = new LinkedHashSet<>();
        List<String> reasons = new ArrayList<>(in.unknownReasons());
        evidence.addAll(in.currentEvidenceIds());
        confirmedPlan.ifPresent(plan -> evidence.addAll(plan.evidenceIds()));
        if (in.variableAlreadySpentKrw() == null) reasons.add("이번 급여 주기 사용액 미확인");
        accounts.values().forEach(a -> evidence.addAll(a.evidenceIds()));
        if (accounts.values().stream().anyMatch(a -> a.freeKrw() == null))
            reasons.add("생활비 자유 재원 미확인");
        for (Flow flow : in.flows()) {
            if (!unique.add(flow.ref())) throw new IllegalStateException("예정 지출 원천 중복");
            evidence.addAll(flow.evidenceIds());
            if (!flow.kind().mandatory() && flow.kind() != Kind.CONFIRMED_INFLOW) continue;
            if (flow.day() == null || flow.accountRef() == null || !accounts.containsKey(flow.accountRef())
                    || flow.newRequiredKrw() == null) reasons.add("필수 현금흐름 확인 필요");
            else if (flow.day().isBefore(in.asOf()) || !flow.day().isBefore(in.nextPayday()))
                throw new IllegalStateException("전망 기간 밖의 현금흐름");
        }
        if (in.cycles().size() != 3) reasons.add("최근 완료 급여 주기 3개 부족");
        LocalDate previousEnd = null;
        List<Long> variable = new ArrayList<>();
        for (Cycle cycle : in.cycles()) {
            evidence.addAll(cycle.evidenceIds());
            if (previousEnd != null && !previousEnd.equals(cycle.start())
                    || cycle.end().isAfter(in.asOf()))
                throw new IllegalStateException("완료 급여 주기 경계 불일치");
            previousEnd = cycle.end();
            if (cycle.variableCashKrw() == null) reasons.add("완료 주기 변동 지출 미확인");
            else variable.add(cycle.variableCashKrw());
        }
        if (!reasons.isEmpty()) return unknown(in, accounts, evidence, reasons);

        // 기본 전망은 완료 주기 3개의 산술평균(원 미만 올림), 상단은 관측 최대값이다.
        // 둘 다 예측이며 실제 결제 확정액이나 지출의 절대 상한이 아니다.
        BigDecimal total = variable.stream().map(BigDecimal::valueOf).reduce(BigDecimal.ZERO, BigDecimal::add);
        long mean = total.divide(BigDecimal.valueOf(3), 0, RoundingMode.CEILING).longValueExact();
        long upper = variable.stream().mapToLong(Long::longValue).max().orElseThrow();
        var observedBasis = new VariableBasis(mean, upper);
        // 확인된 고객 선택은 기본 전망을 다시 계산한다. 상단이 기본보다 낮아지지 않게 한다.
        if (confirmedPlan.isPresent()) {
            mean = confirmedPlan.get().totalKrw();
            upper = Math.max(upper, mean);
        }
        mean = Math.max(0L, mean - in.variableAlreadySpentKrw());
        upper = Math.max(0L, upper - in.variableAlreadySpentKrw());
        long scheduled = 0;
        for (Flow f : in.flows()) {
            if (f.kind() == Kind.VARIABLE_LIVING)
                scheduled = Math.addExact(scheduled, Math.subtractExact(f.amountKrw(), f.paidKrw()));
        }
        // 이미 날짜가 잡힌 변동지출을 평균 위에 중복해서 더하지 않는다.
        mean = Math.max(mean, scheduled);
        upper = Math.max(upper, scheduled);
        if (upper > scheduled && (in.variableAccountRef() == null
                || !accounts.containsKey(in.variableAccountRef()) || in.variableForecastDay() == null
                || in.variableForecastDay().isBefore(in.asOf())
                || !in.variableForecastDay().isBefore(in.nextPayday()))) {
            reasons.add("추가 변동생활비의 계좌 또는 예상 지출일 미확인");
            return unknown(in, accounts, evidence, reasons);
        }
        var baseline=scenario(in,accounts,evidence,"baseline",mean,scheduled);
        var high=scenario(in,accounts,evidence,"upper",upper,scheduled);
        Reduction reduction=null;
        // 임의 절감률을 적용하지 않는다. 실제 완료 주기 중 낮은 관측액만 비교 대상으로 사용하며,
        // 이미 사용했거나 예정된 변동 지출을 깎지 않는다. 공통 고객 확인값도 덮어쓰지 않는다.
        long minimum=variable.stream().mapToLong(Long::longValue).min().orElseThrow();
        if (confirmedPlan.isEmpty() && minimum<observedBasis.averageTotalKrw()
                && minimum>=Math.addExact(in.variableAlreadySpentKrw(),scheduled)) {
            var candidate=scenario(in,accounts,evidence,"dooji_reduction",
                    Math.subtractExact(minimum,in.variableAlreadySpentKrw()),scheduled);
            long saved=Math.subtractExact(baseline.newLivingNeedKrw(),candidate.newLivingNeedKrw());
            if(saved>0 && saved==Math.subtractExact(baseline.mandatoryNeedKrw(),candidate.mandatoryNeedKrw())) {
                var conditional=new Scenario(candidate.id(),"conditional",candidate.variableNeedKrw(),
                        candidate.newLivingNeedKrw(),candidate.mandatoryNeedKrw(),candidate.budgetShortfallKrw(),
                        candidate.firstShortfall(),candidate.firstBudgetShortfall(),candidate.maxShortfallKrw(),
                        candidate.dailyBalances(),candidate.evidenceIds());
                reduction=new Reduction(observedBasis.averageTotalKrw(),minimum,conditional);
            }
        }
        return new Result(baseline,high,List.of(),observedBasis,reduction);
    }

    private Result unknown(Input in, Map<String, Account> accounts, Set<String> evidence, List<String> reasons) {
        List<DailyBalance> balances = new ArrayList<>();
        for (LocalDate day = in.asOf(); day.isBefore(in.nextPayday()); day = day.plusDays(1)) {
            for (Account account : accounts.values())
                balances.add(new DailyBalance(account.ref(), day, null, List.copyOf(evidence)));
        }
        var baseline = new Scenario("baseline", "unknown", null, null, null, null, null, null, null,
                balances, List.copyOf(evidence));
        var upper = new Scenario("upper", "unknown", null, null, null, null, null, null, null,
                balances, List.copyOf(evidence));
        return new Result(baseline, upper, List.copyOf(new LinkedHashSet<>(reasons)));
    }

    private Scenario scenario(Input in, Map<String, Account> accounts, Set<String> evidence,
                              String id, long variableNeed, long scheduled) {
        Map<String, Long> living = new LinkedHashMap<>();
        Map<String, Long> required = new LinkedHashMap<>();
        Map<String, Long> livingPeak = new HashMap<>();
        Map<String, Long> requiredPeak = new HashMap<>();
        for (Account a : accounts.values()) {
            living.put(a.ref(), a.freeKrw());
            required.put(a.ref(), a.freeKrw());
            livingPeak.put(a.ref(), 0L);
            requiredPeak.put(a.ref(), 0L);
        }
        List<DailyBalance> daily = new ArrayList<>();
        LocalDate first = null;
        LocalDate firstBudget = null;
        long maxDaily = 0L;
        for (LocalDate day = in.asOf(); day.isBefore(in.nextPayday()); day = day.plusDays(1)) {
            for (Flow f : in.flows()) {
                if (!day.equals(f.day())) continue;
                if (f.kind() == Kind.CONFIRMED_INFLOW) {
                    living.merge(f.accountRef(), f.newRequiredKrw(), Math::addExact);
                    required.merge(f.accountRef(), f.newRequiredKrw(), Math::addExact);
                } else if (f.kind().mandatory()) {
                    long debit = Math.negateExact(f.newRequiredKrw());
                    if (f.kind().living()) living.merge(f.accountRef(), debit, Math::addExact);
                    required.merge(f.accountRef(), debit, Math::addExact);
                }
            }
            if (day.equals(in.variableForecastDay()) && variableNeed > scheduled) {
                long debit = Math.negateExact(Math.subtractExact(variableNeed, scheduled));
                living.merge(in.variableAccountRef(), debit, Math::addExact);
                required.merge(in.variableAccountRef(), debit, Math::addExact);
            }
            long dailyDeficit = 0L;
            for (String ref : accounts.keySet()) {
                long l = living.get(ref);
                long r = required.get(ref);
                livingPeak.merge(ref, deficit(l), Math::max);
                requiredPeak.merge(ref, deficit(r), Math::max);
                dailyDeficit = Math.addExact(dailyDeficit, deficit(r));
                if (r < 0 && first == null) first = day;
                daily.add(new DailyBalance(ref, day, r, List.copyOf(evidence)));
            }
            maxDaily = Math.max(maxDaily, dailyDeficit);
            if (firstBudget == null && sum(requiredPeak.values()) > in.budgetKrw()) firstBudget = day;
        }
        // 다른 계좌의 양수 잔액으로 부족 계좌의 음수를 상쇄하지 않는다.
        long newLiving = sum(livingPeak.values());
        long newRequired = sum(requiredPeak.values());
        String certainty = in.conditionalFunds() || in.flows().stream()
                .anyMatch(f -> f.kind().mandatory() && "conditional".equals(f.certainty()))
                ? "conditional" : "estimated";
        return new Scenario(id, certainty, variableNeed, newLiving, newRequired,
                Math.max(0, Math.subtractExact(newRequired, in.budgetKrw())), first, firstBudget, maxDaily,
                daily, List.copyOf(evidence));
    }

    private static long deficit(long balance) {
        return balance < 0 ? Math.negateExact(balance) : 0L;
    }

    private static long sum(Iterable<Long> values) {
        long total = 0;
        for (Long value : values) total = Math.addExact(total, value);
        return total;
    }
}
