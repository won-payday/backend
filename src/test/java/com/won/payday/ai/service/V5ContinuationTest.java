package com.won.payday.ai.service;

import com.won.payday.ai.contract.V5WireGuard;
import com.won.payday.ai.contract.V5JsonSchemaValidator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import java.util.Map;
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
}
