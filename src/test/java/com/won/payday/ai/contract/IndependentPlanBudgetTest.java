package com.won.payday.ai.contract;

import com.won.payday.global.exception.BusinessException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import static org.junit.jupiter.api.Assertions.*;

/** 독립 v1 사례를 실제 서버 범위 검증에 연결한다. 실제 모델/DB 호출 없음. */
class IndependentPlanBudgetTest {
    private final V5JsonSchemaValidator schema = new V5JsonSchemaValidator();
    private final V5WireGuard guard = new V5WireGuard(schema);

    private List<Map<?,?>> cases(String file) throws Exception {
        var root = schema.readObject(new ClassPathResource("fixtures/verification/v1/" + file)
                .getContentAsString(StandardCharsets.UTF_8));
        return ((List<?>) root.get("cases")).stream().<Map<?,?>>map(v -> (Map<?,?>) v).toList();
    }

    private Map<?,?> fields(String file, String id, String field) throws Exception {
        return (Map<?,?>) cases(file).stream().filter(c -> id.equals(c.get("id")))
                .findFirst().orElseThrow().get(field);
    }

    @Test
    @DisplayName("기존 58개 독립 사례 ID와 기대값을 일대일로 보존한다")
    void originalFixtureIdsAreComplete() throws Exception {
        Set<String> fixed = Set.of("S01","S03","S07","S13","S04","S05","L02","L04","L06","L09",
                "I01","I03","I04","C01","C02","C03","C05","C08","C09","C11","D01","D05","D06","D09",
                "L12","S21","P01-RATIO","P01-EXEC","P01-CASH","A01","A02","A03","A04","A05","A06",
                "A07","A08","A09","A10","T01","T02","T03","T04","T05","M01","M02","M03","L11","L13",
                "L-PARTIAL","L01","C12","C13","D12","D13","D14","D15","D16");
        assertEquals(58,fixed.size());
        for (String file : List.of("case-inputs.json","expected-results.json")) {
            var ids = new HashSet<String>();
            for (var row : cases(file)) {
                assertTrue(ids.add((String)row.get("id")), "duplicate case ID");
                assertNotNull(row.get(file.equals("case-inputs.json")?"inputs":"expected"));
            }
            assertEquals(fixed, ids, file);
        }
        var expected = schema.readObject(new ClassPathResource("fixtures/verification/v1/expected-results.json")
                .getContentAsString(StandardCharsets.UTF_8));
        assertEquals(Boolean.TRUE, expected.get("neverSendToLlm"));
    }

    @Test
    @DisplayName("A03 원금 초과 및 A06 역할 요청 합계 초과는 서버 원금 범위 검증에서 차단한다")
    void independentlyRejectsOverAllocation() throws Exception {
        for (String id : List.of("A03","A06")) {
            var in = fields("case-inputs.json", id, "inputs");
            var exp = fields("expected-results.json", id, "expected");
            boolean a03 = "A03".equals(id);
            long budget = ((Number) in.get(a03?"budget":"assignedBudget")).longValue();
            var amounts = (List<?>)in.get(a03?"allocationAmounts":"agentRequests");
            long first = ((Number)amounts.get(0)).longValue(), second = ((Number)amounts.get(1)).longValue();
            var ranges = List.of(range("o1","a1",budget),range("o2","a2",budget));
            // 정상 대조: 각 항목은 자체 범위에서 합법이고 합계가 원금과 일치한다.
            assertEquals(2,guard.matchPlan(plan(first,budget-first),budget,ranges,Set.of("e1")).size(),id);
            assertEquals(Boolean.TRUE,exp.get(a03?"rejectOrReanalyse":"reconcileAndReanalyse"),id);
            var failure = assertThrows(V5WireGuard.PlanRejected.class,
                    () -> guard.matchPlan(plan(first,second),budget,ranges,Set.of("e1")),id);
            assertEquals(V5WireGuard.PlanRejected.Reason.BUDGET,failure.reason(),id);
        }
        // A06의 실제 재분석 및 전체 후보 재검산은 별도 통합 검증.
    }

    private V5WireGuard.AllowedOptionRange range(String id,String account,long budget) {
        return new V5WireGuard.AllowedOptionRange(id,null,"EXTRA_CASH_RESERVE",account,null,null,
                1,budget,1,null,Set.of("e1"));
    }

    private Map<String,Object> plan(long first,long second) {
        return Map.of("type","PLAN","payload",Map.of("items",List.of(line("a1",first),line("a2",second)),
                "premises",List.of(),"benefit","합성","tradeoff","합성","evidence_ids",List.of("e1")));
    }

    private Map<String,Object> line(String account,long amount) {
        var item = new LinkedHashMap<String,Object>();
        item.put("category","EXTRA_CASH_RESERVE");
        item.put("amount_krw",amount);
        item.put("account_ref",account);
        item.put("execution_day",null);
        item.put("evidence_ids",List.of("e1"));
        return item;
    }
}
