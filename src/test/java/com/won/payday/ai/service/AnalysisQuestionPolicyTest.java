package com.won.payday.ai.service;

import static com.won.payday.ai.service.V5ReservationProjection.row;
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

class AnalysisQuestionPolicyTest {
    private final V5JsonSchemaValidator schema=new V5JsonSchemaValidator();
    private final V5WireGuard guard=new V5WireGuard(schema);

    // 테스트 전용 완전한 계획의 형식·검증 범위: 800원 필수 + 200원 재량.
    // 실제 금융 상품/시연 기대값이 아니라 명시적으로 고정한 계약 테스트용 합성 옵션이다.
    private AnalysisWorkflow.Prepared input(List<V5InputProjection.ScopedAnswer> answers) {
        var scope=new V5RequestAssembler.Scope(1,UUID.randomUUID(),1,OffsetDateTime.parse("2026-11-25T12:00:00+09:00"));
        var context=row("run_id",scope.runId().toString(),"snapshot_id","test","revision",1,"data_version",1,
                "contract_version","5.0.0-review","calculation_policy_version","test","score_policy_version","test",
                "currency","KRW","rate_unit","DECIMAL_RATIO","tax_basis","UNKNOWN","timezone","Asia/Seoul",
                "next_payday",30,"comparison_end_day",40);
        var rules=List.of(
                AnalysisFinancialInputs.rule(AnalysisFinancialInputs.option("LIVING_RESERVE","account-1",800,800,List.of("ev1"))),
                AnalysisFinancialInputs.rule(AnalysisFinancialInputs.option("EXTRA_CASH_RESERVE","account-1",200,1,List.of("ev1"))),
                debt(100),debt(200));
        var request=new V5RequestAssembler.Request("common.analyze",scope.runId().toString(),1,row("context",context),Set.of("ev1"));
        return new AnalysisWorkflow.Prepared(scope,request,1000,rules,null,Map.of(),answers,Map.of("account-1",200L));
    }

    private AnalysisCandidateVerifier.Rule debt(long value) {
        var option=AnalysisFinancialInputs.option("EXTRA_REPAYMENT","account-1",value,value,List.of("ev1"));
        option.put("option_id","debt-"+value);
        option.put("target_ref","loan-"+value);
        option.put("alternative_group","loan");
        option.put("quote_ref","quote-"+value);
        option.put("execution_day",0);
        option.put("execution_total_krw",value);
        return AnalysisFinancialInputs.rule(option);
    }

    private V5ModelGateway.WireResult proposal(String role,String stage,String scope,String topic,long a,long b) {
        return new V5ModelGateway.WireResult("request",role,stage,row("type","QUESTION","payload",row(
                "question_id","model-id","context",topic,"question","PRIVATE_MODEL_RAW",
                "scope",scope,"choices",List.of(row("label","PRIVATE_LABEL","value",a,"effect","PRIVATE_EFFECT"),
                    row("label","PRIVATE_LABEL2","value",b,"effect","PRIVATE_EFFECT2")),"evidence_ids",List.of("ev1"))));
    }

    @Test
    @DisplayName("서버가 검산한 두 금액만 질문으로 표시하고 모델 원문은 보존하지 않는다")
    void provesAlternativesAndReplacesModelText() {
        var input=input(List.of());
        var q=AnalysisQuestionPolicy.accept(guard,input,input.analyze(),
                proposal("common","analyze","global_constraint",AnalysisQuestionPolicy.TOPIC,200,100),"sync");
        assertTrue(q.global());
        assertEquals(List.of(0L,100L,200L),q.allowedAmounts());
        assertTrue(q.question().allowDirectAmount());
        assertFalse(q.question().questionId().equals("model-id"));
        assertFalse(schema.writeJson(q).contains("PRIVATE_"));
        assertNull(q.factPackVersion());
        assertEquals(0L,q.resolve(new AnswerInput(1,null,AnswerType.DIRECT_AMOUNT,null,0L,true)));
        assertThrows(BusinessException.class,()->q.resolve(new AnswerInput(1,null,AnswerType.DIRECT_AMOUNT,null,1L,true)));
        assertThrows(BusinessException.class,()->q.resolve(new AnswerInput(1,null,AnswerType.OPTION,
                q.question().choices().getFirst().optionId(),null,false)));
        assertNull(q.resolve(new AnswerInput(1,null,AnswerType.SKIP,null,null,false)));
        assertThrows(BusinessException.class,()->AnalysisQuestionPolicy.accept(guard,input,input.analyze(),
                proposal("common","analyze","global_constraint",AnalysisQuestionPolicy.TOPIC,200,199),"sync"));
        assertThrows(BusinessException.class,()->AnalysisQuestionPolicy.accept(guard,input,input.analyze(),
                proposal("common","analyze","fact","other",200,100),"sync"));
    }

    @Test
    @DisplayName("개인 직접 입력은 해당 역할에만 전달하고 후보에서도 정확한 현금액을 확인한다")
    void localAnswerStaysPrivateAndIsEnforced() {
        var input=input(List.of());
        var request=new V5RequestAssembler.Request("pudding.prepare",input.scope().runId().toString(),1,
                input.analyze().payload(),Set.of("ev1"));
        var pending=AnalysisQuestionPolicy.accept(guard,input,request,
                proposal("pudding","prepare","local_preference",AnalysisQuestionPolicy.TOPIC,200,100),"sync");
        var state=AnalysisQuestionState.empty().withPending(pending).answered(pending,0L,AnswerType.DIRECT_AMOUNT,
                "key",new AnalysisRunState.Receipt("hash",1),false);
        var json=JsonMapper.builder().build();
        state=json.readValue(json.writeValueAsString(state),AnalysisQuestionState.class);
        var context=V5RequestAssembler.object(input.analyze().payload().get("context"));
        var answers=AnalysisQuestionPolicy.restore(state,input.scope(),context,input.rules(),input.existingFunds(),
                input.optionalAccountCaps(),input.analyze().evidenceIds(),input.budget());
        var projection=new V5InputProjection(schema,guard);
        assertEquals(1,projection.answersFor("pudding",input.scope().runId().toString(),1,answers).privateAnswers().size());
        assertTrue(projection.answersFor("wibee",input.scope().runId().toString(),1,answers).privateAnswers().isEmpty());
        assertTrue(projection.answersFor("common",input.scope().runId().toString(),1,answers).common().isEmpty());
        assertNotNull(AnalysisQuestionPolicy.localContext("pudding",context,answers));
        assertNull(AnalysisQuestionPolicy.localContext("wibee",context,answers));
        var wrong=row("candidate",row("items",List.of(row("purpose","EXTRA_CASH_RESERVE","new_allocation_krw",100))));
        assertThrows(BusinessException.class,()->AnalysisQuestionPolicy.verifyPreference("pudding",wrong,answers));
        assertDoesNotThrow(()->AnalysisQuestionPolicy.verifyPreference("wibee",wrong,answers));
        assertDoesNotThrow(()->AnalysisQuestionPolicy.verifyPreference("pudding",row("candidate",row("items",List.of())),answers));
        var answered=new AnalysisWorkflow.Prepared(input.scope(),input.analyze(),input.budget(),input.rules(),null,
                input.existingFunds(),answers,input.optionalAccountCaps());
        assertThrows(BusinessException.class,()->AnalysisQuestionPolicy.accept(guard,answered,request,
                proposal("pudding","prepare","local_preference",AnalysisQuestionPolicy.TOPIC,200,100),"sync"));
    }

    @Test
    @DisplayName("공통 추가 현금 확정 후 개인 질문은 차단하고 공통 SKIP 후에는 개인 질문을 허용한다")
    void confirmedCommonCashSuppressesPrivateQuestionButSkipAllowsIt() {
        var original=input(List.of());
        var global=AnalysisQuestionPolicy.accept(guard,original,original.analyze(),
                proposal("common","analyze","global_constraint",AnalysisQuestionPolicy.TOPIC,200,100),"sync");
        var request=new V5RequestAssembler.Request("wibee.prepare",original.scope().runId().toString(),1,
                original.analyze().payload(),original.analyze().evidenceIds());
        var modelQuestion=proposal("wibee","prepare","local_preference",AnalysisQuestionPolicy.TOPIC,200,100);
        for (Long amount : java.util.Arrays.asList(100L,0L,null)) {
            var answer=new V5InputProjection.ScopedAnswer(original.scope().runId().toString(),1,null,
                    global.wireQuestion(),row("question_id",global.question().questionId(),"answer",amount),
                    amount!=null && amount==0L?Set.of(0L):Set.of());
            var answered=new AnalysisWorkflow.Prepared(original.scope(),original.analyze(),original.budget(),
                    original.rules(),null,original.existingFunds(),List.of(answer),original.optionalAccountCaps());
            if (amount==null) {
                assertDoesNotThrow(()->AnalysisQuestionPolicy.accept(guard,answered,request,modelQuestion,"sync"));
            } else {
                assertEquals(ErrorCode.INVALID_ANSWER,assertThrows(BusinessException.class,()->
                        AnalysisQuestionPolicy.accept(guard,answered,request,modelQuestion,"sync")).getErrorCode());
            }
        }
    }

    @Test
    @DisplayName("JSON 소수·지수 표기 금액과 소수 버전은 정수 값으로 반올림되어도 422로 거절한다")
    @SuppressWarnings("unchecked")
    void rejectsFloatingPointJsonTokens() throws Exception {
        var mapper=JsonMapper.builder().build();
        String template="""
                {"revision":1,"factPackVersion":null,"answerType":"DIRECT_AMOUNT",
                 "globalApplicationConfirmed":true,"amountKrw":%s}
                """;
        for (String token : List.of("100000.0","100000.00000000000001","100000.5","1e5")) {
            Map<String,Object> body=(Map<String,Object>)mapper.readValue(template.formatted(token),Map.class);
            var failure=assertThrows(BusinessException.class,()->AnswerInput.fromJson(body),token);
            assertEquals(ErrorCode.INVALID_ANSWER,failure.getErrorCode(),token);
            assertEquals(422,failure.getErrorCode().getStatus().value(),token);
        }
        Map<String,Object> whole=(Map<String,Object>)mapper.readValue(template.formatted("100000"),Map.class);
        assertEquals(100000L,AnswerInput.fromJson(whole).amountKrw());
        whole.put("amountKrw",100000L);
        assertEquals(100000L,AnswerInput.fromJson(whole).amountKrw());
        whole.put("amountKrw",new java.math.BigInteger("100000"));
        assertEquals(100000L,AnswerInput.fromJson(whole).amountKrw());
        whole.put("amountKrw",new java.math.BigInteger("9223372036854775808"));
        assertEquals(ErrorCode.INVALID_ANSWER,assertThrows(BusinessException.class,
                ()->AnswerInput.fromJson(whole)).getErrorCode());
        whole.put("amountKrw",100000);
        whole.put("revision",1.0);
        assertEquals(ErrorCode.INVALID_ANSWER,assertThrows(BusinessException.class,
                ()->AnswerInput.fromJson(whole)).getErrorCode());
        whole.put("revision",1);
        whole.put("factPackVersion",1.0);
        assertEquals(ErrorCode.INVALID_ANSWER,assertThrows(BusinessException.class,
                ()->AnswerInput.fromJson(whole)).getErrorCode());
    }

    @Test
    @DisplayName("조건부 REST 답변 키의 null 혼합·누락과 잘못된 직접 금액을 차단한다")
    void strictRestAnswerShape() {
        var body=row("revision",1,"factPackVersion",null,"answerType","SKIP","globalApplicationConfirmed",false);
        assertEquals(AnswerType.SKIP,AnswerInput.fromJson(body).answerType());
        body.put("optionId",null);
        assertEquals(ErrorCode.INVALID_ANSWER,assertThrows(BusinessException.class,()->AnswerInput.fromJson(body)).getErrorCode());
        body.remove("optionId");body.remove("factPackVersion");
        assertThrows(BusinessException.class,()->AnswerInput.fromJson(body));
        body.put("factPackVersion",null);body.put("answerType","DIRECT_AMOUNT");body.put("amountKrw","0");
        assertThrows(BusinessException.class,()->AnswerInput.fromJson(body));
        body.put("amountKrw",0);
        assertEquals(0L,AnswerInput.fromJson(body).amountKrw());
    }
}
