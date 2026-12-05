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

    /** 실제 조회·금융 준비 → 모의 공통 모델 QUESTION → 서버 검산 → 세션 대기 전이를 검증한다. */
    public static com.won.payday.ai.dto.AnalysisRunDtos.Question pauseVariableQuestion(ApplicationContext context,
            AnalysisRunStore store,AnalysisRunStore.Lease lease) {
        var work=java.util.Objects.requireNonNull(store.work(lease));
        var loaded=context.getBean(AnalysisFinancialInputs.class).load(work);
        var prepared=java.util.Objects.requireNonNull(loaded.prepared());
        var cash=V5RequestAssembler.object(prepared.analyze().payload().get("cashflow"));
        var choices=AnalysisCandidateVerifier.rows(cash.get("variable_plan_choices"));
        org.junit.jupiter.api.Assertions.assertEquals(2,choices.size());
        var proposed=new V5ModelGateway.WireResult("variable-question-test","common","analyze",
                V5ReservationProjection.row("type","QUESTION","payload",V5ReservationProjection.row(
                        "question_id","model-variable","context",VariableSpendingQuestion.TOPIC,
                        "question","모델 원문 비공개","scope","global_constraint",
                        "choices",choices.stream().map(c->V5ReservationProjection.row("label","모델 선택",
                                "value",c.get("total_variable_krw"),"effect","모델 효과")).toList(),
                        "evidence_ids",choices.getFirst().get("evidence_ids"))));
        var workflow=context.getBean(AnalysisWorkflow.class);
        var waiting=org.junit.jupiter.api.Assertions.assertThrows(AnalysisQuestionState.Waiting.class,
                ()->workflow.run(prepared,loaded.syncId(),work.meeting(),request->{
                    org.junit.jupiter.api.Assertions.assertEquals("common.analyze",request.key());
                    if (work.meeting()!=null) {
                        org.junit.jupiter.api.Assertions.assertTrue(AnalysisCandidateVerifier.rows(request.payload().get("calculation_results"))
                                .stream().anyMatch(c->"checkpoint-test-cashflow".equals(c.get("request_id"))));
                    }
                    return proposed;
                },()->{},ignored->{}));
        org.junit.jupiter.api.Assertions.assertTrue(store.pauseQuestion(lease,loaded.syncId(),loaded.aliases(),waiting.pending()));
        return waiting.pending().question();
    }

    /** #109 실제 금융 원천의 새 공통 분석에서 모델 호출 전에 질문을 발급하는지 확인한다. */
    public static com.won.payday.ai.dto.AnalysisRunDtos.Question pausePriorityVariableQuestion(ApplicationContext context,
            AnalysisRunStore store,AnalysisRunStore.Lease lease) {
        var work=java.util.Objects.requireNonNull(store.work(lease));
        var loaded=context.getBean(AnalysisFinancialInputs.class).load(work);
        var prepared=java.util.Objects.requireNonNull(loaded.prepared());
        var waiting=org.junit.jupiter.api.Assertions.assertThrows(AnalysisQuestionState.Waiting.class,
                ()->context.getBean(AnalysisWorkflow.class).run(prepared,loaded.syncId(),work.meeting(),
                        request->{throw new AssertionError("공통 소비계획 질문보다 먼저 모델을 호출하면 안 됨");},
                        ()->{},ignored->{}));
        org.junit.jupiter.api.Assertions.assertTrue(store.pauseQuestion(lease,loaded.syncId(),loaded.aliases(),waiting.pending()));
        return waiting.pending().question();
    }

    public static List<Map<String,Object>> resumedRolePayloads(ApplicationContext context,AnalysisRunStore store,
                                                              AnalysisRunStore.Lease lease) {
        var prepared=java.util.Objects.requireNonNull(context.getBean(AnalysisFinancialInputs.class).load(store.work(lease)).prepared());
        var payload=prepared.analyze().payload();
        var fields=V5RequestAssembler.object(payload.get("context"));
        var facts=V5RequestAssembler.object(payload.get("server_fact_pack"));
        return AnalysisWorkflow.SEATS.stream().map(role->context.getBean(V5RequestAssembler.class).prepare(
                prepared.scope(),role,fields,facts,prepared.answers(),
                AnalysisCandidateVerifier.rows(payload.get("calculation_results")),null,prepared.analyze().evidenceIds()).payload()).toList();
    }

    /** 실제 Java CASHFLOW 결과를 세션에 저장한다. 모델 호출 대신 검산 요청 형식만 합성한다. */
    public static AnalysisRunStore.Lease saveCommonCalculation(ApplicationContext context,AnalysisRunStore store,
                                                               AnalysisRunStore.Lease lease) {
        var loaded=context.getBean(AnalysisFinancialInputs.class).load(store.work(lease));
        var prepared=java.util.Objects.requireNonNull(loaded.prepared());
        var request=prepared.analyze();
        var facts=V5RequestAssembler.object(request.payload().get("server_fact_pack"));
        var forecast=AnalysisCandidateVerifier.rows(facts.get("forecasts")).stream()
                .filter(f->"baseline".equals(f.get("scenario_id"))).findFirst().orElseThrow();
        var evidence=AnalysisCandidateVerifier.strings(forecast.get("evidence_ids"));
        var response=new V5ModelGateway.WireResult("checkpoint-test-cashflow","common","analyze",
                V5ReservationProjection.row("type","CALC","payload",V5ReservationProjection.row(
                        "operation","CASHFLOW","inputs",V5ReservationProjection.row("scenario_id","baseline"),
                        "evidence_ids",evidence)));
        var step=prepared.calculationPort().calculate(request,response,
                AnalysisCandidateVerifier.rows(request.payload().get("calculation_results")),java.util.Set.of(),2);
        org.junit.jupiter.api.Assertions.assertEquals(V5Continuation.CalculationAction.RESUME,step.action());
        var saved=AnalysisCalcCheckpoint.capture(request,step.calculations(),step.seenSignatures(),step.remainingCorrections(),1,false);
        var draft=new AnalysisWorkflow.Draft(loaded.syncId(),lease.revision(),prepared.scope().asOf(),List.of(),List.of(),List.of())
                .withCalculation(request.key(),saved);
        return store.checkpoint(lease,loaded.aliases(),draft);
    }

    public static long restoreCommonCalculation(ApplicationContext context,AnalysisRunStore store,
                                                 AnalysisRunStore.Lease lease) {
        var work=store.work(lease);
        var loaded=context.getBean(AnalysisFinancialInputs.class).load(work);
        var request=java.util.Objects.requireNonNull(loaded.prepared()).analyze();
        var saved=work.meeting().calculations().get(request.key());
        org.junit.jupiter.api.Assertions.assertEquals(1,saved.steps());
        var last=AnalysisCalcCheckpoint.restore(request,saved).getLast();
        org.junit.jupiter.api.Assertions.assertEquals("checkpoint-test-cashflow",last.get("request_id"));
        return AnalysisCandidateVerifier.amount(last.get("amount_krw"));
    }

    /** 합성 종료 표지로 DB의 명시 재시도와 작업권 교체 경계를 검증한다. 금융 기대값은 바꾸지 않는다. */
    public static AnalysisRunStore.Lease markCommonCalculationBlocked(AnalysisRunStore store, AnalysisRunStore.Lease lease) {
        var work=java.util.Objects.requireNonNull(store.work(lease));
        var draft=java.util.Objects.requireNonNull(work.meeting());
        var saved=java.util.Objects.requireNonNull(draft.calculations().get("common.analyze"));
        var terminal=new AnalysisCalcCheckpoint(saved.baseHash(),saved.additional(),saved.signatures(),
                saved.remainingCorrections(),saved.steps(),true);
        return store.checkpoint(lease,work.aliases(),draft.withCalculation("common.analyze",terminal));
    }

    public static boolean hasCommonCalculation(AnalysisRunStore store, AnalysisRunStore.Lease lease) {
        var work=java.util.Objects.requireNonNull(store.work(lease));
        return work.meeting()!=null && work.meeting().calculations().containsKey("common.analyze");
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
