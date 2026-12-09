package com.won.payday.ai.service;

import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.ai.contract.V5WireGuard;
import com.won.payday.global.exception.BusinessException;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class StudentFixedAnalysisTest {
    @Test
    @DisplayName("합성 고정 전략은 세 역할별 필수금과 원금을 보존하고 같은 검산 원천에서 동일한 제안을 반환한다")
    void sameValidatedInputSamePlan() throws Exception {
        var schema=new V5JsonSchemaValidator();
        var guard=new V5WireGuard(schema);
        var input=LiveAiComparisonFixture.create(schema,guard).input();
        var context=V5RequestAssembler.object(input.analyze().payload().get("context"));
        var verifier=new AnalysisCandidateVerifier(guard);
        for(String role:AnalysisWorkflow.SEATS) {
            var request=new V5RequestAssembler.Request(role+".prepare",input.scope().runId().toString(),
                    input.scope().dataVersion(),Map.of(),input.analyze().evidenceIds());
            var result=StudentFixedAnalysis.respond(input,request);
            assertEquals(result.response(),StudentFixedAnalysis.respond(input,request).response());
            var checked=verifier.verify(input.scope(),role,context,result.response(),input.budget(),input.rules(),
                    input.analyze().evidenceIds(),input.existingFunds(),input.optionalAccountCaps());
            var items=AnalysisCandidateVerifier.rows(V5RequestAssembler.object(checked.get("candidate")).get("items"));
            assertEquals(1000L,items.stream().mapToLong(i->AnalysisCandidateVerifier.amount(i.get("new_allocation_krw"))).sum());
            assertEquals(500L,items.stream().filter(i->"LIVING_RESERVE".equals(i.get("purpose")))
                    .mapToLong(i->AnalysisCandidateVerifier.amount(i.get("new_allocation_krw"))).sum());
            assertEquals("dooji".equals(role)?300L:0L,items.stream().filter(i->"SECURITIES_DEPOSIT".equals(i.get("purpose")))
                    .mapToLong(i->AnalysisCandidateVerifier.amount(i.get("new_allocation_krw"))).sum());
        }
        var unsupported=new V5RequestAssembler.Request("common.compare",input.scope().runId().toString(),
                input.scope().dataVersion(),Map.of(),input.analyze().evidenceIds());
        assertThrows(BusinessException.class,()->StudentFixedAnalysis.respond(input,unsupported));
    }
}
