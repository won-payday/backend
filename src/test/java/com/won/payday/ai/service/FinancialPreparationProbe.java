package com.won.payday.ai.service;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationContext;

/** 격리 통합 테스트 전용: 실제 금융 준비 서비스 호출, 모델/실행 호출 없음. */
public final class FinancialPreparationProbe {
    private FinancialPreparationProbe() {}

    public static int maxPlanRejections() {
        return AnalysisWorkflow.MAX_PLAN_REJECTIONS;
    }

    public record Result(Map<String,Object> fact, Long shortfallKrw, Integer nextPaydayOffset,
                         Map<String,Object> analyzePayload, List<Map<String,Object>> preparePayloads) {}

    // 만료 작업권이 publish 경계에서 무시되는지 검증하는 빈 결과. 유효 작업의 성공 후보를 뜻하지 않는다.
    public static void publishEmpty(AnalysisRunStore store, AnalysisRunStore.Lease lease, String syncId) {
        store.publish(lease, syncId, null, new AnalysisWorkflow.Published(syncId, lease.revision(),
                java.time.OffsetDateTime.parse("2026-11-25T12:00:00+09:00"), java.util.List.of(), java.util.List.of()));
    }

    /** 합성 공개 발언으로 저장 경계만 검증한다. 실제 모델 또는 금융 계산 기대값이 아니다. */
    public static boolean publishOpinionFixture(AnalysisRunStore store,AnalysisRunStore.OpinionLease lease,
            String speaker,String stage,String reference,String messageId) {
        return store.publishOpinion(lease,new AnalysisOpinionProjection.Proposed(
                V5ReservationProjection.row("speech_id",messageId,"speaker",speaker,"stage",stage,
                        "turn_no","challenge".equals(stage)?4:5,"responds_to",reference,"text","합성 의견 저장 검증","evidence_ids",List.of("topic-"+stage)),
                "topic","합성 공개 근거",AnalysisOpinionProjection.Source.SERVER_MODEL_OFF));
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

    /** 정상 Seed의 공통 답변 이후 세 역할의 실제 후보 검증까지 진행한다(모델은 합성 PLAN). */
    public static void resumeDemoVariableQuestion(ApplicationContext context,AnalysisRunStore store,
            AnalysisRunStore.Lease lease,long expectedLiving,Long expectedAnswer) {
        var work=java.util.Objects.requireNonNull(store.work(lease));
        var loaded=context.getBean(AnalysisFinancialInputs.class).load(work);
        var input=java.util.Objects.requireNonNull(loaded.prepared());
        org.junit.jupiter.api.Assertions.assertNull(input.reduction(),
                "P01 정상 Seed 최저 관측액은 예정 변동지출 하한 미만");
        var guard=context.getBean(com.won.payday.ai.contract.V5WireGuard.class);
        org.junit.jupiter.api.Assertions.assertTrue(VariableSpendingQuestion.prioritized(guard,input,input.analyze(),loaded.syncId()).isEmpty());
        var current=new java.util.concurrent.atomic.AtomicReference<>(lease);
        var invoked=java.util.concurrent.ConcurrentHashMap.<String>newKeySet();
        class BeforeMeeting extends RuntimeException {}
        org.junit.jupiter.api.Assertions.assertThrows(BeforeMeeting.class,()->context.getBean(AnalysisWorkflow.class)
                .run(input,loaded.syncId(),work.meeting(),request->{
                    if(request.key().endsWith(".open"))throw new BeforeMeeting();
                    org.junit.jupiter.api.Assertions.assertTrue(invoked.add(request.key()),"공통/역할 중복 호출");
                    if("common.analyze".equals(request.key()))
                        return new V5ModelGateway.WireResult("common","common","analyze",
                                V5ReservationProjection.row("type","FACT_PACK","payload",request.payload().get("server_fact_pack")));
                    org.junit.jupiter.api.Assertions.assertTrue(request.key().endsWith(".prepare"));
                    var common=AnalysisCandidateVerifier.rows(request.payload().get("common_answers"));
                    org.junit.jupiter.api.Assertions.assertEquals(1,common.size());
                    Object value=common.getFirst().get("answer");
                    org.junit.jupiter.api.Assertions.assertEquals(expectedAnswer,
                            value==null?null:Long.valueOf(AnalysisCandidateVerifier.amount(value)));
                    org.junit.jupiter.api.Assertions.assertTrue(AnalysisCandidateVerifier.rows(request.payload().get("private_answers")).isEmpty());
                    org.junit.jupiter.api.Assertions.assertNull(request.payload().get("local_context"));
                    var facts=V5RequestAssembler.object(V5RequestAssembler.object(request.payload().get("fact_pack")).get("facts"));
                    org.junit.jupiter.api.Assertions.assertEquals(expectedLiving,
                            AnalysisCandidateVerifier.amount(facts.get("baseline_cash_need_krw")));
                    return testPlan(input,request.key().split("\\.")[0],null);
                },()->{},draft->current.set(java.util.Objects.requireNonNull(store.checkpoint(current.get(),loaded.aliases(),draft)))));
        var saved=store.work(current.get()).meeting();
        org.junit.jupiter.api.Assertions.assertEquals(java.util.Set.of("common.analyze","pudding.prepare","wibee.prepare","dooji.prepare"),invoked);
        org.junit.jupiter.api.Assertions.assertTrue(saved.commonAccepted());
        org.junit.jupiter.api.Assertions.assertEquals(3,saved.validated().size());
        for(var checked:saved.validated()) {
            var candidate=V5RequestAssembler.object(checked.get("candidate"));
            org.junit.jupiter.api.Assertions.assertEquals("VALID",checked.get("validation_status"));
            org.junit.jupiter.api.Assertions.assertNull(candidate.get("scenario_id"));
            org.junit.jupiter.api.Assertions.assertEquals(input.budget(),AnalysisCandidateVerifier.amount(candidate.get("total_new_allocation_krw")));
            var items=AnalysisCandidateVerifier.rows(candidate.get("items"));
            org.junit.jupiter.api.Assertions.assertEquals(expectedLiving,items.stream().filter(i->"LIVING_RESERVE".equals(i.get("purpose")))
                    .mapToLong(i->AnalysisCandidateVerifier.amount(i.get("new_allocation_krw"))).sum());
            org.junit.jupiter.api.Assertions.assertFalse(items.stream().anyMatch(i->"EXTRA_REPAYMENT".equals(i.get("purpose"))),
                    "미확인 대출 약정으로 추가 상환 금지");
        }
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
            var common=AnalysisCandidateVerifier.rows(request.payload().get("common_answers"));
            org.junit.jupiter.api.Assertions.assertEquals(1,common.size());
            org.junit.jupiter.api.Assertions.assertNull(common.getFirst().get("answer"),"선행 공통 소비계획 SKIP 보존");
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
            AnalysisRunStore.Lease lease,long expectedLiving,long expectedCommonLiving,
            boolean reduced,Long expectedAnswer) {
        var work=store.work(lease);var before=java.util.Objects.requireNonNull(work.meeting());
        org.junit.jupiter.api.Assertions.assertTrue(before.commonAccepted());
        var commonCheckpoint=java.util.Objects.requireNonNull(before.calculations().get("common.analyze"));
        org.junit.jupiter.api.Assertions.assertEquals(2,before.validated().size());
        var loaded=context.getBean(AnalysisFinancialInputs.class).load(work);
        var input=java.util.Objects.requireNonNull(loaded.prepared());
        var available=java.util.Objects.requireNonNull(input.reduction(),"답변 복원용 비교 전망 필요");
        var offer=DoojiReductionQuestion.selected(input,"dooji");
        if(reduced) org.junit.jupiter.api.Assertions.assertSame(available,offer);
        else org.junit.jupiter.api.Assertions.assertNull(offer,"유지/SKIP은 절감 시나리오 미선택");
        for(String role:List.of("pudding","wibee","common"))
            org.junit.jupiter.api.Assertions.assertNull(DoojiReductionQuestion.selected(input,role));
        var commonResults=AnalysisCalcCheckpoint.restore(input.analyze(),commonCheckpoint);
        var commonContext=V5RequestAssembler.object(input.analyze().payload().get("context"));
        var schema=new com.won.payday.ai.contract.V5JsonSchemaValidator();
        if(!reduced) {
            // 절감 선택이 아닌 경우 실제 공통 검증기는 절감안의 고정 생활비 금액을 허용하지 않는다.
            var localPlan=testPlan(input.budget(),available.options().rules(),"dooji",null);
            var error=org.junit.jupiter.api.Assertions.assertThrows(com.won.payday.global.exception.BusinessException.class,
                    ()->context.getBean(AnalysisCandidateVerifier.class).verify(input.scope(),"dooji",commonContext,
                            localPlan.response(),input.budget(),input.rules(),input.analyze().evidenceIds(),
                            input.existingFunds(),input.optionalAccountCaps()));
            org.junit.jupiter.api.Assertions.assertEquals(com.won.payday.global.exception.ErrorCode.INVALID_INPUT,error.getErrorCode());
        }
        var current=new java.util.concurrent.atomic.AtomicReference<>(lease);
        class BeforeMeeting extends RuntimeException {}
        org.junit.jupiter.api.Assertions.assertThrows(BeforeMeeting.class,()->context.getBean(AnalysisWorkflow.class)
                .run(input,loaded.syncId(),before,request->{
                    if(request.key().endsWith(".open"))throw new BeforeMeeting();
                    org.junit.jupiter.api.Assertions.assertEquals("dooji.prepare",request.key());
                    var answers=AnalysisCandidateVerifier.rows(request.payload().get("private_answers"));
                    org.junit.jupiter.api.Assertions.assertEquals(1,answers.size(),"개인 답변 및 SKIP 기록 보존");
                    Object value=answers.getFirst().get("answer");
                    org.junit.jupiter.api.Assertions.assertEquals(expectedAnswer,
                            value==null?null:Long.valueOf(AnalysisCandidateVerifier.amount(value)));
                    var facts=V5RequestAssembler.object(V5RequestAssembler.object(request.payload().get("fact_pack")).get("facts"));
                    org.junit.jupiter.api.Assertions.assertEquals(expectedCommonLiving,
                            AnalysisCandidateVerifier.amount(facts.get("baseline_cash_need_krw")));
                    if(reduced) {
                        org.junit.jupiter.api.Assertions.assertNotNull(request.payload().get("local_context"));
                        return testPlan(input.budget(),offer.options().rules(),"dooji",null);
                    }
                    org.junit.jupiter.api.Assertions.assertNull(request.payload().get("local_context"),"유지/SKIP은 로컬 제약 없음");
                    // 숫자 표현 타입 차이는 JSON 값으로 정규화하되 계산 ID/내용/순서까지 대조한다.
                    org.junit.jupiter.api.Assertions.assertEquals(
                            schema.readObject(schema.writeJson(Map.of("results",commonResults))),
                            schema.readObject(schema.writeJson(Map.of("results",request.payload().get("calculation_results")))),
                            "공통 계산만 전달");
                    return testPlan(input,"dooji",null);
                },()->{},draft->current.set(java.util.Objects.requireNonNull(store.checkpoint(current.get(),loaded.aliases(),draft)))));
        var after=store.work(current.get()).meeting();
        org.junit.jupiter.api.Assertions.assertTrue(after.commonAccepted());
        org.junit.jupiter.api.Assertions.assertEquals(commonCheckpoint,after.calculations().get("common.analyze"));
        org.junit.jupiter.api.Assertions.assertEquals(3,after.validated().size());
        org.junit.jupiter.api.Assertions.assertEquals(before.validated(),after.validated().subList(0,2));
        var checked=after.validated().getLast();
        var candidate=V5RequestAssembler.object(checked.get("candidate"));
        if(reduced) {
            org.junit.jupiter.api.Assertions.assertEquals("dooji_reduction",candidate.get("scenario_id"));
            org.junit.jupiter.api.Assertions.assertFalse(AnalysisCandidateVerifier.strings(candidate.get("conditions")).isEmpty());
        } else {
            org.junit.jupiter.api.Assertions.assertNull(candidate.get("scenario_id"));
            org.junit.jupiter.api.Assertions.assertTrue(AnalysisCandidateVerifier.strings(candidate.get("conditions")).isEmpty());
        }
        var items=AnalysisCandidateVerifier.rows(candidate.get("items"));
        org.junit.jupiter.api.Assertions.assertEquals(expectedLiving,items.stream().filter(i->"LIVING_RESERVE".equals(i.get("purpose")))
                .mapToLong(i->AnalysisCandidateVerifier.amount(i.get("new_allocation_krw"))).sum());
        org.junit.jupiter.api.Assertions.assertEquals(input.budget(),AnalysisCandidateVerifier.amount(candidate.get("total_new_allocation_krw")));
        var publicCard=AnalysisCandidateVerifier.publicCard(checked,input.scope().asOf()
                .atZoneSameInstant(java.time.ZoneId.of("Asia/Seoul")).toLocalDate());
        var livingLines=AnalysisCandidateVerifier.rows(publicCard.get("lines")).stream()
                .filter(line->"LIVING".equals(line.get("category"))).toList();
        org.junit.jupiter.api.Assertions.assertFalse(livingLines.isEmpty());
        org.junit.jupiter.api.Assertions.assertTrue(livingLines.stream().allMatch(line->
                (reduced?"CONDITIONAL":"CONFIRMED").equals(line.get("certainty"))),"API-16 생활비 조건부 표시 경계");
        org.junit.jupiter.api.Assertions.assertEquals(candidate.get("conditions"),publicCard.get("premises"));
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

    /** 실제 검산 원천과 기존 회의 작업을 이용하며 외부 모델은 호출하지 않는다. */
    public static void publishForSelection(ApplicationContext context, AnalysisRunStore store, AnalysisRunStore.Lease lease) {
        publishForSelection(context,store,lease,false,false);
    }

    /** 시연일의 검증된 직접 증권 입금 후보를 사용한다. 합성 모델 응답이며 원천 및 기대값은 그대로 유지한다. */
    public static void publishForSelectionWithDirectInvestment(ApplicationContext context, AnalysisRunStore store,
            AnalysisRunStore.Lease lease) {
        publishForSelection(context,store,lease,true,false);
    }

    /** 학생 고정 응답을 실제 금융 검산·저장 작업에 연결한다. 격리 DB 검증 전용. */
    public static void publishStudentFixedForSelection(ApplicationContext context, AnalysisRunStore store,
            AnalysisRunStore.Lease lease) {
        publishForSelection(context,store,lease,true,true);
    }

    private static void publishForSelection(ApplicationContext context, AnalysisRunStore store,
            AnalysisRunStore.Lease lease,boolean directInvestment,boolean studentFixed) {
        var work=java.util.Objects.requireNonNull(store.work(lease));
        var loaded=context.getBean(AnalysisFinancialInputs.class).load(work);
        var input=java.util.Objects.requireNonNull(loaded.prepared());
        var investment=directInvestment?input.rules().stream()
                .filter(r->!r.required() && r.limits()!=null && "SECURITIES_DEPOSIT".equals(r.limits().category())
                        && r.option().get("obligation_ref")==null
                        && java.util.Objects.equals(r.limits().executionDay(),0L)
                        && r.limits().minKrw()==r.limits().maxKrw() && r.limits().maxKrw()>0)
                .findFirst().orElseThrow(()->new AssertionError("검증된 당일 직접 증권 입금 후보 필요")):null;
        var current=new java.util.concurrent.atomic.AtomicReference<>(lease);
        var result=context.getBean(AnalysisWorkflow.class).run(input,loaded.syncId(),work.meeting(),request -> {
            if(studentFixed) return StudentFixedAnalysis.respond(input,request);
            String[] key=request.key().split("\\.");
            if ("analyze".equals(key[1])) return new V5ModelGateway.WireResult("common","common","analyze",
                    V5ReservationProjection.row("type","FACT_PACK","payload",request.payload().get("server_fact_pack")));
            if ("prepare".equals(key[1])) return testPlan(input,key[0],"dooji".equals(key[0])?investment:null);
            if ("open".equals(key[1])) return new V5ModelGateway.WireResult("opening",key[0],"open",
                    AnalysisCandidateExplanationTest.syntheticOpening(request));
            throw new AssertionError("불필요한 모델 단계");
        },()->{},draft->current.set(java.util.Objects.requireNonNull(store.checkpoint(current.get(),loaded.aliases(),draft))));
        if (directInvestment) {
            // P01 날짜별 독립 Seed 원천: 예적금 5,400,000 + 예수금 1,000,000(1점),
            // 채권형 2,000,000(2점), 주식형 6,000,000(6점). 입출금 잔액은 제외한다.
            // 실제 검산된 배정액만 예수금 1점으로 추가. 결과 객체나 계산기 출력에서 기대값을 복사하지 않는다.
            long transfer=investment.limits().maxKrw();
            var expected=java.math.BigDecimal.valueOf(46400000L+transfer).divide(
                    java.math.BigDecimal.valueOf(14400000L+transfer),8,java.math.RoundingMode.HALF_UP);
            var dooji=result.candidates().stream().filter(card->"DOOJI".equals(card.get("role"))).findFirst().orElseThrow();
            org.junit.jupiter.api.Assertions.assertEquals(expected,AnalysisFinancialEffects.score(dooji));
            var line=AnalysisCandidateVerifier.rows(dooji.get("lines")).stream()
                    .filter(x->"SECURITIES_DEPOSIT".equals(x.get("purpose"))&&"NOW".equals(x.get("timing"))).findFirst().orElseThrow();
            var effects=AnalysisCandidateVerifier.rows(line.get("effects"));
            org.junit.jupiter.api.Assertions.assertEquals(1,effects.size());
            org.junit.jupiter.api.Assertions.assertEquals("POST_DEPOSIT_SCORE",effects.getFirst().get("metric"));
            org.junit.jupiter.api.Assertions.assertEquals(expected,new java.math.BigDecimal(effects.getFirst().get("score").toString()));
            org.junit.jupiter.api.Assertions.assertEquals("CONDITIONAL",effects.getFirst().get("certainty"));
            org.junit.jupiter.api.Assertions.assertNull(effects.getFirst().get("amountKrw"));
            org.junit.jupiter.api.Assertions.assertFalse(effects.getFirst().containsKey("evidence_refs"));
            org.junit.jupiter.api.Assertions.assertNull(dooji.get("hypotheticalPurchaseScore"));
            // TODO: 날짜별 독립 결과 파일의 입금 후 점수 기대값 추가는 팀 검산 담당과 확인.
        }
        store.publish(current.get(),loaded.syncId(),loaded.aliases(),result);
    }

    /** 실제 격리 DB의 FAILED → 새 접수 키 → READY 경계. 외부 모델 대신 합성 응답을 사용한다. */
    public static void publishAfterTemporaryOpeningFailure(ApplicationContext context, AnalysisRunStore store,
            AnalysisRunStore.Lease lease, String originalStartKey) {
        var work=java.util.Objects.requireNonNull(store.work(lease));
        var loaded=context.getBean(AnalysisFinancialInputs.class).load(work);
        var input=java.util.Objects.requireNonNull(loaded.prepared());
        var workflow=context.getBean(AnalysisWorkflow.class);
        var current=new java.util.concurrent.atomic.AtomicReference<>(lease);
        java.util.function.Function<V5RequestAssembler.Request,V5ModelGateway.WireResult> synthetic=request->{
            String[] key=request.key().split("\\.");
            if ("analyze".equals(key[1])) return new V5ModelGateway.WireResult("common","common","analyze",
                    V5ReservationProjection.row("type","FACT_PACK","payload",request.payload().get("server_fact_pack")));
            if ("prepare".equals(key[1])) return testPlan(input,key[0],null);
            if ("open".equals(key[1])) return new V5ModelGateway.WireResult("opening",key[0],"open",
                    AnalysisCandidateExplanationTest.syntheticOpening(request));
            throw new AssertionError("불필요한 모델 단계");
        };
        var temporary=new com.won.payday.ai.client.LlmProviderException(503,false);
        org.junit.jupiter.api.Assertions.assertSame(temporary,org.junit.jupiter.api.Assertions.assertThrows(
                com.won.payday.ai.client.LlmProviderException.class,()->workflow.run(input,loaded.syncId(),
                work.meeting(),request->{
                    if ("wibee.open".equals(request.key())) throw temporary;
                    return synthetic.apply(request);
                },()->{},draft->current.set(java.util.Objects.requireNonNull(
                        store.checkpoint(current.get(),loaded.aliases(),draft))))));
        var failedLease=current.get();
        var saved=java.util.Objects.requireNonNull(store.work(failedLease)).meeting();
        org.junit.jupiter.api.Assertions.assertNotNull(saved);
        org.junit.jupiter.api.Assertions.assertEquals(3,saved.validated().size());
        org.junit.jupiter.api.Assertions.assertEquals(1,saved.speeches().size());
        org.junit.jupiter.api.Assertions.assertEquals("PUDDING",saved.speeches().getFirst().get("role"));
        org.junit.jupiter.api.Assertions.assertTrue(store.stop(failedLease,
                new com.won.payday.ai.dto.AnalysisRunDtos.Issue(
                        com.won.payday.global.exception.ErrorCode.AI_CALL_FAILED.getCode(),"합성 일시 공급자 장애",true),
                com.won.payday.global.domain.FinanceEnums.AnalysisSessionStatus.FAILED));
        var failed=store.get(lease.owner(),lease.id());
        org.junit.jupiter.api.Assertions.assertEquals("FAILED",failed.state());
        org.junit.jupiter.api.Assertions.assertTrue(failed.issues().getFirst().retryable());
        var retryInput=new com.won.payday.ai.dto.AnalysisRunDtos.RunInput(failed.planVersion(),failed.revision());
        var duplicate=store.start(lease.owner(),lease.id(),originalStartKey,retryInput);
        org.junit.jupiter.api.Assertions.assertNull(duplicate.lease());
        org.junit.jupiter.api.Assertions.assertEquals("FAILED",duplicate.response().state());
        var restarted=store.start(lease.owner(),lease.id(),"selection-provider-recovery",retryInput);
        current.set(java.util.Objects.requireNonNull(restarted.lease()));
        org.junit.jupiter.api.Assertions.assertNotEquals(failedLease.token(),current.get().token());
        org.junit.jupiter.api.Assertions.assertNull(store.checkpoint(failedLease,null,null));
        var recovered=java.util.Objects.requireNonNull(store.work(current.get()));
        org.junit.jupiter.api.Assertions.assertNotNull(recovered.meeting());
        org.junit.jupiter.api.Assertions.assertEquals(saved.validated(),recovered.meeting().validated());
        org.junit.jupiter.api.Assertions.assertEquals(saved.speeches(),recovered.meeting().speeches());
        var refreshed=context.getBean(AnalysisFinancialInputs.class).load(recovered);
        var requests=new java.util.ArrayList<String>();
        var result=workflow.run(java.util.Objects.requireNonNull(refreshed.prepared()),refreshed.syncId(),
                recovered.meeting(),request->{
                    requests.add(request.key());
                    if (!List.of("wibee.open","dooji.open").contains(request.key()))
                        throw new AssertionError("완료 단계 재호출 금지");
                    return synthetic.apply(request);
                },()->{},draft->current.set(java.util.Objects.requireNonNull(
                        store.checkpoint(current.get(),refreshed.aliases(),draft))));
        org.junit.jupiter.api.Assertions.assertEquals(List.of("wibee.open","dooji.open"),requests);
        org.junit.jupiter.api.Assertions.assertEquals(saved.speeches().getFirst(),result.speeches().getFirst());
        org.junit.jupiter.api.Assertions.assertTrue(AnalysisWorkflow.openingsComplete(result.candidates(),result.speeches()));
        org.junit.jupiter.api.Assertions.assertTrue(result.speeches().stream()
                .allMatch(s->"MODEL_AUTHORED".equals(s.get("source"))));
        store.publish(current.get(),refreshed.syncId(),refreshed.aliases(),result);
        org.junit.jupiter.api.Assertions.assertEquals("READY",store.get(lease.owner(),lease.id()).state());
    }

    /** 실제 검산 원본을 이용해 외부 모델 없이 해당 쌍의 한 발언을 저장한다. */
    public static boolean finishOpinionStep(ApplicationContext context,AnalysisRunStore store,AnalysisRunStore.OpinionLease lease) {
        var work=java.util.Objects.requireNonNull(store.opinionWork(lease));
        var gateway=context.getBean(V5ModelGateway.class);
        var result=context.getBean(AnalysisWorkflow.class).opinion(work,gateway::opinionEnabled,
                request -> { throw new AssertionError("격리 테스트 외부 의견 모델 호출 금지"); });
        return store.publishOpinion(lease,result);
    }

    public static boolean finishSelectionRevision(ApplicationContext context,AnalysisRunStore store,AnalysisRunStore.Lease lease) {
        var work=java.util.Objects.requireNonNull(store.revisionWork(lease));
        var loaded=context.getBean(AnalysisFinancialInputs.class).load(work.work());
        // 테스트 런타임의 실제 승인 잠금/공급자 OFF 설정을 이용한다. 외부 모델은 절대 호출하지 않는다.
        var gateway=context.getBean(V5ModelGateway.class);
        var result=context.getBean(AnalysisWorkflow.class).revise(java.util.Objects.requireNonNull(loaded.prepared()),work,
                gateway::comparisonEnabled, request -> { throw new AssertionError("통합 테스트 외부 모델 호출 금지"); });
        return store.finishRevision(lease,work.revision(),loaded.syncId(),result);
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

    /** 합성 종료 표지로 DB의 명시 재시도와 작업권 교체 경계를 검증한다. 금융 기대값은 바꾸지 않는다. */
    public static AnalysisRunStore.Lease markCommonCalculationBlocked(AnalysisRunStore store, AnalysisRunStore.Lease lease) {
        var work=java.util.Objects.requireNonNull(store.work(lease));
        var draft=java.util.Objects.requireNonNull(work.meeting());
        var saved=java.util.Objects.requireNonNull(draft.calculations().get("common.analyze"));
        var terminal=new AnalysisCalcCheckpoint(saved.baseHash(),saved.additional(),saved.signatures(),
                saved.remainingCorrections(),saved.steps(),true);
        return store.checkpoint(lease,work.aliases(),draft.withCalculation("common.analyze",terminal));
    }

    /** 검증용 PLAN 종료/미완료 표지를 실제 체크포인트 트랜잭션에 저장한다. 외부 호출 없음. */
    public static AnalysisRunStore.Lease markPlanCorrectionExhausted(AnalysisRunStore store, AnalysisRunStore.Lease lease) {
        var work=java.util.Objects.requireNonNull(store.work(lease));
        var draft=java.util.Objects.requireNonNull(work.meeting()).withCommonAccepted();
        while(draft.planRejections().getOrDefault("dooji.prepare",0)<AnalysisWorkflow.MAX_PLAN_REJECTIONS)
            draft=draft.withPlanRejection("dooji.prepare");
        if(!draft.planRejections().containsKey("wibee.prepare"))
            draft=draft.withPlanRejection("wibee.prepare");
        return store.checkpoint(lease,work.aliases(),draft);
    }

    public static Map<String,Integer> planRejections(AnalysisRunStore store, AnalysisRunStore.Lease lease) {
        return java.util.Objects.requireNonNull(store.work(lease)).meeting().planRejections();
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

    /** 정상 원천의 비교 가능한 모의 견적에서 질문을 제안하고 실제 서버 허용 여부를 확인한다. 모델 호출 없음. */
    public static List<Long> repaymentQuestionDays(ApplicationContext context,long owner,long deposit,long principal) {
        var lease=new AnalysisRunStore.Lease(owner,UUID.randomUUID(),1L,1L,UUID.randomUUID());
        var work=new AnalysisRunStore.Work(lease,deposit,principal,UUID.randomUUID(),null,null);
        var loaded=context.getBean(AnalysisFinancialInputs.class).load(work);
        var input=java.util.Objects.requireNonNull(loaded.prepared(),"정상 시연 금융 준비 필요");
        var payload=input.analyze().payload();
        var debt=V5RequestAssembler.object(payload.get("debt"));
        var quotes=AnalysisCandidateVerifier.rows(debt.get("quotes"));
        var today=quotes.stream().filter(q->q.get("execution_day") instanceof Number d
                && d.longValue()==0L && q.get("principal_krw") instanceof Number).toList();
        if(today.isEmpty()) return List.of();
        var request=context.getBean(V5RequestAssembler.class).prepare(input.scope(),"wibee",
                V5RequestAssembler.object(payload.get("context")),V5RequestAssembler.object(payload.get("server_fact_pack")),
                input.answers(),AnalysisCandidateVerifier.rows(payload.get("calculation_results")),null,input.analyze().evidenceIds());
        var guard=context.getBean(com.won.payday.ai.contract.V5WireGuard.class);
        var available=new java.util.TreeSet<Long>();
        for(var first:today) {
            // 허용 옵션이 이미 없어도 원천 견적의 같은 대출·원금 날짜 쌍을 제안해 서버의 거절 경로를 검증한다.
            for(var second:quotes) {
                if(!(second.get("execution_day") instanceof Number d) || d.longValue()<=0
                        || !(second.get("principal_krw") instanceof Number p)
                        || p.longValue()!=((Number)first.get("principal_krw")).longValue()
                        || !java.util.Objects.equals(first.get("loan_ref"),second.get("loan_ref"))) continue;
                long day=d.longValue();
                var proposed=new V5ModelGateway.WireResult("test-repayment-question","wibee","prepare",
                        V5ReservationProjection.row("type","QUESTION","payload",V5ReservationProjection.row(
                                "question_id","model-test","context",RoleAllocationQuestion.REPAYMENT_DAY,
                                "scope","local_preference","question","검산용 상환일 질문","choices",List.of(
                                        V5ReservationProjection.row("label","오늘","value",0L,"effect","검산용"),
                                        V5ReservationProjection.row("label","이후","value",day,"effect","검산용")),
                                "evidence_ids",first.get("evidence_refs"))));
                try {
                    var pending=AnalysisQuestionPolicy.accept(guard,input,request,proposed,loaded.syncId());
                    org.junit.jupiter.api.Assertions.assertEquals(List.of(0L,day),pending.allowedAmounts());
                    org.junit.jupiter.api.Assertions.assertTrue(pending.question().choices().stream().allMatch(q->q.amountKrw()==null));
                    org.junit.jupiter.api.Assertions.assertEquals("LOCAL_PREFERENCE",pending.question().scope());
                    available.add(day);
                } catch(com.won.payday.global.exception.BusinessException e) {
                    if(e.getErrorCode()!=com.won.payday.global.exception.ErrorCode.INVALID_ANSWER) throw e;
                }
            }
        }
        return List.copyOf(available);
    }

    /** 현재 정책상 조건부 추가 적금 후보가 제외되는 정상 Seed에서 허용되지 않은 계산을 차단한다. */
    public static void assertDatedSavingEffectRejected(ApplicationContext context,long owner,long deposit,long principal) {
        var lease=new AnalysisRunStore.Lease(owner,UUID.randomUUID(),1L,1L,UUID.randomUUID());
        var work=new AnalysisRunStore.Work(lease,deposit,principal,UUID.randomUUID(),null,null);
        var input=java.util.Objects.requireNonNull(context.getBean(AnalysisFinancialInputs.class).load(work).prepared());
        var request=input.analyze();
        var fields=V5RequestAssembler.object(request.payload().get("context"));
        long end=AnalysisCandidateVerifier.amount(fields.get("comparison_end_day"));
        org.junit.jupiter.api.Assertions.assertEquals(AnalysisCandidateVerifier.amount(fields.get("next_payday")),end);
        var fact=V5RequestAssembler.object(request.payload().get("server_fact_pack"));
        org.junit.jupiter.api.Assertions.assertTrue(AnalysisCandidateVerifier.rows(fact.get("options")).stream()
                .noneMatch(o->"SAVING_DEPOSIT".equals(o.get("purpose"))&&o.get("obligation_ref")==null),
                "기존 정책: 검증되지 않은 조건부 추가납입 후보 제외");
        var savings=V5RequestAssembler.object(request.payload().get("saving_investment"));
        var contract=AnalysisCandidateVerifier.rows(savings.get("contracts")).stream()
                .filter(c->c.get("monthly_limit_krw") instanceof Number n&&n.longValue()==500000L)
                .findFirst().orElseThrow();
        var previous=AnalysisCandidateVerifier.rows(request.payload().get("calculation_results"));
        var evidence=contract.get("terms_evidence_refs");
        java.util.function.LongFunction<V5ModelGateway.WireResult> calc=day->new V5ModelGateway.WireResult(
                "dated-saving-"+day,"common","analyze",V5ReservationProjection.row("type","CALC","payload",
                V5ReservationProjection.row("operation","SAVING_EFFECT","inputs",V5ReservationProjection.row(
                        "target_ref",contract.get("contract_ref"),"amount_krw",200000L,
                        "execution_day",0,"comparison_end_day",day),"evidence_ids",evidence)));
        var result=input.calculationPort().calculate(request,calc.apply(end),previous,java.util.Set.of(),2).calculation();
        org.junit.jupiter.api.Assertions.assertEquals("REJECTED",result.get("status"));
        org.junit.jupiter.api.Assertions.assertEquals(List.of(),result.get("effects"));
        var wrong=input.calculationPort().calculate(request,calc.apply(168L),previous,java.util.Set.of(),2).calculation();
        org.junit.jupiter.api.Assertions.assertEquals("REJECTED",wrong.get("status"),"모델이 공통 비교 종료일을 변경할 수 없음");
        var today=input.scope().asOf().atZoneSameInstant(java.time.ZoneId.of("Asia/Seoul")).toLocalDate();
        long futureMonth=java.time.temporal.ChronoUnit.DAYS.between(today,today.plusMonths(1).withDayOfMonth(1));
        org.junit.jupiter.api.Assertions.assertTrue(futureMonth<end,"다음 달 첫날도 급여 주기 내");
        var capacity=new V5ModelGateway.WireResult("dated-next-month-capacity","common","analyze",
                V5ReservationProjection.row("type","CALC","payload",V5ReservationProjection.row(
                        "operation","SAVING_CAPACITY","inputs",V5ReservationProjection.row(
                                "target_ref",contract.get("contract_ref"),"execution_day",futureMonth),
                        "evidence_ids",evidence)));
        var nextMonth=input.calculationPort().calculate(request,capacity,previous,java.util.Set.of(),2).calculation();
        org.junit.jupiter.api.Assertions.assertEquals("UNKNOWN",nextMonth.get("status"));
        org.junit.jupiter.api.Assertions.assertNull(nextMonth.get("amount_krw"));
        org.junit.jupiter.api.Assertions.assertNull(nextMonth.get("option"));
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
                        prepared.answers(), DoojiReductionQuestion.calculations(prepared,role,AnalysisCandidateVerifier.rows(payload.get("calculation_results"))),
                        DoojiReductionQuestion.localContext(prepared,role,contextFields), prepared.analyze().evidenceIds()).payload()).toList();
        return new Result(fact, result.shortfall() == null ? null : result.shortfall().amountKrw(), nextPaydayOffset,
                payload, rolePayloads);
    }
}
