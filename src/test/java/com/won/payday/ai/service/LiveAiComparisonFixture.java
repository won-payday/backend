package com.won.payday.ai.service;

import static com.won.payday.ai.service.V5ReservationProjection.row;
import static org.junit.jupiter.api.Assertions.*;

import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.ai.contract.V5WireGuard;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.core.io.ClassPathResource;

/** 기존 독립 합성 수정 회귀의 원천/기대값을 공유한다. P01 후보 또는 실제 AI 생성 결과가 아니다. DB 쓰기 없음. */
final class LiveAiComparisonFixture {
    private LiveAiComparisonFixture() {}
    record Case(AnalysisWorkflow.Prepared input, AnalysisRunStore.RevisionWork revision, LocalDate day) {}

    static Case create(V5JsonSchemaValidator schema,V5WireGuard guard) throws Exception {
        var seed = prepared(schema);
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
        var raw = new java.util.LinkedHashMap<>(securities);
        raw.put("evidence_refs", raw.remove("evidence_ids"));
        var calculations = new java.util.ArrayList<Map<String,Object>>();
        for (var option : List.of(living, cash, securities)) {
            String id = AnalysisCandidateVerifier.strings(option.get("calculation_refs")).getFirst();
            calculations.add(row("request_id", id, "calculation_id", id, "context", context,
                    "status", option == securities ? "CONDITIONAL" : "VERIFIED",
                    "amount_krw", option.get("new_allocation_krw"), "effects", List.of(),
                    "option", option == securities ? raw : null, "forecast", null, "asset_score", null,
                    "blockers", List.of(), "evidence_refs", List.of("e1")));
        }
        var caps = Map.of("account-1", 500L);
        var admitted = AnalysisFinancialInputs.admissibleOptional(securities, calculations, context, caps, 500L, 10);
        assertNotNull(admitted);
        var rules = List.of(AnalysisFinancialInputs.rule(living), AnalysisFinancialInputs.rule(cash),
                AnalysisFinancialInputs.rule(admitted));
        var request = new V5RequestAssembler.Request("common.analyze", seed.scope().runId().toString(), 1,
                row("context", context, "server_fact_pack", seed.analyze().payload().get("server_fact_pack"),
                        "calculation_results", calculations), Set.of("e1"));
        var input = new AnalysisWorkflow.Prepared(seed.scope(), request, 1000L, rules, null, Map.of(), List.of(), caps);
        var original = new AnalysisCandidateVerifier(guard).verify(seed.scope(), "pudding", context,
                row("type", "PLAN", "payload", row("items", List.of(
                        row("category","LIVING_RESERVE","amount_krw",500L,"account_ref","account-1","execution_day",null,"evidence_ids",List.of("e1")),
                        row("category","EXTRA_CASH_RESERVE","amount_krw",200L,"account_ref","account-1","execution_day",null,"evidence_ids",List.of("e1")),
                        row("category","SECURITIES_DEPOSIT","amount_krw",300L,"account_ref","account-1","execution_day",0L,"evidence_ids",List.of("e1"))),
                        "premises",List.of(),"benefit","합성","tradeoff","합성","evidence_ids",List.of("e1"))),
                1000L, rules, Set.of("e1"), Map.of(), caps);
        var day = seed.scope().asOf().toLocalDate();
        var card = AnalysisCandidateVerifier.publicCard(original, day);
        var lines = AnalysisCandidateVerifier.rows(card.get("lines"));
        var livingLine = lines.getFirst();
        var cashLine = lines.get(1);
        var securitiesLine = lines.get(2);
        var work = new AnalysisRunStore.Work(new AnalysisRunStore.Lease(1,seed.scope().runId(),1,1,UUID.randomUUID()),
                1,1000L,UUID.randomUUID(),null,null);
        var edit = new com.won.payday.ai.dto.AnalysisRunDtos.EditInput(0,1,1,List.of(
                new com.won.payday.ai.dto.AnalysisRunDtos.EditLine((String)cashLine.get("lineId"),300L,null),
                new com.won.payday.ai.dto.AnalysisRunDtos.EditLine((String)securitiesLine.get("lineId"),200L,day)));
        UUID candidateId = UUID.fromString((String)card.get("candidateId"));
        var revision = new AnalysisRunStore.RevisionWork(work,2,candidateId,edit,original,lines);
        return new Case(input,revision,day);
    }

    static AnalysisWorkflow.Prepared prepared(V5JsonSchemaValidator schema) throws Exception {
        return prepared(schema, 1000);
    }

    /** API 후보 조회의 원금 하한 경계에도 같은 합성 형식을 사용한다. 기존 1,000원 독립 사례는 유지한다. */
    static AnalysisWorkflow.Prepared prepared(V5JsonSchemaValidator schema, int budget) throws Exception {
        var scope = new V5RequestAssembler.Scope(1, UUID.randomUUID(), 1, OffsetDateTime.parse("2026-12-03T09:00:00+09:00"));
        var fixture = schema.readObject(new ClassPathResource("fixtures/ai/personas-v5/shape/wire-fact-pack-response.json")
                .getContentAsString(StandardCharsets.UTF_8));
        var facts = V5RequestAssembler.object(fixture.get("payload"));
        if (budget != 1000) V5RequestAssembler.object(facts.get("facts")).put("allocation_budget_krw", budget);
        var context = row("run_id", scope.runId().toString(), "snapshot_id", "shape-test", "revision", 1,
                "data_version", 1, "contract_version", "5.0.0-review", "calculation_policy_version", "test",
                "score_policy_version", "test", "currency", "KRW", "rate_unit", "DECIMAL_RATIO", "tax_basis", "UNKNOWN",
                "timezone", "Asia/Seoul", "next_payday", 10, "comparison_end_day", 30);
        var evidence = Set.of("e1");
        facts.put("evidence_ids", List.of("e1"));
        var option = row("option_id", "o1", "purpose", "LIVING_RESERVE", "account_ref", "account-1",
                "existing_funding", List.of(), "conditions", List.of(), "calculation_refs", List.of("calc-1"),
                "evidence_ids", List.of("e1"));
        var rule = new AnalysisCandidateVerifier.Rule(new V5WireGuard.AllowedOptionRange("o1", null, "LIVING_RESERVE", "account-1", null,
                null, budget, budget, 1, null, evidence), option, true);
        var analyze = new V5RequestAssembler.Request("common.analyze", scope.runId().toString(), 1,
                row("context", context, "server_fact_pack", facts, "calculation_results", List.of(row("calculation_id", "calc-1", "request_id", "calc-1", "context", context, "status", "VERIFIED", "amount_krw", budget, "effects", List.of(), "option", null, "forecast", null, "asset_score", null, "blockers", List.of(), "evidence_refs", List.of("e1")))), evidence);
        return new AnalysisWorkflow.Prepared(scope, analyze, budget, List.of(rule), null, Map.of(), List.of());
    }

}
