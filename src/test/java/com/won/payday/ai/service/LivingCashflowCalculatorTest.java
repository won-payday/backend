package com.won.payday.ai.service;

import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.ai.service.LivingCashflowCalculator.Account;
import com.won.payday.ai.service.LivingCashflowCalculator.ConfirmedVariablePlan;
import com.won.payday.ai.service.LivingCashflowCalculator.Cycle;
import com.won.payday.ai.service.LivingCashflowCalculator.Flow;
import com.won.payday.ai.service.LivingCashflowCalculator.Input;
import com.won.payday.ai.service.LivingCashflowCalculator.Kind;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LivingCashflowCalculatorTest {
    private static final LocalDate AS_OF = LocalDate.parse("2026-11-25");
    private static final LocalDate NEXT = LocalDate.parse("2026-12-24");
    private final LivingCashflowCalculator calculator = new LivingCashflowCalculator();
    private final V5JsonSchemaValidator json = new V5JsonSchemaValidator();

    private Map<?, ?> resource(String file) throws Exception {
        try (var in = getClass().getResourceAsStream("/fixtures/verification/" + file)) {
            return json.readObject(new String(Objects.requireNonNull(in).readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private Map<?, ?> fixture(String file, String id, String field) throws Exception {
        return (Map<?, ?>) ((List<?>) resource("v1/" + file).get("cases")).stream()
                .map(v -> (Map<?, ?>) v)
                .filter(v -> id.equals(v.get("id"))).findFirst().orElseThrow().get(field);
    }

    private static long amount(Map<?, ?> row, String key) {
        return ((Number) row.get(key)).longValue();
    }

    private List<Cycle> cycles(List<?> amounts) {
        var boundaries = List.of(LocalDate.parse("2026-08-25"), LocalDate.parse("2026-09-23"),
                LocalDate.parse("2026-10-23"), AS_OF);
        List<Cycle> result = new ArrayList<>();
        for (int i = 0; i < amounts.size(); i++) {
            result.add(new Cycle(boundaries.get(i), boundaries.get(i + 1),
                    ((Number) amounts.get(i)).longValue(), List.of("ev-cycle-" + i)));
        }
        return result;
    }

    private Flow flow(String ref, String account, int day, Kind kind, Long value, Long paid, Long earmark) {
        return new Flow(ref, account, AS_OF.plusDays(day), kind, value, paid, earmark,
                "estimated", List.of("ev-" + ref));
    }

    private Input input(long budget, List<Account> accounts, List<Cycle> cycles, List<Flow> flows,
                        long spent, List<String> unknowns) {
        return new Input(AS_OF, NEXT, budget, "salary", AS_OF.plusDays(1), accounts, cycles, flows,
                spent, List.of("ev-current"), false, unknowns);
    }

    private List<Flow> p01Flows(Map<?, ?> inputs) {
        return List.of(
                flow("rent", "salary", 1, Kind.FIXED_LIVING, amount(inputs, "fixedRent"), 0L, 0L),
                flow("telecom", "salary", 2, Kind.FIXED_LIVING, amount(inputs, "telecom"), 0L, 0L),
                flow("card", "salary", 26, Kind.CARD, amount(inputs, "confirmedCardBill"), 0L, 0L));
    }

    @Test
    @DisplayName("P01 독립 기대값과 신규 생활비가 일치한다")
    void p01LivingReserveMatchesIndependentFixture() throws Exception {
        var values = fixture("case-inputs.json", "P01-CASH", "inputs");
        var expected = fixture("expected-results.json", "P01-CASH", "expected");
        var salary = (Map<?, ?>) resource("v2.1/seed-read-expected.json").get("p01ReservationInputs");
        var result = calculator.calculate(input(amount(salary, "salaryAmount"),
                List.of(new Account("salary", 0L, List.of("ev-account"))),
                cycles((List<?>) values.get("variableCash")), p01Flows(values), 0L, List.of()));
        assertFalse(result.unresolved());
        assertEquals(amount(expected, "livingReserve"), result.baseline().newLivingNeedKrw());
        assertEquals(result.baseline().newLivingNeedKrw(), result.upper().newLivingNeedKrw());
        assertEquals(NEXT.minusDays(1), result.baseline().dailyBalances().getLast().day());
        assertNull(result.baseline().firstBudgetShortfall());
    }

    @Test
    @DisplayName("S03 기존 적금 확보금은 신규 확보액과 분리하고 생활비에 재합산하지 않는다")
    void s03EarmarkIsSeparateFromLivingReserve() throws Exception {
        var values = fixture("case-inputs.json", "S03", "inputs");
        var expected = fixture("expected-results.json", "S03", "expected");
        var saving = flow("save", "salary", 12, Kind.OPTIONAL_SAVING,
                amount(values, "scheduledAmount"), 0L, amount(values, "existingReserved"));
        assertEquals(amount(expected, "newAllocation"), saving.newRequiredKrw());

        var p01 = fixture("case-inputs.json", "P01-CASH", "inputs");
        var p01Expected = fixture("expected-results.json", "P01-CASH", "expected");
        var salary = (Map<?, ?>) resource("v2.1/seed-read-expected.json").get("p01ReservationInputs");
        var flows = new ArrayList<>(p01Flows(p01));
        flows.add(saving);
        var result = calculator.calculate(input(amount(salary, "salaryAmount"),
                List.of(new Account("salary", 0L, List.of("ev-account"))),
                cycles((List<?>) p01.get("variableCash")), flows, 0L, List.of()));
        assertEquals(amount(p01Expected, "livingReserve"), result.baseline().newLivingNeedKrw());
    }

    @Test
    @DisplayName("C02 필수 생활비와 대출 납부의 부족액이 독립 기대값과 일치한다")
    void mandatoryShortfallMatchesC02() throws Exception {
        var values = fixture("case-inputs.json", "C02", "inputs");
        var expected = fixture("expected-results.json", "C02", "expected");
        var result = calculator.calculate(input(amount(values, "salary"),
                List.of(new Account("salary", 0L, List.of("ev-account"))), cycles(List.of(0, 0, 0)),
                List.of(flow("living", "salary", 1, Kind.FIXED_LIVING, amount(values, "mandatoryLiving"), 0L, 0L),
                        flow("loan", "salary", 2, Kind.LOAN, amount(values, "mandatoryDebt"), 0L, 0L),
                        flow("save", "salary", 3, Kind.OPTIONAL_SAVING, amount(values, "optionalSaving"), 0L, 0L)),
                0L, List.of()));
        assertEquals(amount(expected, "mandatoryShortfall"), result.baseline().budgetShortfallKrw());
        assertNotNull(result.baseline().firstBudgetShortfall());
    }

    @Test
    @DisplayName("미확인 재원이나 조회 실패를 0원 또는 완료 상태로 바꾸지 않는다")
    void unknownRemainsUnknown() {
        var result = calculator.calculate(input(100L, List.of(new Account("salary", null, List.of())),
                cycles(List.of(0, 0, 0)), List.of(), 0L, List.of("조회 실패")));
        assertTrue(result.unresolved());
        assertNull(result.baseline().newLivingNeedKrw());
        assertNull(result.baseline().dailyBalances().getFirst().balanceKrw());
        assertEquals("unknown", result.upper().certainty());
    }

    @Test
    @DisplayName("검증된 0원과 미확인 금액을 구별한다")
    void confirmedZeroIsNotUnknown() {
        var result = calculator.calculate(input(100L, List.of(new Account("salary", 0L, List.of())),
                cycles(List.of(0, 0, 0)), List.of(), 0L, List.of()));
        assertFalse(result.unresolved());
        assertEquals(0L, result.baseline().newLivingNeedKrw());
        assertNull(result.baseline().firstShortfall());
    }

    @Test
    @DisplayName("날짜가 이미 잡힌 변동생활비를 다시 더하지 않는다")
    void plannedVariableSpendingIsNotDuplicated() throws Exception {
        var values = fixture("case-inputs.json", "P01-CASH", "inputs");
        var expected = fixture("expected-results.json", "P01-CASH", "expected");
        var salary = (Map<?, ?>) resource("v2.1/seed-read-expected.json").get("p01ReservationInputs");
        var flows = new ArrayList<>(p01Flows(values));
        var history = (List<?>) values.get("variableCash");
        flows.add(flow("variable", "salary", 9, Kind.VARIABLE_LIVING,
                ((Number) history.getFirst()).longValue(), 0L, 0L));
        var result = calculator.calculate(input(amount(salary, "salaryAmount"),
                List.of(new Account("salary", 0L, List.of("ev-account"))),
                cycles(history), flows, 0L, List.of()));
        assertEquals(amount(expected, "livingReserve"), result.baseline().newLivingNeedKrw());
    }

    @Test
    @DisplayName("다른 계좌 잔액은 부족 계좌에 자동 이전하지 않는다")
    void doesNotNetDifferentAccounts() throws Exception {
        var values = fixture("case-inputs.json", "P01-CASH", "inputs");
        var expected = fixture("expected-results.json", "P01-CASH", "expected");
        var result = calculator.calculate(input(Long.MAX_VALUE,
                List.of(new Account("salary", 0L, List.of("ev-account")),
                        new Account("other", amount(expected, "livingReserve"), List.of("ev-other"))),
                cycles((List<?>) values.get("variableCash")), p01Flows(values), 0L, List.of()));
        assertEquals(amount(expected, "livingReserve"), result.baseline().newLivingNeedKrw());
    }

    @Test
    @DisplayName("같은 예정 지급 원천은 두 번 포함할 수 없다")
    void rejectsDuplicateFlow() {
        var f = flow("rent", "salary", 1, Kind.FIXED_LIVING, 100L, 0L, 0L);
        assertThrows(IllegalStateException.class, () -> calculator.calculate(input(100L,
                List.of(new Account("salary", 0L, List.of())), cycles(List.of(0, 0, 0)),
                List.of(f, f), 0L, List.of())));
    }

    @Test
    @DisplayName("확정된 MVP 정책 예제의 평균과 상단 전망을 그대로 검산한다")
    void approvedPolicyExampleMatches() throws Exception {
        // 팀 공유용 정책 예제이며 고객 원천 seed/독립 검산 시나리오가 아니다.
        var example = resource("policy/cashflow-mean-max-v1.json");
        assertEquals(example.get("policyRef"), LivingCashflowCalculator.POLICY);
        var result = calculator.calculate(input(Long.MAX_VALUE,
                List.of(new Account("salary", 0L, List.of())),
                cycles((List<?>) example.get("completedVariableKrw")), List.of(), 0L, List.of()));
        assertFalse(result.unresolved());
        assertEquals(amount(example, "baselineKrw"), result.baseline().variableNeedKrw());
        assertEquals(amount(example, "upperKrw"), result.upper().variableNeedKrw());
        assertEquals(amount(example, "upperGapKrw"),
                result.upper().newLivingNeedKrw() - result.baseline().newLivingNeedKrw());
    }

    @Test
    @DisplayName("평균에 원 미만 금액이 있으면 가능한 최소 정수 원으로 올림한다")
    void meanUsesCeilingAtWonBoundary() throws Exception {
        var example = resource("policy/cashflow-mean-max-v1.json");
        var amounts = new ArrayList<Long>();
        for (Object v : (List<?>) example.get("completedVariableKrw"))
            amounts.add(((Number) v).longValue());
        amounts.set(0, amounts.getFirst() + 1L);
        var result = calculator.calculate(input(Long.MAX_VALUE,
                List.of(new Account("salary", 0L, List.of())),
                cycles(amounts), List.of(), 0L, List.of()));
        // 별도 독립 금융 기대값을 만들지 않고 올림의 수학적 경계만 검증한다.
        long sum = amounts.stream().mapToLong(Long::longValue).sum();
        long mean = result.baseline().variableNeedKrw();
        assertTrue(mean * 3 >= sum);
        assertTrue((mean - 1) * 3 < sum);
    }

    @Test
    @DisplayName("검증된 소비 계획으로 다시 계산하고 고객 답변 근거를 보존한다")
    void confirmedCustomerPlanRecalculates() throws Exception {
        // TODO: 기대값 팀 확인 필요 — 정책 설명 예제이며 #58 독립 기대값이 아니다.
        var example = resource("policy/cashflow-mean-max-v1.json");
        var accounts = List.of(new Account("salary", 0L, List.of()));
        var in = input(Long.MAX_VALUE, accounts, cycles((List<?>) example.get("completedVariableKrw")),
                List.of(), 0L, List.of());
        long chosen = ((Number) ((List<?>) example.get("completedVariableKrw")).getFirst()).longValue();
        var result = calculator.calculate(in, Optional.of(new ConfirmedVariablePlan(chosen, List.of("ev-customer"))));
        assertFalse(result.unresolved());
        assertEquals(chosen, result.baseline().variableNeedKrw());
        assertEquals(amount(example, "upperKrw"), result.upper().variableNeedKrw());
        assertTrue(result.baseline().evidenceIds().contains("ev-customer"));
        // 답을 모르는 경우는 0원으로 해석하지 않고 기본 정책을 적용한다.
        assertEquals(amount(example, "baselineKrw"), calculator.calculate(in, Optional.empty()).baseline().variableNeedKrw());
    }

    @Test
    @DisplayName("관측된 낮은 소비액의 조건부 전망은 공통 평균·최대와 필수 대출을 바꾸지 않는다")
    void conditionalReductionIsSeparateAndRespectsFloor() {
        // TODO: 기대값 팀 확인 필요 — 합성 경계 테스트이며 #58 독립 기대값이 아니다.
        var accounts=List.of(new Account("salary",0L,List.of("ev-account")));
        var history=cycles(List.of(200L,300L,400L));
        var flows=List.of(flow("fixed","salary",1,Kind.FIXED_LIVING,100L,0L,0L),
                flow("planned","salary",3,Kind.VARIABLE_LIVING,100L,0L,0L),
                flow("loan","salary",5,Kind.LOAN,50L,0L,0L));
        var in=input(1000L,accounts,history,flows,50L,List.of());
        var result=calculator.calculate(in);
        var reduction=result.reduction();
        assertNotNull(reduction);
        assertEquals(300L,reduction.maintainedTotalKrw());
        assertEquals(200L,reduction.reducedTotalKrw());
        assertEquals("conditional",reduction.scenario().certainty());
        assertEquals(350L,result.baseline().newLivingNeedKrw());
        assertEquals(250L,reduction.scenario().newLivingNeedKrw());
        assertEquals(450L,result.upper().newLivingNeedKrw());
        assertEquals(50L,result.baseline().mandatoryNeedKrw()-result.baseline().newLivingNeedKrw());
        assertEquals(50L,reduction.scenario().mandatoryNeedKrw()-reduction.scenario().newLivingNeedKrw());
        assertNull(calculator.calculate(input(1000L,accounts,history,flows,101L,List.of())).reduction());
        assertNull(calculator.calculate(input(1000L,accounts,cycles(List.of(200L,200L,200L)),flows,0L,List.of())).reduction());
        assertNull(calculator.calculate(in,Optional.of(new ConfirmedVariablePlan(300L,List.of("ev-customer")))).reduction());
    }

    @Test
    @DisplayName("이미 사용한 급여와 기납부 금액을 잔여 원금에서 두 번 차감하지 않는다")
    void remainingPrincipalOnlyFundsOutstandingObligations() {
        // TODO: 기대값 팀 확인 필요 — 독립 정상 시연 정답이 아닌 합성 경계.
        // 입금 1,300 - 이미 사용 400 = 선택 가능한 900. 남은 의무만 배정한다.
        var flows = List.of(flow("partial-rent","salary",1,Kind.FIXED_LIVING,300L,100L,0L),
                flow("paid-card","salary",2,Kind.CARD,200L,200L,0L),
                flow("partial-loan","salary",28,Kind.LOAN,250L,50L,0L));
        var result = calculator.calculate(input(900L,List.of(new Account("salary",0L,List.of("ev-account"))),
                cycles(List.of(100L,200L,300L)),flows,50L,List.of()));
        assertFalse(result.unresolved());
        assertEquals(150L,result.baseline().variableNeedKrw());
        assertEquals(350L,result.baseline().newLivingNeedKrw());
        assertEquals(550L,result.baseline().mandatoryNeedKrw());
        assertEquals(0L,result.baseline().budgetShortfallKrw());
        assertEquals(NEXT.minusDays(1),result.baseline().dailyBalances().getLast().day());
        var outside = flow("next-cycle","salary",29,Kind.FIXED_LIVING,100L,0L,0L);
        assertThrows(IllegalStateException.class, () -> calculator.calculate(input(900L,
                List.of(new Account("salary",0L,List.of("ev-account"))),cycles(List.of(100L,200L,300L)),
                List.of(outside),50L,List.of())));
    }

    @Test
    @DisplayName("현재 주기 사용액을 남은 전망에서 빼고 상단 시나리오는 기준 이상이다")
    void currentSpendingAndUpperScenario() {
        // TODO: 기대값 팀 확인 필요. 금액의 새 기대값 대신 계산 결과 간 단조성만 확인한다.
        var accounts = List.of(new Account("salary", 0L, List.of()));
        var cycles = cycles(List.of(100L, 200L, 300L));
        var before = calculator.calculate(input(1000L, accounts, cycles, List.of(), 0L, List.of()));
        var after = calculator.calculate(input(1000L, accounts, cycles, List.of(), 100L, List.of()));
        assertTrue(after.baseline().newLivingNeedKrw() < before.baseline().newLivingNeedKrw());
        assertEquals(before.baseline().variableNeedKrw() - after.baseline().variableNeedKrw(),
                before.upper().variableNeedKrw() - after.upper().variableNeedKrw());
        assertTrue(after.upper().newLivingNeedKrw() >= after.baseline().newLivingNeedKrw());
    }

    @Test
    @DisplayName("늦은 급여 진입 시 이미 납부한 월세와 적금 및 기사용 생활비를 재배정하지 않는다")
    void lateEntryUsesOnlyOutstandingLivingAndDebt() {
        // TODO: 기대값 팀 확인 필요 — 노션 정책 예시이며 기존 승인 독립 fixture에는 없는 합성 경계.
        // 12/08 확정 정책의 합성 검산: 입금 320만 - 사용 120만 = 잔여 200만.
        // 완료 주기 변동생활비 65만 - 기사용 25만 = 남은 40만.
        // 월세 65만 및 적금 30만은 완료, 대출 50만 + 카드 30만은 미납.
        var asOf = AS_OF.plusDays(15);
        var accounts = List.of(new Account("salary", 0L, List.of("ev-account")));
        var flows = List.of(
                new Flow("paid-rent", "salary", asOf, Kind.FIXED_LIVING,
                        650_000L, 650_000L, 0L, "confirmed", List.of("ev-rent")),
                new Flow("paid-saving", "salary", asOf, Kind.OPTIONAL_SAVING,
                        300_000L, 300_000L, 0L, "confirmed", List.of("ev-saving")),
                new Flow("loan", "salary", asOf.plusDays(3), Kind.LOAN,
                        500_000L, 0L, 0L, "confirmed", List.of("ev-loan")),
                new Flow("card", "salary", asOf.plusDays(5), Kind.CARD,
                        300_000L, 0L, 0L, "confirmed", List.of("ev-card")));
        for (long principal : List.of(1_199_999L, 1_200_000L, 1_200_001L, 2_000_000L)) {
            var result = calculator.calculate(new Input(asOf, NEXT, principal, "salary",
                    asOf.plusDays(1), accounts, cycles(List.of(650_000L, 650_000L, 650_000L)),
                    flows, 250_000L, List.of("ev-current"), false, List.of()));
            assertFalse(result.unresolved());
            assertEquals(400_000L, result.baseline().variableNeedKrw());
            assertEquals(700_000L, result.baseline().newLivingNeedKrw());
            assertEquals(1_200_000L, result.baseline().mandatoryNeedKrw());
            assertEquals(principal == 1_199_999L ? 1L : 0L, result.baseline().budgetShortfallKrw());
            assertEquals(0L, flows.get(1).newRequiredKrw());
        }
    }
}
