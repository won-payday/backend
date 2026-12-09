package com.won.payday.ai.contract;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class V5PromptAppendixTest {
    private final V5JsonSchemaValidator schema = new V5JsonSchemaValidator();

    @Test
    void allRegisteredStagesIncludeExactOutputSchema() throws Exception {
        var registry = schema.readObject(resource("prompts/personas-v5/registry.json"));
        // #135 계약 재승인 전 잠금. develop의 시연 후보 모델 목록(gpt-5.4-mini)은 이력/향후 승인 대상으로 보존한다.
        assertEquals(Boolean.FALSE,registry.get("activation_allowed"));
        assertEquals(Map.of("openai", List.of("gpt-5.4-mini"), "gemini", List.of("gemini-3.5-flash-lite")),
                object(registry.get("approved_models")));
        var entries = object(registry.get("entries"));
        assertEquals(14,entries.size());
        Set<String> stages = new HashSet<>();
        for (var entry : entries.entrySet()) {
            var metadata = object(entry.getValue());
            String[] key = entry.getKey().split("\\.", -1);
            assertEquals(2,key.length,entry.getKey());
            assertEquals(key[0],metadata.get("role"),entry.getKey());
            String stage = key[1];
            assertEquals(stage,metadata.get("stage"),entry.getKey());
            stages.add(stage);
            List<?> paths = (List<?>) metadata.get("prompt_files");
            String source = "team-source-1204/";
            assertEquals(List.of("prompts/personas-v5/" + source + entry.getKey() + ".txt",
                    "prompts/personas-v5/server-contract/common.txt",
                    "prompts/personas-v5/server-contract/" + stage + ".txt"),paths);
            for (Object path : paths) assertFalse(resource((String)path).isBlank());
            assertEquals("schemas/ai/v5/wire-" + stage + "-response.schema.json",metadata.get("response_schema"));
            String appendix = resource((String)paths.get(2));
            String marker = "OUTPUT_SCHEMA_JSON:\n";
            int offset = appendix.indexOf(marker);
            assertTrue(offset >= 0);
            var actual = schema.readObject(appendix.substring(offset+marker.length()));
            assertEquals(schema.expandedSchema("wire-"+stage+"-response"),actual,entry.getKey());
            assertFalse(schema.writeJson(actual).contains("\"$ref\""));
            String expectedRequest = "schemas/ai/v5/wire-" +
                    (Set.of("open","challenge","reply").contains(stage) ? "meeting" : stage) + "-request.schema.json";
            assertEquals(expectedRequest,metadata.get("request_schema"),entry.getKey());
            assertFalse(resource(expectedRequest).isBlank());
        }
        assertEquals(Set.of("analyze","prepare","open","challenge","reply","compare"),stages);
    }

    @Test
    void openClaimUsesArrayEvenForSingleFactAndKeepsEffectOwnershipGuidance() throws Exception {
        String appendix=resource("prompts/personas-v5/server-contract/open.txt");
        assertTrue(appendix.contains("{\"fact_ids\":[\"f1\"],\"text\":\"...\"}"));
        assertTrue(appendix.contains("적금 이자와 증권계좌 예수금 입금은 별개"));
        assertTrue(appendix.contains("세전/세후, 추정·조건부 여부"));
        assertTrue(appendix.contains("실행일 0은 오늘 실행할 수 있다는 계획상 시점"));
        assertTrue(appendix.contains("실제 구성 변경 완료가 아니다"));
        assertTrue(appendix.contains("이 부록이 우선한다"));
        var claim=Map.of("fact_ids",List.of("f1"),"text","검산 근거를 설명해.");
        var valid=new HashMap<String,Object>();
        valid.put("plan_ref","synthetic-plan");
        valid.put("premises",List.of(claim));
        valid.put("advantages",List.of());
        valid.put("drawbacks",List.of());
        valid.put("final_reason",claim);
        assertDoesNotThrow(()->schema.validate("internal/model-candidate-explanation",valid));
        var invalid=new HashMap<>(valid);
        invalid.put("final_reason",Map.of("fact_id","f1","text","검산 근거를 설명해."));
        assertThrows(com.won.payday.global.exception.BusinessException.class,
                ()->schema.validate("internal/model-candidate-explanation",invalid));
        invalid.put("final_reason",Map.of("fact_ids","f1","text","검산 근거를 설명해."));
        assertThrows(com.won.payday.global.exception.BusinessException.class,
                ()->schema.validate("internal/model-candidate-explanation",invalid));
    }

    @Test
    void publicReviewAppendixIncludesExactReasonCodeSchema() throws Exception {
        String appendix=resource("prompts/personas-v5/server-contract/public-text-review.txt");
        String marker="OUTPUT_SCHEMA_JSON:\n";
        int offset=appendix.indexOf(marker);
        assertTrue(offset>=0);
        assertEquals(schema.readObject(resource("schemas/ai/v5/internal/public-text-review-response.schema.json")),
                schema.readObject(appendix.substring(offset+marker.length())));
    }

    @Test
    void prepareFactPackAddsOnlyServerContext() throws Exception {
        var response = schema.readObject(resource("schemas/ai/v5/wire-fact-pack.schema.json"));
        var request = schema.readObject(resource("schemas/ai/v5/wire-prepare-fact-pack.schema.json"));
        var fields = object(request.get("properties"));
        assertEquals(Map.of("$ref","internal/context.schema.json"),fields.remove("context"));
        var required = new ArrayList<>((List<?>)request.get("required"));
        assertTrue(required.remove("context"));
        request.put("required",required);
        assertEquals(response,request);
    }

    private String resource(String path) throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/"+path)) {
            assertNotNull(in,path);
            return new String(in.readAllBytes(),StandardCharsets.UTF_8);
        }
    }
    @SuppressWarnings("unchecked")
    private Map<String,Object> object(Object value) { return (Map<String,Object>)value; }
}
