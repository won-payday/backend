package com.won.payday.ai.service;

import static com.won.payday.ai.service.V5ReservationProjection.row;
import static com.won.payday.ai.service.AnalysisCandidateVerifier.rows;
import static org.junit.jupiter.api.Assertions.*;

import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.ai.contract.V5WireGuard;
import com.won.payday.ai.dto.AnalysisRunDtos.AnswerInput;
import com.won.payday.ai.dto.AnalysisRunDtos.AnswerType;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 형식/선택 경계 테스트용 합성 금액. 독립 금융 기대값과 무관하다. */
class RoleAllocationQuestionTest {
    private final V5JsonSchemaValidator schema=new V5JsonSchemaValidator();
    private final V5WireGuard guard=new V5WireGuard(schema);
    private final V5InputProjection projection=new V5InputProjection(schema,guard);

    private AnalysisWorkflow.Prepared input(List<V5InputProjection.ScopedAnswer> answers) {
        var scope=new V5RequestAssembler.Scope(1,UUID.randomUUID(),1,OffsetDateTime.parse("2026-11-25T12:00:00+09:00"));
        var context=row("run_id",scope.runId().toString(),"snapshot_id","test","revision",1,"data_version",1,
                "contract_version","5.0.0-review","calculation_policy_version","test","score_policy_version","test",
                "currency","KRW","rate_unit","DECIMAL_RATIO","tax_basis","UNKNOWN","timezone","Asia/Seoul",
                "next_payday",30,"comparison_end_day",40);
        var rules=List.of(
                AnalysisFinancialInputs.rule(AnalysisFinancialInputs.option("LIVING_RESERVE","account-1",700,700,List.of("ev1"))),
                AnalysisFinancialInputs.rule(AnalysisFinancialInputs.option("EXTRA_CASH_RESERVE","account-1",200,1,List.of("ev1"))),
                scheduled(),option("SECURITIES_DEPOSIT","extra-invest","security-1",200,0,"ev-invest",null),
                option("EXTRA_REPAYMENT","today-loan","loan-1",110,0,"ev-today","quote-today"),
                option("EXTRA_REPAYMENT","wait-loan","loan-1",100,10,"ev-wait","quote-wait"));
        var quotes=List.of(quote("quote-today",0,110,"ev-today"),quote("quote-wait",10,100,"ev-wait"));
        var calculations=List.of(row("status","CONDITIONAL","amount_krw",10,"effects",
                List.of(row("metric","WAIT_COST_ADVANTAGE","comparison_end_day",40,"evidence_refs",List.of("ev-today","ev-wait"))),
                "evidence_refs",List.of("ev-today","ev-wait")));
        var request=new V5RequestAssembler.Request("common.analyze",scope.runId().toString(),1,
                row("context",context,"debt",row("quotes",quotes),"calculation_results",calculations),
                Set.of("ev1","ev-invest","ev-today","ev-wait","ev-scheduled"));
        return new AnalysisWorkflow.Prepared(scope,request,1000,rules,null,Map.of(),answers,Map.of("account-1",200L));
    }

    private AnalysisCandidateVerifier.Rule scheduled() {
        var o=AnalysisFinancialInputs.option("SECURITIES_DEPOSIT","account-1",100,100,List.of("ev-scheduled"));
        o.put("option_id",AnalysisCandidateVerifier.SCHEDULED_SECURITIES_PREFIX+"test");
        o.put("target_ref","security-1");o.put("obligation_ref","flow-1");
        o.put("execution_day",5);o.put("execution_total_krw",100);
        return AnalysisFinancialInputs.rule(o);
    }

    private AnalysisCandidateVerifier.Rule option(String purpose,String id,String target,long amount,long day,String evidence,String quote) {
        var o=AnalysisFinancialInputs.option(purpose,"account-1",amount,amount,List.of(evidence));
        o.put("option_id",id);o.put("target_ref",target);o.put("alternative_group",purpose);
        o.put("execution_day",day);o.put("execution_total_krw",amount);o.put("quote_ref",quote);
        return AnalysisFinancialInputs.rule(o);
    }

    private Map<String,Object> quote(String id,long day,long debit,String evidence) {
        return row("quote_ref",id,"loan_ref","loan-1","principal_krw",100,"execution_day",day,
                "total_debit_krw",debit,"source","MOCK_BANK","certainty","conditional","evidence_refs",List.of(evidence));
    }

    private AnalysisQuestionState.Pending ask(AnalysisWorkflow.Prepared input,String role,String topic,long a,long b,String scope) {
        var request=new V5RequestAssembler.Request(role+".prepare",input.scope().runId().toString(),1,
                input.analyze().payload(),input.analyze().evidenceIds());
        var response=new V5ModelGateway.WireResult("test",role,"prepare",row("type","QUESTION","payload",
                row("question_id","untrusted","context",topic,"scope",scope,"question","PRIVATE_MODEL_RAW",
                        "choices",List.of(row("label","PRIVATE_LABEL","value",a,"effect","PRIVATE_EFFECT"),
                                row("label","PRIVATE_LABEL2","value",b,"effect","PRIVATE_EFFECT2")),
                        "evidence_ids",List.of("ev1"))));
        return AnalysisQuestionPolicy.accept(guard,input,request,response,"sync");
    }

    private List<V5InputProjection.ScopedAnswer> restore(AnalysisWorkflow.Prepared input,AnalysisQuestionState state) {
        var payload=input.analyze().payload();
        var debt=V5RequestAssembler.object(payload.get("debt"));
        return AnalysisQuestionPolicy.restore(state,input.scope(),V5RequestAssembler.object(payload.get("context")),
                input.rules(),input.existingFunds(),input.optionalAccountCaps(),input.analyze().evidenceIds(),input.budget(),
                List.of(),rows(debt.get("quotes")),rows(payload.get("calculation_results")));
    }

    private List<V5InputProjection.ScopedAnswer> answer(AnalysisWorkflow.Prepared input,AnalysisQuestionState.Pending q,boolean skip) {
        var type=skip?AnswerType.SKIP:AnswerType.OPTION;
        var command=new AnswerInput(1,1L,type,skip?null:q.question().choices().getLast().optionId(),null,false);
        var value=q.resolve(command);
        var state=AnalysisQuestionState.empty().withPending(q).answered(q,value,type,"key",
                new AnalysisRunState.Receipt("hash",1),false);
        var json=JsonMapper.builder().build();
        return restore(input,json.readValue(json.writeValueAsString(state),AnalysisQuestionState.class));
    }

    @Test
    @DisplayName("두지는 검산된 추가 투자액만 선택하고 기존 정기이체와 공통 사실은 변경하지 않는다")
    void investmentAmountAndRoleIsolation() {
        var input=input(List.of());
        var q=ask(input,"dooji",RoleAllocationQuestion.INVESTMENT,0,200,"local_preference");
        assertEquals(List.of(0L,200L),q.allowedAmounts());
        assertFalse(q.global());assertFalse(q.question().allowDirectAmount());
        assertFalse(schema.writeJson(q).contains("PRIVATE_"));
        assertEquals(200L,q.question().choices().getLast().amountKrw());
        assertThrows(BusinessException.class,()->ask(input,"dooji",RoleAllocationQuestion.INVESTMENT,0,199,"local_preference"));
        assertThrows(BusinessException.class,()->ask(input,"pudding",RoleAllocationQuestion.INVESTMENT,0,200,"local_preference"));
        assertThrows(BusinessException.class,()->ask(input,"dooji",RoleAllocationQuestion.INVESTMENT,0,200,"global_constraint"));
        assertThrows(BusinessException.class,()->q.resolve(new AnswerInput(1,1L,AnswerType.DIRECT_AMOUNT,null,200L,false)));
        var answers=answer(input,q,false);
        assertEquals(1,projection.answersFor("dooji",input.scope().runId().toString(),1,answers).privateAnswers().size());
        for(String other:List.of("common","pudding","wibee")) {
            var projected=projection.answersFor(other,input.scope().runId().toString(),1,answers);
            assertTrue(projected.privateAnswers().isEmpty());assertTrue(projected.common().isEmpty());
        }
        var mandatory=row("purpose","SECURITIES_DEPOSIT","option_id",AnalysisCandidateVerifier.SCHEDULED_SECURITIES_PREFIX+"test",
                "new_allocation_krw",100);
        var extra=row("purpose","SECURITIES_DEPOSIT","option_id","extra-invest","new_allocation_krw",200);
        var checked=row("candidate",row("items",List.of(mandatory,extra)));
        assertDoesNotThrow(()->AnalysisQuestionPolicy.verifyPreference("dooji",checked,answers));
        var wrong=row("candidate",row("items",List.of(mandatory)));
        assertThrows(BusinessException.class,()->AnalysisQuestionPolicy.verifyPreference("dooji",wrong,answers));
        assertDoesNotThrow(()->AnalysisQuestionPolicy.verifyPreference("pudding",wrong,answers));
        assertDoesNotThrow(()->AnalysisQuestionPolicy.verifyPreference("dooji",wrong,answer(input,q,true)));
        var resumed=new AnalysisWorkflow.Prepared(input.scope(),input.analyze(),input.budget(),input.rules(),
                null,input.existingFunds(),answers,input.optionalAccountCaps());
        assertThrows(BusinessException.class,()->ask(resumed,"dooji",RoleAllocationQuestion.INVESTMENT,0,200,"local_preference"));
    }

    @Test
    @DisplayName("정상적인 선택 출금 한도 부족은 질문 불가지만 서버 불변식 오류는 전파한다")
    void proofDoesNotSwallowServerInvariantFailure() {
        var input=input(List.of());
        var insufficient=new AnalysisWorkflow.Prepared(input.scope(),input.analyze(),input.budget(),input.rules(),
                null,input.existingFunds(),List.of(),Map.of("account-1",99L));
        assertEquals(ErrorCode.INVALID_ANSWER,assertThrows(BusinessException.class,()->
                ask(insufficient,"dooji",RoleAllocationQuestion.INVESTMENT,0,200,"local_preference")).getErrorCode());
        // 실제 후보 검증기의 내부 불변식을 위반한다. 금액과 근거 ID는 그대로여서 매칭 자체는 성공한다.
        var rules=input.rules().stream().map(rule->{
            if(!rule.required() || !"LIVING_RESERVE".equals(rule.limits().category())) return rule;
            var broken=new java.util.LinkedHashMap<>(rule.option());
            broken.put("calculation_refs",List.of());
            return new AnalysisCandidateVerifier.Rule(rule.limits(),broken,rule.required());
        }).toList();
        var corrupted=new AnalysisWorkflow.Prepared(input.scope(),input.analyze(),input.budget(),rules,
                null,input.existingFunds(),List.of(),input.optionalAccountCaps());
        var failure=assertThrows(IllegalStateException.class,()->
                ask(corrupted,"dooji",RoleAllocationQuestion.INVESTMENT,0,200,"local_preference"));
        assertEquals("검산 근거 누락",failure.getMessage());
    }

    @Test
    @DisplayName("위비 날짜 질문의 공개 금액은 null이고 서버 선택지의 실제 날짜/옵션을 재검증한다")
    void repaymentDateIsNotAnAmount() {
        var input=input(List.of());
        var q=ask(input,"wibee",RoleAllocationQuestion.REPAYMENT_DAY,0,10,"local_preference");
        assertEquals(List.of(0L,10L),q.allowedAmounts());
        assertTrue(q.question().choices().stream().allMatch(c->c.amountKrw()==null));
        assertEquals(List.of("DATE","CONDITION"),q.question().affects());
        assertTrue(q.question().choices().getLast().label().contains("2026-12-05"));
        assertThrows(BusinessException.class,()->ask(input,"wibee",RoleAllocationQuestion.REPAYMENT_DAY,0,11,"local_preference"));
        var answers=answer(input,q,false);
        var valid=row("candidate",row("items",List.of(row("purpose","EXTRA_REPAYMENT","option_id","wait-loan","execution_day",10))));
        var invalid=row("candidate",row("items",List.of(row("purpose","EXTRA_REPAYMENT","option_id","today-loan","execution_day",0))));
        assertDoesNotThrow(()->AnalysisQuestionPolicy.verifyPreference("wibee",valid,answers));
        assertEquals(ErrorCode.INVALID_ANSWER,assertThrows(BusinessException.class,
                ()->AnalysisQuestionPolicy.verifyPreference("wibee",invalid,answers)).getErrorCode());
        assertDoesNotThrow(()->AnalysisQuestionPolicy.verifyPreference("dooji",invalid,answers));
        assertEquals(10L,q.resolve(new AnswerInput(1,1L,AnswerType.OPTION,q.question().choices().getLast().optionId(),null,false)));
        // 오늘(상대일 0)은 유효한 날짜 선택이지 미확인/null이 아니다.
        assertEquals(0L,q.resolve(new AnswerInput(1,1L,AnswerType.OPTION,q.question().choices().getFirst().optionId(),null,false)));
        assertNull(q.resolve(new AnswerInput(1,1L,AnswerType.SKIP,null,null,false)));
        assertThrows(BusinessException.class,()->q.resolve(new AnswerInput(1,1L,AnswerType.DIRECT_AMOUNT,null,10L,false)));
        assertThrows(BusinessException.class,()->q.resolve(new AnswerInput(1,1L,AnswerType.OPTION,q.question().choices().getLast().optionId(),null,true)));
        assertThrows(BusinessException.class,()->q.resolve(new AnswerInput(1,1L,AnswerType.OPTION,"other",null,false)));
        var local=AnalysisQuestionPolicy.localContext("wibee",V5RequestAssembler.object(input.analyze().payload().get("context")),answers);
        assertTrue(schema.writeJson(local).contains("wait-loan"));
        assertNull(AnalysisQuestionPolicy.localContext("dooji",V5RequestAssembler.object(input.analyze().payload().get("context")),answers));
        assertNull(AnalysisQuestionPolicy.localContext("wibee",V5RequestAssembler.object(input.analyze().payload().get("context")),answer(input,q,true)));
    }

    @Test
    @DisplayName("위비 상환일 질문은 동일 원금 견적과 비용 비교 근거가 복원 시에도 있어야 한다")
    void repaymentDateRequiresComparableQuotesOnRestore() {
        var input=input(List.of());
        var q=ask(input,"wibee",RoleAllocationQuestion.REPAYMENT_DAY,0,10,"local_preference");
        var state=AnalysisQuestionState.empty().withPending(q).answered(q,10L,AnswerType.OPTION,"key",
                new AnalysisRunState.Receipt("hash",1),false);
        var json=JsonMapper.builder().build();
        var restored=json.readValue(json.writeValueAsString(state),AnalysisQuestionState.class);
        assertEquals(1,restore(input,restored).size());
        var payload=input.analyze().payload();
        var quotes=rows(V5RequestAssembler.object(payload.get("debt")).get("quotes"));
        var calculations=rows(payload.get("calculation_results"));
        // 같은 분석 버전에서 견적 하나 또는 비교 비용 근거가 없어지면 저장 답변도 재사용하지 않는다.
        var changed=new java.util.LinkedHashMap<>(quotes.getLast());
        changed.put("principal_krw",101L);
        for(var altered:List.of(
                row("debt",row("quotes",List.of(quotes.getFirst())),"calculation_results",calculations),
                row("debt",row("quotes",List.of(quotes.getFirst(),changed)),"calculation_results",calculations),
                row("debt",row("quotes",quotes),"calculation_results",List.of()))) {
            var revised=new java.util.LinkedHashMap<>(payload);
            revised.putAll(altered);
            var req=new V5RequestAssembler.Request(input.analyze().key(),input.scope().runId().toString(),1,
                    revised,input.analyze().evidenceIds());
            var unavailable=new AnalysisWorkflow.Prepared(input.scope(),req,input.budget(),input.rules(),null,
                    input.existingFunds(),List.of(),input.optionalAccountCaps());
            assertThrows(BusinessException.class,()->ask(unavailable,"wibee",RoleAllocationQuestion.REPAYMENT_DAY,0,10,"local_preference"));
            assertEquals(ErrorCode.STALE_VERSION,assertThrows(BusinessException.class,()->restore(unavailable,restored)).getErrorCode());
        }
    }
}
