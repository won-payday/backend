package com.won.payday.ai.service;

import com.won.payday.ai.contract.V5WireGuard;
import com.won.payday.ai.contract.V5JsonSchemaValidator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import java.util.Map;
import java.util.List;
import java.util.HashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class V5ContinuationTest {
    private final V5JsonSchemaValidator schema=new V5JsonSchemaValidator();
    private final V5Continuation service=new V5Continuation(new V5WireGuard(schema),schema);
    @Test
    @DisplayName("동일 계산은 근거 순서와 무관하게 반복 요청을 차단한다")
    void duplicateCalculationIsRejectedRegardlessOfEvidenceOrder() {
        var response=schema.readObject("""
            {"type":"CALC","payload":{"operation":"REQUIRED_PAYMENT","inputs":{"target_ref":"loan-1"},"evidence_ids":["ev-1"]}}
            """);
        var request=new V5RequestAssembler.Request("common.analyze","run",1,Map.of(),Set.of("ev-1"));
        var result=new V5ModelGateway.WireResult("req","common","analyze",response);
        var scope=new V5Continuation.CalcScope(Map.of("REQUIRED_PAYMENT",Set.of("loan-1")),Set.of(),30,30,Set.of());
        assertEquals(V5Continuation.Action.CALCULATE,service.decide(request,result,Set.of(),Set.of(),null,scope));
        assertThrows(IllegalStateException.class,()->service.decide(request,result,Set.of(),Set.of(service.signature(response)),null,scope));
    }

    private Map<String,Object> context() {
        return schema.readObject("""
            {"run_id":"run","snapshot_id":"snapshot","revision":1,"data_version":1,"contract_version":"5.0.0-review",
             "calculation_policy_version":"review","score_policy_version":"review","currency":"KRW","rate_unit":"DECIMAL_RATIO",
             "tax_basis":"UNKNOWN","timezone":"Asia/Seoul","comparison_end_day":30,"next_payday":30}
            """);
    }

    @Test
    @DisplayName("잘못된 CALC는 계산하지 않고 REJECTED로 재개하며 교정 한도 소진 시 BLOCKED")
    void rejectsModelErrorAndBoundsCorrections() {
        var response=schema.readObject("""
            {"type":"CALC","payload":{"operation":"DEBT_QUOTE","inputs":{"target_ref":"foreign-ref","amount_krw":100,"execution_day":1},"evidence_ids":["ev-1"]}}
            """);
        var request=new V5RequestAssembler.Request("common.analyze","run",1,Map.of("context",context()),Set.of("ev-1"));
        var scope=new V5Continuation.CalcScope(Map.of("DEBT_QUOTE",Set.of("loan-1")),Set.of(),30,29,Set.of());
        var called=new AtomicInteger();
        var first=service.handleCalculation(request,new V5ModelGateway.WireResult("req-1","common","analyze",response),
                context(),scope,List.of(),Set.of(),1,()->{called.incrementAndGet();throw new AssertionError();});
        assertEquals(V5Continuation.CalculationAction.RESUME,first.action());
        assertEquals("REJECTED",first.calculation().get("status"));
        assertEquals(0,first.remainingCorrections());
        assertNull(first.calculation().get("option"));
        assertFalse(schema.writeJson(first.calculation()).contains("foreign-ref"));
        var second=service.handleCalculation(request,new V5ModelGateway.WireResult("req-2","common","analyze",response),
                context(),scope,first.calculations(),first.seenSignatures(),first.remainingCorrections(),
                ()->{called.incrementAndGet();throw new AssertionError();});
        assertEquals(V5Continuation.CalculationAction.BLOCKED,second.action());
        assertEquals(2,second.calculations().size());
        assertEquals(0,called.get());
    }

    @Test
    @DisplayName("계산기의 거절 결과는 재개하고 동일 계산 반복은 차단하며 내부 오류를 삼키지 않는다")
    void preservesInternalFailureAndBlocksRepeatedCalculation() {
        var response=schema.readObject("""
            {"type":"CALC","payload":{"operation":"DEBT_QUOTE","inputs":{"target_ref":"loan-1","amount_krw":100,"execution_day":1},"evidence_ids":["ev-1"]}}
            """);
        var request=new V5RequestAssembler.Request("common.analyze","run",1,Map.of("context",context()),Set.of("ev-1"));
        var scope=new V5Continuation.CalcScope(Map.of("DEBT_QUOTE",Set.of("loan-1")),Set.of(),30,29,Set.of());
        var result=new V5ModelGateway.WireResult("req-1","common","analyze",response);
        var c=context();
        var first=service.handleCalculation(request,result,c,scope,List.of(),Set.of(),2,
                ()->V5Continuation.rejectedCalculation(schema,c,"req-1","CALC_EXECUTION_DAY_INVALID","실행일 확인 필요"));
        assertEquals(V5Continuation.CalculationAction.RESUME,first.action());
        assertEquals(1,first.remainingCorrections());
        var repeated=service.handleCalculation(request,new V5ModelGateway.WireResult("req-2","common","analyze",response),
                c,scope,first.calculations(),first.seenSignatures(),first.remainingCorrections(),()->{throw new AssertionError();});
        assertEquals(V5Continuation.CalculationAction.BLOCKED,repeated.action());
        assertEquals("REJECTED",repeated.calculation().get("status"));
        assertThrows(IllegalStateException.class,()->service.handleCalculation(request,result,c,scope,List.of(),Set.of(),2,
                ()->{throw new IllegalStateException("내부 상태 오류");}));
        var invalid=new HashMap<>(c);
        invalid.put("data_version",2);
        assertThrows(IllegalStateException.class,()->service.handleCalculation(request,result,invalid,scope,List.of(),Set.of(),2,
                ()->{throw new AssertionError();}));
        var wrongSnapshot=new HashMap<>(c);
        wrongSnapshot.put("snapshot_id","other-snapshot");
        assertThrows(IllegalStateException.class,()->service.handleCalculation(request,result,wrongSnapshot,scope,List.of(),Set.of(),2,
                ()->{throw new AssertionError();}));
    }
}
