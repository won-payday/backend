package com.won.payday.ai.service;

import com.won.payday.ai.contract.V5WireGuard;
import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.global.exception.BusinessException;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class V5ContinuationTest {
    private final V5JsonSchemaValidator schema=new V5JsonSchemaValidator();
    private final V5Continuation service=new V5Continuation(new V5WireGuard(schema),schema);
    @Test void 동일계산은근거순서와무관하게차단한다() {
        var response=schema.readObject("""
            {"type":"CALC","payload":{"operation":"REQUIRED_PAYMENT","inputs":{"target_ref":"loan-1"},"evidence_ids":["ev-1"]}}
            """);
        var request=new V5RequestAssembler.Request("common.analyze","run",1,Map.of(),Set.of("ev-1"));
        var result=new V5ModelGateway.WireResult("req","common","analyze",response);
        var scope=new V5Continuation.CalcScope(Map.of("REQUIRED_PAYMENT",Set.of("loan-1")),Set.of(),30,30,Set.of());
        assertEquals(V5Continuation.Action.CALCULATE,service.decide(request,result,Set.of(),Set.of(),null,scope));
        assertThrows(BusinessException.class,()->service.decide(request,result,Set.of(),Set.of(service.signature(response)),null,scope));
    }
}
