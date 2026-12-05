package com.won.payday.ai.service;

import static com.won.payday.ai.service.V5ReservationProjection.row;
import static org.junit.jupiter.api.Assertions.*;

import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.ai.contract.V5WireGuard;
import com.won.payday.ai.dto.AnalysisRunDtos.AnswerInput;
import com.won.payday.ai.dto.AnalysisRunDtos.AnswerType;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;

class VariableSpendingQuestionTest {
    private final LivingCashflowCalculator calculator=new LivingCashflowCalculator();
    private final V5WireGuard guard=new V5WireGuard(new V5JsonSchemaValidator());
    private final JsonMapper json=JsonMapper.builder().build();

    private List<Long> historical() throws Exception {
        var node=policy().required("completedVariableKrw");
        return List.of(node.get(0).asLong(),node.get(1).asLong(),node.get(2).asLong());
    }
    private tools.jackson.databind.JsonNode policy() throws Exception {
        return json.readTree(new ClassPathResource("fixtures/verification/policy/cashflow-mean-max-v1.json").getContentAsByteArray());
    }
    private LivingCashflowCalculator.Input input(List<Long> amounts,long spent,long scheduled,long budget,List<String> evidence) {
        var today=LocalDate.of(2026,11,25);
        var cycles=List.of(new LivingCashflowCalculator.Cycle(today.minusMonths(3),today.minusMonths(2),amounts.get(0),evidence),
                new LivingCashflowCalculator.Cycle(today.minusMonths(2),today.minusMonths(1),amounts.get(1),evidence),
                new LivingCashflowCalculator.Cycle(today.minusMonths(1),today,amounts.get(2),evidence));
        var flows=scheduled==0?List.<LivingCashflowCalculator.Flow>of():List.of(new LivingCashflowCalculator.Flow(
                "variable","bank",today.plusDays(1),LivingCashflowCalculator.Kind.VARIABLE_LIVING,scheduled,0L,0L,"estimated",evidence));
        return new LivingCashflowCalculator.Input(today,today.plusDays(29),budget,"bank",today, List.of(
                new LivingCashflowCalculator.Account("bank",0L,evidence)),cycles,flows,spent,evidence,false,List.of());
    }

    @Test
    @DisplayName("확정 정책 예제의 평균과 최대값만 전체 변동생활비 선택지로 사용한다")
    void choicesUseObservedTotalsAndOmitImmaterialOrUnaffordableAlternatives() throws Exception {
        // TODO: 기대값 팀 확인 필요 — 정책 설명 예제로 구조/경계만 검증한다.
        var p=policy();
        var amounts=historical();
        long mean=p.required("baselineKrw").asLong(),max=p.required("upperKrw").asLong();
        var result=calculator.calculate(input(amounts,amounts.getFirst(),0,Long.MAX_VALUE,List.of("e1")));
        var choices=VariableSpendingQuestion.choices(result,0,Long.MAX_VALUE);
        assertEquals(2,choices.size());
        assertEquals(mean,choices.getFirst().get("total_variable_krw"));
        assertEquals(max,choices.getLast().get("total_variable_krw"));
        assertEquals(mean-amounts.getFirst(),choices.getFirst().get("new_living_need_krw"));
        assertEquals(max-amounts.getFirst(),choices.getLast().get("new_living_need_krw"));
        assertTrue(VariableSpendingQuestion.choices(calculator.calculate(input(List.of(mean,mean,mean),0,0,
                Long.MAX_VALUE,List.of("e1"))),0,Long.MAX_VALUE).isEmpty());
        assertTrue(VariableSpendingQuestion.choices(calculator.calculate(input(amounts,0,max,
                Long.MAX_VALUE,List.of("e1"))),0,Long.MAX_VALUE).isEmpty());
        assertTrue(VariableSpendingQuestion.choices(result,max,mean).isEmpty());
    }

    private AnalysisWorkflow.Prepared prepared(V5RequestAssembler.Scope scope,List<Map<String,Object>> choices,
                                               List<V5InputProjection.ScopedAnswer> answers,Set<String> evidence) {
        var request=new V5RequestAssembler.Request("common.analyze",scope.runId().toString(),scope.dataVersion(),
                row("cashflow",row("variable_plan_choices",choices)),evidence);
        return new AnalysisWorkflow.Prepared(scope,request,1000000,List.of(),null,Map.of(),answers);
    }
    private V5ModelGateway.WireResult proposal(String role,String stage,List<Map<String,Object>> choices,Object last) {
        return new V5ModelGateway.WireResult("req",role,stage,row("type","QUESTION","payload",row(
                "question_id","model-id","context",VariableSpendingQuestion.TOPIC,"question","MODEL_RAW_TEXT",
                "scope","global_constraint","choices",List.of(
                    row("label","MODEL_LABEL","value",choices.getFirst().get("total_variable_krw"),"effect","MODEL_EFFECT"),
                    row("label","MODEL_LABEL","value",last,"effect","MODEL_EFFECT")),
                "evidence_ids",choices.getFirst().get("evidence_ids"))));
    }

    @Test
    @DisplayName("모델의 임의 금액 및 역할별 소비계획 질문을 거절하고 SKIP을 기본 전망으로 유지한다")
    void rejectsUnprovenChoiceAndRestoresOnlyConfirmedAnswer() throws Exception {
        // TODO: 기대값 팀 확인 필요 — 재개 검증용 정책 예제, #58 독립 금융 검산 별도.
        var asOf=OffsetDateTime.parse("2026-11-25T12:00:00+09:00");
        var scope=new V5RequestAssembler.Scope(1,UUID.randomUUID(),1,asOf);
        var refs=new V5References(1,scope.runId(),1,asOf);
        var ev=refs.evidence(refs.register("test-source",1L),"MOCK_BANK",0,"confirmed","격리 정책 예제");
        var in=input(historical(),0,0,1000000,ev);
        var observed=calculator.calculate(in);
        var choices=VariableSpendingQuestion.choices(observed,0,1000000);
        long max=policy().required("upperKrw").asLong();
        var prepared=prepared(scope,choices,List.of(),refs.evidenceIds());
        var request=prepared.analyze();
        assertThrows(BusinessException.class,()->AnalysisQuestionPolicy.accept(guard,prepared,request,
                proposal("common","analyze",choices,max+1),"sync"));
        var role=new V5RequestAssembler.Request("dooji.prepare",request.runId(),1,request.payload(),request.evidenceIds());
        assertThrows(BusinessException.class,()->AnalysisQuestionPolicy.accept(guard,prepared,role,
                proposal("dooji","prepare",choices,max),"sync"));
        var q=AnalysisQuestionPolicy.accept(guard,prepared,request,proposal("common","analyze",choices,max),"sync");
        assertFalse(json.writeValueAsString(q).contains("MODEL_"));
        assertFalse(q.question().allowDirectAmount());
        assertThrows(BusinessException.class,()->q.resolve(new AnswerInput(1,null,AnswerType.DIRECT_AMOUNT,null,max,true)));
        var skip=AnalysisQuestionState.empty().withPending(q).answered(q,null,AnswerType.SKIP,"skip",
                new AnalysisRunState.Receipt("hash",1),false);
        assertTrue(VariableSpendingQuestion.confirmedPlan(skip,scope,choices,refs).isEmpty());
        var state=AnalysisQuestionState.empty().withPending(q).answered(q,max,AnswerType.OPTION,"key",
                new AnalysisRunState.Receipt("hash",2),true);
        var newScope=new V5RequestAssembler.Scope(1,scope.runId(),2,asOf);
        var restoredRefs=new V5References(1,scope.runId(),2,asOf);
        restoredRefs.restore(refs.save());
        restoredRefs.evidence(restoredRefs.ref("test-source",1L),"MOCK_BANK",0,"confirmed","격리 정책 예제");
        var confirmed=VariableSpendingQuestion.confirmedPlan(state,newScope,choices,restoredRefs).orElseThrow();
        assertEquals(max,confirmed.totalKrw());
        var recalculated=calculator.calculate(in,Optional.of(confirmed));
        assertEquals(max,recalculated.baseline().variableNeedKrw());
        VariableSpendingQuestion.verifyRecalculated(confirmed,recalculated.baseline(),
                recalculated.baseline().mandatoryNeedKrw(),choices);
        assertEquals(ErrorCode.STALE_VERSION,assertThrows(BusinessException.class,()->
                VariableSpendingQuestion.confirmedPlan(state,newScope,List.of(),restoredRefs)).getErrorCode());
        var restored=AnalysisQuestionPolicy.restore(state,newScope,Map.of(),List.of(),Map.of(),Map.of(),
                restoredRefs.evidenceIds(),1000000,choices);
        assertFalse(VariableSpendingQuestion.mayAsk(restored));

        // 두 공통 주제를 순서대로 답해도 앞선 소비 계획을 보존하고 새 버전에서 다시 검증한다.
        // 아래 선택 옵션은 세션/검증 계약 테스트용 합성값이며 독립 금융 정답이 아니다.
        long budget=1000000L;
        long living=recalculated.baseline().mandatoryNeedKrw();
        long remaining=Math.subtractExact(budget,living);
        long optional=remaining/2;
        var evidence=ev;
        var debt=AnalysisFinancialInputs.option("EXTRA_REPAYMENT","account-1",optional,optional,evidence);
        debt.put("option_id","test-debt");
        debt.put("target_ref","loan-test");
        debt.put("alternative_group","loan");
        debt.put("quote_ref","quote-test");
        debt.put("execution_day",0);
        debt.put("execution_total_krw",optional);
        var rules=List.of(
                AnalysisFinancialInputs.rule(AnalysisFinancialInputs.option("LIVING_RESERVE","account-1",living,living,evidence)),
                AnalysisFinancialInputs.rule(AnalysisFinancialInputs.option("EXTRA_CASH_RESERVE","account-1",remaining,1,evidence)),
                AnalysisFinancialInputs.rule(debt));
        var caps=Map.of("account-1",remaining);
        var fields=questionContext(newScope);
        var cashRequest=new V5RequestAssembler.Request("common.analyze",newScope.runId().toString(),2,
                row("context",fields),restoredRefs.evidenceIds());
        var cashInput=new AnalysisWorkflow.Prepared(newScope,cashRequest,budget,rules,null,Map.of(),restored,caps);
        var localRequest=new V5RequestAssembler.Request("pudding.prepare",cashRequest.runId(),2,
                cashRequest.payload(),cashRequest.evidenceIds());
        var local=AnalysisQuestionPolicy.accept(guard,cashInput,localRequest,
                cashProposal("pudding","prepare","local_preference",remaining,remaining-optional,evidence),"sync");
        var withLocal=state.withPending(local).answered(local,remaining,AnswerType.OPTION,"local",
                new AnalysisRunState.Receipt("local-hash",2),false);
        var beforeCash=AnalysisQuestionPolicy.restore(withLocal,newScope,fields,rules,Map.of(),caps,
                restoredRefs.evidenceIds(),budget,choices);
        assertEquals(2,beforeCash.size());
        var cash=AnalysisQuestionPolicy.accept(guard,new AnalysisWorkflow.Prepared(newScope,cashRequest,budget,
                rules,null,Map.of(),beforeCash,caps),cashRequest,
                cashProposal("common","analyze","global_constraint",remaining,remaining-optional,evidence),"sync");
        var answeredBoth=withLocal.withPending(cash).answered(cash,remaining-optional,AnswerType.OPTION,"cash",
                new AnalysisRunState.Receipt("cash-hash",3),true);
        var finalState=json.readValue(json.writeValueAsString(answeredBoth),AnalysisQuestionState.class);
        assertEquals(2,finalState.answers().size());
        assertTrue(finalState.answers().stream().allMatch(a->a.pending().global()));
        assertEquals(List.of(q.question().questionId(),cash.question().questionId()),
                finalState.answers().stream().map(a->a.pending().question().questionId()).toList());

        var finalScope=new V5RequestAssembler.Scope(1,scope.runId(),3,asOf);
        var finalRefs=new V5References(1,scope.runId(),3,asOf);
        finalRefs.restore(restoredRefs.save());
        finalRefs.evidence(finalRefs.ref("test-source",1L),"MOCK_BANK",0,"confirmed","격리 정책 예제");
        var finalPlan=VariableSpendingQuestion.confirmedPlan(finalState,finalScope,choices,finalRefs).orElseThrow();
        assertEquals(max,finalPlan.totalKrw());
        var finalLiving=calculator.calculate(in,Optional.of(finalPlan));
        assertEquals(recalculated.baseline().mandatoryNeedKrw(),finalLiving.baseline().mandatoryNeedKrw());
        var finalAnswers=AnalysisQuestionPolicy.restore(finalState,finalScope,questionContext(finalScope),rules,
                Map.of(),caps,finalRefs.evidenceIds(),budget,choices);
        assertEquals(2,finalAnswers.size());
        assertTrue(finalAnswers.stream().allMatch(a->a.owner()==null));
        assertEquals(List.of(max,remaining-optional),finalAnswers.stream()
                .map(a->((Number)a.answer().get("answer")).longValue()).toList());
        var projection=new V5InputProjection(new V5JsonSchemaValidator(),guard);
        for(String seat:AnalysisWorkflow.SEATS) {
            var projected=projection.answersFor(seat,finalScope.runId().toString(),3,finalAnswers);
            assertEquals(2,projected.common().size());
            assertTrue(projected.privateAnswers().isEmpty());
        }
        assertFalse(VariableSpendingQuestion.mayAsk(finalAnswers));
        assertEquals(ErrorCode.STALE_VERSION,assertThrows(BusinessException.class,()->
                AnalysisQuestionPolicy.restore(finalState,finalScope,questionContext(finalScope),rules,
                        Map.of(),caps,finalRefs.evidenceIds(),budget,List.of())).getErrorCode());
    }

    @Test
    @DisplayName("공통 현금 금액 확정은 변동생활비 질문을 차단하되 공통 SKIP은 허용한다")
    void variableQuestionOrderPreservesConfirmedCommonCash() throws Exception {
        // 질문 순서 계약만 확인하는 합성 선택지/답변이다. 신규 독립 금융 기대값이 아니다.
        var scope=new V5RequestAssembler.Scope(1,UUID.randomUUID(),2,OffsetDateTime.parse("2026-11-25T12:00:00+09:00"));
        var choices=VariableSpendingQuestion.choices(calculator.calculate(input(historical(),0,0,1000000,List.of("e1"))),
                0,1000000);
        long max=policy().required("upperKrw").asLong();
        assertEquals(2,choices.size());
        var cashQuestion=V5RequestAssembler.object(cashProposal("common","analyze","global_constraint",
                0L,100000L,List.of("e1")).response().get("payload"));
        var questionId=cashQuestion.get("question_id");
        for (Long amount:List.of(0L,100000L)) {
            var confirmed=new V5InputProjection.ScopedAnswer(scope.runId().toString(),2,null,cashQuestion,
                    row("question_id",questionId,"answer",amount));
            assertFalse(VariableSpendingQuestion.mayAsk(List.of(confirmed)));
            var blocked=prepared(scope,choices,List.of(confirmed),Set.of("e1"));
            assertEquals(ErrorCode.INVALID_ANSWER,assertThrows(BusinessException.class,()->
                    AnalysisQuestionPolicy.accept(guard,blocked,blocked.analyze(),
                            proposal("common","analyze",choices,max),"sync")).getErrorCode());
        }
        var skipped=new V5InputProjection.ScopedAnswer(scope.runId().toString(),2,null,cashQuestion,
                row("question_id",questionId,"answer",null));
        assertTrue(VariableSpendingQuestion.mayAsk(List.of(skipped)));
        var allowed=prepared(scope,choices,List.of(skipped),Set.of("e1"));
        assertEquals(VariableSpendingQuestion.TOPIC,AnalysisQuestionPolicy.accept(guard,allowed,allowed.analyze(),
                proposal("common","analyze",choices,max),"sync").wireQuestion().get("context"));
    }

    @Test
    @DisplayName("새 공통 분석은 검산된 소비계획을 우선 발급하고 빈 선택지 또는 이미 답한 조건은 건너뛴다")
    void priorityQuestionUsesOnlyVerifiedChoices() throws Exception {
        var scope=new V5RequestAssembler.Scope(1,UUID.randomUUID(),1,OffsetDateTime.parse("2026-11-25T12:00:00+09:00"));
        var choices=VariableSpendingQuestion.choices(calculator.calculate(input(historical(),0,0,1000000,List.of("e1"))),
                0,1000000);
        var in=prepared(scope,choices,List.of(),Set.of("e1"));
        var q=VariableSpendingQuestion.prioritized(guard,in,in.analyze(),"sync").orElseThrow();
        assertEquals(VariableSpendingQuestion.TOPIC,q.wireQuestion().get("context"));
        assertEquals(2,q.question().choices().size());
        assertFalse(q.question().allowDirectAmount());
        var none=prepared(scope,List.of(),List.of(),Set.of("e1"));
        assertTrue(VariableSpendingQuestion.prioritized(guard,none,none.analyze(),"sync").isEmpty());
        var answered=new V5InputProjection.ScopedAnswer(scope.runId().toString(),1,null,q.wireQuestion(),
                row("question_id",q.question().questionId(),"answer",null));
        var skip=prepared(scope,choices,List.of(answered),Set.of("e1"));
        assertTrue(VariableSpendingQuestion.prioritized(guard,skip,skip.analyze(),"sync").isEmpty());
        var invalidEvidence=prepared(scope,choices,List.of(),Set.of("other"));
        assertThrows(IllegalStateException.class,()->VariableSpendingQuestion.prioritized(guard,invalidEvidence,
                invalidEvidence.analyze(),"sync"));
    }

    private static Map<String,Object> questionContext(V5RequestAssembler.Scope scope) {
        return row("run_id",scope.runId().toString(),"snapshot_id","test",
                "revision",scope.dataVersion(),"data_version",scope.dataVersion(),
                "contract_version","5.0.0-review","calculation_policy_version","test","score_policy_version","test",
                "currency","KRW","rate_unit","DECIMAL_RATIO","tax_basis","UNKNOWN","timezone","Asia/Seoul",
                "next_payday",30,"comparison_end_day",40);
    }

    private static V5ModelGateway.WireResult cashProposal(String role,String stage,String scope,long first,long second,
                                                           List<String> evidence) {
        return new V5ModelGateway.WireResult("req-cash",role,stage,row("type","QUESTION","payload",row(
                "question_id","model-cash","context",AnalysisQuestionPolicy.TOPIC,"question","모의 현금 질문",
                "scope",scope,"choices",List.of(row("label","첫 선택","value",first,"effect","모의 효과"),
                        row("label","둘째 선택","value",second,"effect","모의 효과")),"evidence_ids",evidence)));
    }
}
