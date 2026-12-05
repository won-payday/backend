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
    }
}
