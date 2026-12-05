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
        var loaded=context.getBean(AnalysisFinancialInputs.class).load(store.work(lease));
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
                ()->workflow.run(prepared,loaded.syncId(),null,request->{
                    org.junit.jupiter.api.Assertions.assertEquals("common.analyze",request.key());
                    return proposed;
                },()->{},ignored->{}));
        org.junit.jupiter.api.Assertions.assertTrue(store.pauseQuestion(lease,loaded.syncId(),loaded.aliases(),waiting.pending()));
        return waiting.pending().question();
    }

    /** 실제 격리 금융 옵션으로 역할 질문을 만들고 다른 두 후보까지 체크포인트에 저장한다. */
    public static com.won.payday.ai.dto.AnalysisRunDtos.Question pauseInvestmentQuestion(ApplicationContext context,
            AnalysisRunStore store, AnalysisRunStore.Lease lease) {
        var loaded=context.getBean(AnalysisFinancialInputs.class).load(store.work(lease));
        var input=java.util.Objects.requireNonNull(loaded.prepared());
        var optional=input.rules().stream().filter(r->!r.required() && r.limits()!=null
                && "SECURITIES_DEPOSIT".equals(r.limits().category())
                && r.limits().minKrw()==r.limits().maxKrw()).findFirst().orElseThrow(
                    ()->new AssertionError("검증된 추가 증권 입금 옵션 필요"));
        var current=new java.util.concurrent.atomic.AtomicReference<>(lease);
        var workflow=context.getBean(AnalysisWorkflow.class);
        var waiting=org.junit.jupiter.api.Assertions.assertThrows(AnalysisQuestionState.Waiting.class,
                ()->workflow.run(input,loaded.syncId(),null,request->{
                    if("common.analyze".equals(request.key()))
                        return new V5ModelGateway.WireResult("common","common","analyze",
                                V5ReservationProjection.row("type","FACT_PACK","payload",request.payload().get("server_fact_pack")));
                    if("dooji.prepare".equals(request.key()))
                        return new V5ModelGateway.WireResult("investment-question","dooji","prepare",
                            V5ReservationProjection.row("type","QUESTION","payload",V5ReservationProjection.row(
                                "question_id","model-only","context",RoleAllocationQuestion.INVESTMENT,
                                "question","모델 원문 비공개","scope","local_preference","choices",List.of(
                                    V5ReservationProjection.row("label","미선택","value",0L,"effect","모의"),
                                    V5ReservationProjection.row("label","선택","value",optional.limits().maxKrw(),"effect","모의")),
                                "evidence_ids",optional.limits().evidenceIds().stream().sorted().toList())));
                    return testPlan(input,request.key().split("\\.")[0],null);
                },()->{},draft->current.set(java.util.Objects.requireNonNull(
                        store.checkpoint(current.get(),loaded.aliases(),draft)))));
        org.junit.jupiter.api.Assertions.assertTrue(store.pauseQuestion(current.get(),loaded.syncId(),loaded.aliases(),waiting.pending()));
        return waiting.pending().question();
    }

    /** 실제 세션 복원 후 공통 분석/다른 역할을 재호출하지 않고 두지의 후보만 완성하는지 검증한다. */
    public static void resumeInvestmentQuestion(ApplicationContext context,AnalysisRunStore store,
            AnalysisRunStore.Lease lease,long selected) {
        var work=store.work(lease);
        var before=java.util.Objects.requireNonNull(work.meeting());
        org.junit.jupiter.api.Assertions.assertTrue(before.commonAccepted());
        org.junit.jupiter.api.Assertions.assertEquals(2,before.validated().size());
        var loaded=context.getBean(AnalysisFinancialInputs.class).load(work);
        var input=java.util.Objects.requireNonNull(loaded.prepared());
        var optional=input.rules().stream().filter(r->!r.required() && r.limits()!=null
                && "SECURITIES_DEPOSIT".equals(r.limits().category())
                && r.limits().minKrw()==selected && r.limits().maxKrw()==selected).findFirst().orElseThrow();
        var current=new java.util.concurrent.atomic.AtomicReference<>(lease);
        // 회의 단계는 #21/#90 범위. 그 직전의 검증된 후보 저장까지 실제 업무 흐름으로 확인한다.
        class BeforeMeeting extends RuntimeException {}
        var workflow=context.getBean(AnalysisWorkflow.class);
        org.junit.jupiter.api.Assertions.assertThrows(BeforeMeeting.class,()->workflow.run(input,loaded.syncId(),before,request->{
            if(request.key().endsWith(".open")) throw new BeforeMeeting();
            org.junit.jupiter.api.Assertions.assertEquals("dooji.prepare",request.key());
            org.junit.jupiter.api.Assertions.assertEquals(1,AnalysisCandidateVerifier.rows(request.payload().get("private_answers")).size());
            org.junit.jupiter.api.Assertions.assertTrue(AnalysisCandidateVerifier.rows(request.payload().get("common_answers")).isEmpty());
            org.junit.jupiter.api.Assertions.assertNotNull(request.payload().get("local_context"));
            return testPlan(input,"dooji",optional);
        },()->{},draft->current.set(java.util.Objects.requireNonNull(
                store.checkpoint(current.get(),loaded.aliases(),draft)))));
        var after=store.work(current.get()).meeting();
        org.junit.jupiter.api.Assertions.assertEquals(3,after.validated().size());
        org.junit.jupiter.api.Assertions.assertEquals(before.validated(),after.validated().subList(0,2));
        var candidate=V5RequestAssembler.object(after.validated().getLast().get("candidate"));
        var items=AnalysisCandidateVerifier.rows(candidate.get("items"));
        long actual=items.stream().filter(i->"SECURITIES_DEPOSIT".equals(i.get("purpose"))
                && !AnalysisCandidateVerifier.isScheduledSecurities(i))
                .mapToLong(i->AnalysisCandidateVerifier.amount(i.get("new_allocation_krw"))).sum();
        org.junit.jupiter.api.Assertions.assertEquals(selected,actual);
        org.junit.jupiter.api.Assertions.assertEquals(input.budget(),AnalysisCandidateVerifier.amount(candidate.get("total_new_allocation_krw")));
    }

    /** 공통 평균의 후보와 별도로 두지 절감 전망을 제시하고 다른 두 후보는 실제 체크포인트에 보존한다. */
    public static com.won.payday.ai.dto.AnalysisRunDtos.Question pauseReductionQuestion(ApplicationContext context,
            AnalysisRunStore store, AnalysisRunStore.Lease lease) {
        var loaded=context.getBean(AnalysisFinancialInputs.class).load(store.work(lease));
        var input=java.util.Objects.requireNonNull(loaded.prepared());
        var offer=java.util.Objects.requireNonNull(input.reduction(),"검산된 역할 절감 시나리오 필요");
        var current=new java.util.concurrent.atomic.AtomicReference<>(lease);
        var waiting=org.junit.jupiter.api.Assertions.assertThrows(AnalysisQuestionState.Waiting.class,
                ()->context.getBean(AnalysisWorkflow.class).run(input,loaded.syncId(),null,request->{
                    if("common.analyze".equals(request.key()))
                        return new V5ModelGateway.WireResult("common","common","analyze",
                                V5ReservationProjection.row("type","FACT_PACK","payload",request.payload().get("server_fact_pack")));
                    if("dooji.prepare".equals(request.key())) {
                        org.junit.jupiter.api.Assertions.assertNotNull(request.payload().get("local_context"));
                        return new V5ModelGateway.WireResult("reduction-question","dooji","prepare",
                            V5ReservationProjection.row("type","QUESTION","payload",V5ReservationProjection.row(
                                "question_id","model-only","context",DoojiReductionQuestion.TOPIC,
                                "question","모델 원문 비공개","scope","local_preference","choices",offer.choices(),
                                "evidence_ids",offer.evidence())));
                    }
                    org.junit.jupiter.api.Assertions.assertNull(request.payload().get("local_context"));
                    return testPlan(input,request.key().split("\\.")[0],null);
                },()->{},draft->current.set(java.util.Objects.requireNonNull(
                        store.checkpoint(current.get(),loaded.aliases(),draft)))));
        org.junit.jupiter.api.Assertions.assertTrue(store.pauseQuestion(current.get(),loaded.syncId(),loaded.aliases(),waiting.pending()));
        return waiting.pending().question();
    }

    public static void resumeReductionQuestion(ApplicationContext context,AnalysisRunStore store,
            AnalysisRunStore.Lease lease,long expectedLiving,long expectedCommonLiving) {
        var work=store.work(lease);var before=java.util.Objects.requireNonNull(work.meeting());
        org.junit.jupiter.api.Assertions.assertEquals(2,before.validated().size());
        var loaded=context.getBean(AnalysisFinancialInputs.class).load(work);
        var input=java.util.Objects.requireNonNull(loaded.prepared());
        var offer=java.util.Objects.requireNonNull(DoojiReductionQuestion.selected(input,"dooji"));
        for(String role:List.of("pudding","wibee","common"))
            org.junit.jupiter.api.Assertions.assertNull(DoojiReductionQuestion.selected(input,role));
        var current=new java.util.concurrent.atomic.AtomicReference<>(lease);
        class BeforeMeeting extends RuntimeException {}
        org.junit.jupiter.api.Assertions.assertThrows(BeforeMeeting.class,()->context.getBean(AnalysisWorkflow.class)
                .run(input,loaded.syncId(),before,request->{
                    if(request.key().endsWith(".open"))throw new BeforeMeeting();
                    org.junit.jupiter.api.Assertions.assertEquals("dooji.prepare",request.key());
                    org.junit.jupiter.api.Assertions.assertEquals(1,AnalysisCandidateVerifier.rows(request.payload().get("private_answers")).size());
                    var facts=V5RequestAssembler.object(V5RequestAssembler.object(request.payload().get("fact_pack")).get("facts"));
                    org.junit.jupiter.api.Assertions.assertEquals(expectedCommonLiving,
                            AnalysisCandidateVerifier.amount(facts.get("baseline_cash_need_krw")));
                    org.junit.jupiter.api.Assertions.assertNotNull(request.payload().get("local_context"));
                    return testPlan(input.budget(),offer.options().rules(),"dooji",null);
                },()->{},draft->current.set(java.util.Objects.requireNonNull(store.checkpoint(current.get(),loaded.aliases(),draft)))));
        var after=store.work(current.get()).meeting();
        org.junit.jupiter.api.Assertions.assertEquals(3,after.validated().size());
        org.junit.jupiter.api.Assertions.assertEquals(before.validated(),after.validated().subList(0,2));
        var candidate=V5RequestAssembler.object(after.validated().getLast().get("candidate"));
        org.junit.jupiter.api.Assertions.assertEquals("dooji_reduction",candidate.get("scenario_id"));
        org.junit.jupiter.api.Assertions.assertFalse(AnalysisCandidateVerifier.strings(candidate.get("conditions")).isEmpty());
        var items=AnalysisCandidateVerifier.rows(candidate.get("items"));
        org.junit.jupiter.api.Assertions.assertEquals(expectedLiving,items.stream().filter(i->"LIVING_RESERVE".equals(i.get("purpose")))
                .mapToLong(i->AnalysisCandidateVerifier.amount(i.get("new_allocation_krw"))).sum());
        org.junit.jupiter.api.Assertions.assertEquals(input.budget(),AnalysisCandidateVerifier.amount(candidate.get("total_new_allocation_krw")));
    }

    private static V5ModelGateway.WireResult testPlan(AnalysisWorkflow.Prepared input,String role,
            AnalysisCandidateVerifier.Rule optional) {
        return testPlan(input.budget(),input.rules(),role,optional);
    }

    private static V5ModelGateway.WireResult testPlan(long budget,List<AnalysisCandidateVerifier.Rule> rules,String role,
            AnalysisCandidateVerifier.Rule optional) {
        var items=new java.util.ArrayList<Map<String,Object>>();
        long remaining=budget;
        for(var rule:rules) if(rule.required() && rule.limits()!=null) {
            long value=rule.limits().minKrw();
            items.add(testItem(rule,value));
            remaining=Math.subtractExact(remaining,value);
        }
        if(optional!=null) {
            items.add(testItem(optional,optional.limits().maxKrw()));
            remaining=Math.subtractExact(remaining,optional.limits().maxKrw());
        }
        if(remaining>0) {
            var cash=rules.stream().filter(r->!r.required() && r.limits()!=null
                    && "EXTRA_CASH_RESERVE".equals(r.limits().category())).findFirst().orElseThrow();
            items.add(testItem(cash,remaining));
        }
        var evidence=new java.util.TreeSet<String>();
        items.forEach(i->evidence.addAll(AnalysisCandidateVerifier.strings(i.get("evidence_ids"))));
        return new V5ModelGateway.WireResult("test-plan",role,"prepare",V5ReservationProjection.row("type","PLAN",
                "payload",V5ReservationProjection.row("items",items,"premises",List.of(),"benefit","검산용",
                    "tradeoff","검산용","evidence_ids",List.copyOf(evidence))));
    }

    private static Map<String,Object> testItem(AnalysisCandidateVerifier.Rule rule,long value) {
        var limit=rule.limits();
        return V5ReservationProjection.row("category",limit.category(),"amount_krw",value,
                "account_ref",limit.accountRef(),"execution_day",limit.executionDay(),
                "evidence_ids",limit.evidenceIds().stream().sorted().toList());
    }

    public static List<Map<String,Object>> resumedRolePayloads(ApplicationContext context,AnalysisRunStore store,
                                                              AnalysisRunStore.Lease lease) {
        var prepared=java.util.Objects.requireNonNull(context.getBean(AnalysisFinancialInputs.class).load(store.work(lease)).prepared());
        var payload=prepared.analyze().payload();
        var fields=V5RequestAssembler.object(payload.get("context"));
        var facts=V5RequestAssembler.object(payload.get("server_fact_pack"));
        return AnalysisWorkflow.SEATS.stream().map(role->context.getBean(V5RequestAssembler.class).prepare(
                prepared.scope(),role,fields,facts,prepared.answers(),
                DoojiReductionQuestion.calculations(prepared,role,AnalysisCandidateVerifier.rows(payload.get("calculation_results"))),
                DoojiReductionQuestion.localContext(prepared,role,fields),prepared.analyze().evidenceIds()).payload()).toList();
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
