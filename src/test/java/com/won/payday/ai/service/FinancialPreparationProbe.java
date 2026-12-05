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

    /** 실제 격리 원천과 계산 규칙에서 두 검산 가능한 선택지를 생성한다. 실제 모델 호출은 없다. */
    public static com.won.payday.ai.dto.AnalysisRunDtos.Question pauseVerifiedQuestion(ApplicationContext context,
            AnalysisRunStore store, AnalysisRunStore.Lease lease) {
        var loaded=context.getBean(AnalysisFinancialInputs.class).load(store.work(lease));
        var input=java.util.Objects.requireNonNull(loaded.prepared(),"실제 금융 준비 필요");
        var guard=context.getBean(com.won.payday.ai.contract.V5WireGuard.class);
        var fields=V5RequestAssembler.object(input.analyze().payload().get("context"));
        var proofs=AnalysisQuestionPolicy.feasible(guard,input.scope(),fields,input.rules(),input.existingFunds(),
                input.optionalAccountCaps(),input.analyze().evidenceIds(),input.budget());
        org.junit.jupiter.api.Assertions.assertTrue(proofs.size()>=2,"검산 가능한 실제 선택지 두 개 필요");
        var amounts=proofs.keySet().stream().sorted().toList();
        var evidence=proofs.get(amounts.getFirst()).stream().sorted().toList();
        var response=new V5ModelGateway.WireResult("test-question","common","analyze",V5ReservationProjection.row(
                "type","QUESTION","payload",V5ReservationProjection.row("question_id","model-question",
                "context",AnalysisQuestionPolicy.TOPIC,"question","모의 원문","scope","global_constraint",
                "choices",List.of(
                    V5ReservationProjection.row("label","첫 선택","value",amounts.getFirst(),"effect","모의"),
                    V5ReservationProjection.row("label","둘째 선택","value",amounts.getLast(),"effect","모의")),
                "evidence_ids",evidence)));
        var pending=AnalysisQuestionPolicy.accept(guard,input,input.analyze(),response,loaded.syncId());
        org.junit.jupiter.api.Assertions.assertTrue(store.pauseQuestion(lease,loaded.syncId(),loaded.aliases(),pending));
        return pending.question();
    }

    public static Map<String,Object> resumedPayload(ApplicationContext context, AnalysisRunStore store,
                                                    AnalysisRunStore.Lease lease) {
        var loaded=context.getBean(AnalysisFinancialInputs.class).load(store.work(lease));
        return java.util.Objects.requireNonNull(loaded.prepared()).analyze().payload();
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
