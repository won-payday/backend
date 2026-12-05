package com.won.payday.ai.service;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationContext;

/** 격리 통합 테스트 전용: 실제 금융 준비 서비스 호출, 모델/실행 호출 없음. */
public final class FinancialPreparationProbe {
    private FinancialPreparationProbe() {}

    public record Result(Map<String,Object> fact, Long shortfallKrw, Integer nextPaydayOffset,
                         Map<String,Object> analyzePayload, List<Map<String,Object>> preparePayloads) {}

    // 만료 작업권이 publish 경계에서 무시되는지 검증하는 빈 결과. 유효 작업의 성공 후보를 뜻하지 않는다.
    public static void publishEmpty(AnalysisRunStore store, AnalysisRunStore.Lease lease, String syncId) {
        store.publish(lease, syncId, null, new AnalysisWorkflow.Published(syncId, lease.revision(),
                java.time.OffsetDateTime.parse("2026-11-25T12:00:00+09:00"), java.util.List.of(), java.util.List.of()));
    }

    public static Map<String,Object> prepare(ApplicationContext context, long owner, long deposit, long principal) {
        return inspect(context, owner, deposit, principal).fact();
    }

    public static Result inspect(ApplicationContext context, long owner, long deposit, long principal) {
        var lease = new AnalysisRunStore.Lease(owner, UUID.randomUUID(), 1L, 1L, UUID.randomUUID());
        var work = new AnalysisRunStore.Work(lease, deposit, principal, UUID.randomUUID(), null, null);
        var result = context.getBean(AnalysisFinancialInputs.class).load(work);
        var fact = result.prepared() == null ? null
                : V5RequestAssembler.object(result.prepared().analyze().payload().get("server_fact_pack"));
        var contextFields = result.prepared() == null ? null
                : V5RequestAssembler.object(result.prepared().analyze().payload().get("context"));
        Integer nextPaydayOffset = contextFields == null ? null : ((Number) contextFields.get("next_payday")).intValue();
        var prepared = result.prepared();
        var payload = prepared == null ? null : prepared.analyze().payload();
        var rolePayloads = prepared == null ? List.<Map<String,Object>>of() : AnalysisWorkflow.SEATS.stream()
                .map(role -> context.getBean(V5RequestAssembler.class).prepare(prepared.scope(), role, contextFields, fact,
                        prepared.answers(), AnalysisCandidateVerifier.rows(payload.get("calculation_results")),
                        null, prepared.analyze().evidenceIds()).payload()).toList();
        return new Result(fact, result.shortfall() == null ? null : result.shortfall().amountKrw(), nextPaydayOffset,
                payload, rolePayloads);
    }
}
