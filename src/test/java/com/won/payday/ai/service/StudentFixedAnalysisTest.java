package com.won.payday.ai.service;

import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.ai.contract.V5WireGuard;
import com.won.payday.global.exception.BusinessException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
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

    private static Map<String,Object> line(String category,String timing,long amount) {
        return Map.of("category",category,"timing",timing,"amountKrw",amount);
    }

    private static Map<String,Object> card(String role,List<Map<String,Object>> lines) {
        return Map.of("role",role,"lines",lines);
    }

    /** 문장에 쓰인 금액(만 원/원)이 모두 카드 배정 금액 중 하나인지 확인한다. */
    private static void onlyCardAmounts(StudentFixedAnalysis.Script script,List<Map<String,Object>> lines) {
        var allowed=new HashSet<Long>();
        lines.forEach(l->allowed.add(AnalysisCandidateVerifier.amount(l.get("amountKrw"))));
        var text=String.join(" ",script.opening(),String.join(" ",script.premises()),
                String.join(" ",script.advantages()),String.join(" ",script.drawbacks()));
        var matcher=Pattern.compile("([0-9][0-9,]*)(만 원|원)").matcher(text);
        while(matcher.find()) {
            long value=Long.parseLong(matcher.group(1).replace(",",""));
            if("만 원".equals(matcher.group(2))) value*=10_000;
            assertTrue(allowed.contains(value),text);
        }
    }

    @Test
    @DisplayName("학생 Mock 톤 문장은 검산 카드의 배정 금액만 사용하고 역할별 전략을 설명한다")
    void scriptUsesOnlyCardAmounts() {
        var common=List.of(line("LIVING","KEEP",1_250_000L),line("REQUIRED_DEBT","KEEP",100_000L),
                line("SAVING","KEEP",300_000L));
        var doojiLines=new java.util.ArrayList<>(common);
        doojiLines.add(line("INVESTMENT","NOW",1_050_000L)); doojiLines.add(line("EXTRA_CASH","KEEP",400_000L));
        var dooji=StudentFixedAnalysis.script(card("DOOJI",doojiLines));
        assertEquals("상환금 10만 원과 생활비는 먼저 챙겼어요. 남은 돈 중 40만 원은 바로 쓸 수 있게 두고, "
                +"105만 원만 증권계좌로 옮겨요. 오늘은 예수금으로 두고 매수 여부는 나중에 결정해도 돼요.",dooji.opening());
        onlyCardAmounts(dooji,doojiLines);

        var puddingLines=new java.util.ArrayList<>(common);
        puddingLines.add(line("EXTRA_CASH","KEEP",1_450_000L));
        var pudding=StudentFixedAnalysis.script(card("PUDDING",puddingLines));
        assertTrue(pudding.opening().startsWith("생활비 125만 원을 먼저 챙기고, 남은 145만 원은 급여통장에 여유금으로"));
        onlyCardAmounts(pudding,puddingLines);

        var wibeeLines=new java.util.ArrayList<>(common);
        wibeeLines.add(line("SAVING","NOW",800_000L)); wibeeLines.add(line("EXTRA_CASH","KEEP",650_000L));
        var wibee=StudentFixedAnalysis.script(card("WIBEE",wibeeLines));
        assertEquals("자동적금 30만 원은 그대로 두고, 오늘 80만 원을 자유적금에 더 넣어봐요. "
                +"만기 전에 꺼낼 일이 없도록 65만 원은 급여통장에 남겨요.",wibee.opening());
        onlyCardAmounts(wibee,wibeeLines);

        // 추가 납입 옵션이 없으면 여유금 설명으로 바뀌고 없는 금액을 만들지 않는다.
        var fallbackLines=new java.util.ArrayList<>(common);
        fallbackLines.add(line("EXTRA_CASH","KEEP",1_450_000L));
        var fallback=StudentFixedAnalysis.script(card("WIBEE",fallbackLines));
        assertFalse(fallback.opening().contains("자유적금에 더"));
        onlyCardAmounts(fallback,fallbackLines);
        for(var script:List.of(dooji,pudding,wibee,fallback)) {
            assertEquals(1,script.premises().size());
            assertEquals(1,script.advantages().size());
            assertEquals(1,script.drawbacks().size());
        }
        assertEquals("1,234,567원",StudentFixedAnalysis.won(1_234_567L));
        assertEquals("145만 원",StudentFixedAnalysis.won(1_450_000L));
    }
}
