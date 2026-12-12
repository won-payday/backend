package com.won.payday.ai.service;

import static com.won.payday.ai.service.V5ReservationProjection.row;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.ai.contract.V5WireGuard;
import com.won.payday.ai.dto.AnalysisRunDtos.EditInput;
import com.won.payday.ai.dto.AnalysisRunDtos.EditLine;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 두지 분할안(추가 여유금 + 당일 증권계좌 일부 입금)의 서버 재검산 회귀.
 * 합성 1,000원 원금·검산 범위만 사용한다. 실제 모델 응답이나 시연 기대값이 아니다.
 */
class SecuritiesDepositSplitTest {
    private final V5JsonSchemaValidator schema = new V5JsonSchemaValidator();
    private final V5WireGuard guard = new V5WireGuard(schema);
    private final AnalysisCandidateVerifier verifier = new AnalysisCandidateVerifier(guard);
    private final V5RequestAssembler assembler = new V5RequestAssembler(schema, guard, new V5InputProjection(schema, guard),
            mock(V5ReservationProjection.class));

    private record Setup(AnalysisWorkflow.Prepared input, Map<String,Object> context, List<AnalysisCandidateVerifier.Rule> rules,
                         List<Map<String,Object>> calculations, Map<String,Object> admittedSecurities, Map<String,Long> caps) {}

    /** 필수 생활비 500원, 추가 여유금 1~500원, 당일 증권 입금 검산 범위 1~300원(서버 정확 옵션 300원). */
    private Setup setup(long cap) throws Exception {
        var seed = LiveAiComparisonFixture.prepared(schema);
        var context = V5RequestAssembler.object(seed.analyze().payload().get("context"));
        var living = AnalysisFinancialInputs.option("LIVING_RESERVE", "account-1", 500L, 500L, List.of("e1"));
        var cash = AnalysisFinancialInputs.option("EXTRA_CASH_RESERVE", "account-1", 500L, 1L, List.of("e1"));
        var securities = AnalysisFinancialInputs.option("SECURITIES_DEPOSIT", "account-1", 300L, 1L, List.of("e1"));
        securities.put("target_ref", "securities-1");
        securities.put("alternative_group", "securities-1");
        securities.put("execution_total_krw", 300L);
        securities.put("execution_day", 0L);
        securities.put("validation_status", "CONDITIONAL");
        securities.put("certainty", "conditional");
        securities.put("conditions", List.of("실행 전 잔액 확인"));
        var raw = new LinkedHashMap<>(securities);
        raw.put("evidence_refs", raw.remove("evidence_ids"));
        var calculations = new ArrayList<Map<String,Object>>();
        for (var option : List.of(living, cash, securities)) {
            String id = AnalysisCandidateVerifier.strings(option.get("calculation_refs")).getFirst();
            calculations.add(row("request_id", id, "calculation_id", id, "context", context,
                    "status", option == securities ? "CONDITIONAL" : "VERIFIED",
                    "amount_krw", option.get("new_allocation_krw"), "effects", List.of(),
                    "option", option == securities ? raw : null, "forecast", null, "asset_score", null,
                    "blockers", List.of(), "evidence_refs", List.of("e1")));
        }
        var caps = Map.of("account-1", cap);
        var admitted = AnalysisFinancialInputs.admissibleOptional(securities, calculations, context,
                Map.of("account-1", 500L), 500L, 10);
        assertNotNull(admitted);
        var rules = List.of(AnalysisFinancialInputs.rule(living), AnalysisFinancialInputs.rule(cash),
                AnalysisFinancialInputs.rule(admitted));
        var request = new V5RequestAssembler.Request("common.analyze", seed.scope().runId().toString(), 1,
                row("context", context, "server_fact_pack", seed.analyze().payload().get("server_fact_pack"),
                        "calculation_results", calculations), Set.of("e1"));
        var input = new AnalysisWorkflow.Prepared(seed.scope(), request, 1000L, rules, null, Map.of(), List.of(), caps);
        return new Setup(input, context, rules, calculations, admitted, caps);
    }

    private static Map<String,Object> splitPlan(long cash, long securities, long day) {
        return row("type", "PLAN", "payload", row("items", List.of(
                row("category","LIVING_RESERVE","amount_krw",500L,"account_ref","account-1","execution_day",null,"evidence_ids",List.of("e1")),
                row("category","EXTRA_CASH_RESERVE","amount_krw",cash,"account_ref","account-1","execution_day",null,"evidence_ids",List.of("e1")),
                row("category","SECURITIES_DEPOSIT","amount_krw",securities,"account_ref","account-1","execution_day",day,"evidence_ids",List.of("e1"))),
                "premises", List.of(), "benefit", "합성", "tradeoff", "합성", "evidence_ids", List.of("e1")));
    }

    private Map<String,Object> verifySplit(Setup s, Map<String,Object> plan) {
        var rules = SecuritiesDepositSplit.rulesForPlan(schema, s.context(), plan, s.rules(), s.caps(), 1000L, s.calculations());
        return verifier.verify(s.input().scope(), "dooji", s.context(), plan, 1000L, rules, Set.of("e1"), Map.of(), s.caps());
    }

    @Test
    @DisplayName("두지 준비 자료에만 당일 증권 입금의 검산 범위를 공개하고 최댓값은 서버 정확 금액을 넘지 않는다")
    void exposesVerifiedRangeOnly() throws Exception {
        var s = setup(500L);
        var facts = row("options", List.of(s.admittedSecurities()));
        var exposed = SecuritiesDepositSplit.exposeRanges(facts, s.rules(), s.calculations());
        var range = V5RequestAssembler.object(AnalysisCandidateVerifier.rows(exposed.get("options")).getFirst().get("amount_range"));
        assertEquals(List.of(1L, 300L, 1L), List.of(AnalysisCandidateVerifier.amount(range.get("min_krw")),
                AnalysisCandidateVerifier.amount(range.get("max_krw")), AnalysisCandidateVerifier.amount(range.get("step_krw"))));
        // 원래 서버 옵션은 변경하지 않는다.
        var original = V5RequestAssembler.object(s.admittedSecurities().get("amount_range"));
        assertEquals(300L, AnalysisCandidateVerifier.amount(original.get("min_krw")));
    }

    @Test
    @DisplayName("추가 여유금 300원과 당일 증권 입금 200원 분할안을 재검산해 VALID 후보로 만든다")
    void splitCandidateIsRecalculated() throws Exception {
        var s = setup(500L);
        var plan = splitPlan(300L, 200L, 0L);
        // 기존 정확 옵션(300원)만으로는 거절되던 분할안이다.
        assertThrows(V5WireGuard.PlanRejected.class, () -> verifier.verify(s.input().scope(), "dooji", s.context(), plan,
                1000L, s.rules(), Set.of("e1"), Map.of(), s.caps()));
        var checked = verifySplit(s, plan);
        assertEquals("VALID", checked.get("validation_status"));
        var items = AnalysisCandidateVerifier.rows(V5RequestAssembler.object(checked.get("candidate")).get("items"));
        var securities = items.stream().filter(i -> "SECURITIES_DEPOSIT".equals(i.get("purpose"))).findFirst().orElseThrow();
        assertEquals(200L, AnalysisCandidateVerifier.amount(securities.get("new_allocation_krw")));
        assertEquals(200L, AnalysisCandidateVerifier.amount(securities.get("execution_total_krw")));
        assertEquals("opt-SECURITIES_DEPOSIT", securities.get("option_id"));
        var cash = items.stream().filter(i -> "EXTRA_CASH_RESERVE".equals(i.get("purpose"))).findFirst().orElseThrow();
        assertEquals(300L, AnalysisCandidateVerifier.amount(cash.get("new_allocation_krw")));
        assertEquals(1000L, items.stream().mapToLong(i -> AnalysisCandidateVerifier.amount(i.get("new_allocation_krw"))).sum());
    }

    @Test
    @DisplayName("다른 실행일·계좌 한도 초과 분할안은 재검산하지 않고 기존처럼 거절한다")
    void invalidSplitStaysRejected() throws Exception {
        var s = setup(500L);
        assertThrows(V5WireGuard.PlanRejected.class, () -> verifySplit(s, splitPlan(300L, 200L, 1L)));
        var capped = setup(150L);
        assertThrows(V5WireGuard.PlanRejected.class, () -> verifySplit(capped, splitPlan(300L, 200L, 0L)));
    }

    @Test
    @DisplayName("분할 원안의 최종 적용 재검산과 수정 비교가 원안 금액을 유지하며 통과한다")
    void splitOriginalPassesRevalidationAndComparison() throws Exception {
        var s = setup(500L);
        var original = verifySplit(s, splitPlan(300L, 200L, 0L));
        var day = s.input().scope().asOf().toLocalDate();
        var lines = AnalysisCandidateVerifier.rows(AnalysisCandidateVerifier.publicCard(original, day).get("lines"));
        var candidateId = UUID.fromString((String) V5RequestAssembler.object(original.get("candidate")).get("plan_id"));
        var work = new AnalysisRunStore.Work(new AnalysisRunStore.Lease(1, s.input().scope().runId(), 1, 1, UUID.randomUUID()),
                1, 1000L, UUID.randomUUID(), null, null);
        var revision = new AnalysisRevisionWorkflow(assembler, guard, verifier);

        var applied = revision.revalidateOriginal(s.input(),
                new AnalysisRunStore.RevisionWork(work, 2, candidateId, new EditInput(0, 1, 1, List.of()), original, lines));
        assertTrue(applied.impact().executable());
        assertEquals(lines, applied.impact().original());

        var securitiesLine = lines.stream().filter(l -> "SECURITIES_DEPOSIT".equals(l.get("purpose"))).findFirst().orElseThrow();
        var cashLine = lines.stream().filter(l -> "EXTRA_CASH_RESERVE".equals(l.get("purpose"))).findFirst().orElseThrow();
        var edit = new EditInput(0, 1, 1, List.of(new EditLine((String) cashLine.get("lineId"), 400L, null),
                new EditLine((String) securitiesLine.get("lineId"), 100L, day)));
        var compared = revision.compare(s.input(),
                new AnalysisRunStore.RevisionWork(work, 2, candidateId, edit, original, lines), () -> false,
                request -> { throw new IllegalStateException("AI 호출 금지"); });
        assertTrue(compared.impact().executable());
        assertNotNull(compared.impact().previewId());
        assertEquals(List.of(500L, 400L, 100L), compared.impact().edited().stream()
                .map(line -> AnalysisCandidateVerifier.amount(line.get("amountKrw"))).toList());
    }
}
