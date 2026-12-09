package com.won.payday.ai.prompt;

import static org.junit.jupiter.api.Assertions.*;
import com.won.payday.ai.contract.V5JsonSchemaValidator;
import java.util.Set;
import java.util.Map;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class V5PromptRegistryTest {
    private final PromptLoader loader = new PromptLoader();
    private final V5PromptRegistry registry = new V5PromptRegistry(loader, new V5JsonSchemaValidator());

    @Test
    @DisplayName("등록된 프롬프트 14종을 등록표 순서로 불러온다")
    void loadsAllFourteenEntriesInRegisteredOrder() {
        Set<String> expected = Set.of("common.analyze", "common.compare",
                "pudding.prepare", "pudding.open", "pudding.challenge", "pudding.reply",
                "wibee.prepare", "wibee.open", "wibee.challenge", "wibee.reply",
                "dooji.prepare", "dooji.open", "dooji.challenge", "dooji.reply");
        assertEquals(expected, registry.registeredKeys());
        for (String key : expected) {
            String stage = key.substring(key.indexOf('.') + 1);
            var entry = registry.loadForInspection(key);
            String source = "team-source-1204/";
            assertFalse(loader.load("prompts/personas-v5/team-source-1204/" + key + ".txt").isBlank());
            assertEquals(String.join("\n\n",
                    loader.load("prompts/personas-v5/" + source + key + ".txt"),
                    loader.load("prompts/personas-v5/server-contract/common.txt"),
                    loader.load("prompts/personas-v5/server-contract/" + stage + ".txt")), entry.prompt());
            assertEquals("schemas/ai/v5/wire-" + stage + "-response.schema.json", entry.responseSchema());
            String req = Set.of("open", "challenge", "reply").contains(stage) ? "meeting" : stage;
            assertEquals("schemas/ai/v5/wire-" + req + "-request.schema.json", entry.requestSchema());
        }
        assertThrows(IllegalArgumentException.class, () -> registry.loadForInspection("supervisor"));
    }

    @Test
    @DisplayName("변경된 OPEN 계약은 재승인 전 기존 Gemini·OpenAI 시연 모델도 허용하지 않는다")
    void changedContractRequiresNewApproval() {
        assertFalse(registry.activationAllowed());
        assertThrows(IllegalStateException.class, registry::requireActivationAllowed);
        assertFalse(registry.permitsProvider("gemini", "gemini-3.5-flash-lite"));
        assertFalse(registry.permitsProvider("openai", "gpt-5.4-mini"));
        assertFalse(registry.permitsProvider("gemini", "gemini-other"));
        assertFalse(registry.permitsProvider("openai", "gpt-5-mini"));
        assertFalse(registry.permitsProvider("other", "gemini-3.5-flash-lite"));
        assertFalse(registry.permitsProvider("gemini", null));
    }

    @Test
    @DisplayName("활성화와 정확한 공급자·모델 조합을 모두 승인해야 한다")
    void requiresExactApprovedPair() {
        var pairs = Map.of("gemini", List.of("gemini-test"), "openai", List.of("gpt-test"));
        Map<String,Object> allowed = Map.of("activation_allowed", true, "approved_models", pairs);
        assertTrue(V5PromptRegistry.permitsProvider(allowed, "gemini", "gemini-test"));
        assertTrue(V5PromptRegistry.permitsProvider(allowed, "openai", "gpt-test"));
        assertFalse(V5PromptRegistry.permitsProvider(allowed, "gemini", "gpt-test"));
        assertFalse(V5PromptRegistry.permitsProvider(allowed, "gemini", "gemini-other"));
        assertFalse(V5PromptRegistry.permitsProvider(allowed, "other", "gemini-test"));
        assertFalse(V5PromptRegistry.permitsProvider(Map.of("activation_allowed", false, "approved_models", pairs),
                "gemini", "gemini-test"));
        assertFalse(V5PromptRegistry.permitsProvider(Map.of("activation_allowed", true), "gemini", "gemini-test"));
        assertFalse(V5PromptRegistry.permitsProvider(Map.of("activation_allowed", true,
                "approved_models", Map.of("gemini", List.of("gemini-test", 1))), "gemini", "gemini-test"));
    }
}
