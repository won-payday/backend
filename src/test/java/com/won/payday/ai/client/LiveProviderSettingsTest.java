package com.won.payday.ai.client;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import java.util.HashMap;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LiveProviderSettingsTest {
    @Test
    @DisplayName("Gemini와 OpenAI의 주소·모델·키는 분리되며 임의 주소나 다른 공급자 키로 대체하지 않는다")
    void selectsFixedProvider() {
        var gemini=LiveProviderSettings.from(Map.of("PAYDAY_LIVE_AI_PROVIDER","GEMINI",
                "GEMINI_MODEL","gemini-test","OPENAI_MODEL","gpt-test","OPENAI_BASE_URL","https://invalid.example"));
        assertEquals("https://generativelanguage.googleapis.com/v1beta/openai/",gemini.baseUrl());
        assertEquals("gemini-test",gemini.model());
        assertEquals("gemini-key-placeholder",gemini.requireKey(Map.of("GEMINI_API_KEY","gemini-key-placeholder",
                "OPENAI_API_KEY","openai-key-placeholder")));
        assertThrows(IllegalArgumentException.class,()->gemini.requireKey(Map.of("OPENAI_API_KEY","openai-key-placeholder")));
        assertFalse(gemini.toString().contains("gemini-key-placeholder"));

        var openai=LiveProviderSettings.from(Map.of("PAYDAY_LIVE_AI_PROVIDER","OPENAI","OPENAI_MODEL","gpt-test"));
        assertEquals("https://api.openai.com/v1",openai.baseUrl());
        assertEquals("gpt-test",openai.model());
        assertThrows(IllegalArgumentException.class,()->openai.requireKey(Map.of("GEMINI_API_KEY","gemini-key-placeholder")));
    }

    @Test
    @DisplayName("명시적 공급자·모델·키가 없거나 서로 다르면 호출 준비를 차단한다")
    void rejectsInvalidSettings() {
        assertThrows(IllegalArgumentException.class,()->LiveProviderSettings.from(Map.of()));
        assertThrows(IllegalArgumentException.class,()->LiveProviderSettings.from(Map.of("PAYDAY_LIVE_AI_PROVIDER","OTHER")));
        assertThrows(IllegalArgumentException.class,()->LiveProviderSettings.from(Map.of("PAYDAY_LIVE_AI_PROVIDER","GEMINI","GEMINI_MODEL","gpt-test")));
        assertThrows(IllegalArgumentException.class,()->LiveProviderSettings.from(Map.of("PAYDAY_LIVE_AI_PROVIDER","OPENAI","OPENAI_MODEL","gpt-\nsecret")));
        var settings=LiveProviderSettings.from(Map.of("PAYDAY_LIVE_AI_PROVIDER","OPENAI","OPENAI_MODEL","gpt-test"));
        assertThrows(IllegalArgumentException.class,()->settings.requireKey(Map.of("OPENAI_API_KEY"," ")));
    }

    @Test
    @DisplayName("공급자별 프로젝트 입력 승인: 누락·구 플래그·교차 승인·CI를 차단한다")
    void requiresExplicitApproval() {
        assertThrows(IllegalStateException.class,()->LiveProviderSettings.requireLocal(Map.of("CI","true")));
        String approval="PAYDAY_LIVE_AI_PROJECT_INPUTS_APPROVED_PROVIDER";
        var env=new HashMap<>(Map.of("PAYDAY_LIVE_AI_PROVIDER","OPENAI",
                "OPENAI_MODEL","gpt-test","GEMINI_MODEL","gemini-test"));
        assertThrows(IllegalStateException.class,()->LiveProviderSettings.requireApprovedProjectInputs(env));
        env.put("PAYDAY_LIVE_AI_PROJECT_INPUTS_APPROVED","true");
        assertThrows(IllegalStateException.class,()->LiveProviderSettings.requireApprovedProjectInputs(env));
        env.put(approval,"true");
        assertThrows(IllegalStateException.class,()->LiveProviderSettings.requireApprovedProjectInputs(env));
        env.put(approval,"OPENAI");
        assertEquals("OPENAI",LiveProviderSettings.requireApprovedProjectInputs(env).provider());
        env.put("PAYDAY_LIVE_AI_PROVIDER","GEMINI");
        assertThrows(IllegalStateException.class,()->LiveProviderSettings.requireApprovedProjectInputs(env));
        env.put(approval,"GEMINI");
        assertEquals("GEMINI",LiveProviderSettings.requireApprovedProjectInputs(env).provider());
        env.put("GITHUB_ACTIONS","true");
        assertThrows(IllegalStateException.class,()->LiveProviderSettings.requireApprovedProjectInputs(env));
        env.remove("GITHUB_ACTIONS");
        env.put("CI","true");
        assertThrows(IllegalStateException.class,()->LiveProviderSettings.requireApprovedProjectInputs(env));
        env.remove("CI");
        env.put("PAYDAY_LIVE_AI_PROVIDER","OPENAI");
        assertThrows(IllegalStateException.class,()->LiveProviderSettings.requireApprovedProjectInputs(env));
        env.put("PAYDAY_LIVE_AI_PROVIDER","OTHER");
        assertThrows(IllegalArgumentException.class,()->LiveProviderSettings.requireApprovedProjectInputs(env));
    }

    @Test
    @DisplayName("WAS 공급자 설정 계약은 선택된 키만 바인딩한다")
    void bindsOnlySelectedProvider() {
        var env=Map.of("PAYDAY_LIVE_AI_PROVIDER","GEMINI","GEMINI_MODEL","gemini-test",
                "GEMINI_API_KEY","test-placeholder","OPENAI_REASONING_EFFORT","medium");
        var settings=LiveProviderSettings.from(env);
        var properties=new HashMap<String,Supplier<Object>>();
        DynamicPropertyRegistry registry=(name,supplier)->properties.put(name,supplier);
        settings.configure(registry,env);
        assertEquals("gemini",properties.get("app.ai.provider").get());
        assertEquals("test-placeholder",properties.get("app.ai.gemini.api-key").get());
        assertEquals("gemini-test",properties.get("app.ai.gemini.model").get());
        assertFalse(properties.containsKey("app.ai.openai.api-key"));
        assertFalse(properties.containsKey("app.ai.openai.reasoning-effort"));
        assertNull(settings.optionsBuilder(env).build().getReasoningEffort());
        assertEquals("not-applicable", settings.reasoningEffortLabel(env));
        assertFalse(properties.containsKey("spring.ai.openai.base-url"));
        assertEquals(0,properties.get("spring.ai.openai.max-retries").get());
        assertTrue(settings.jsonObjectMode());
        assertEquals("JSON_OBJECT",settings.optionsBuilder(env).build().getResponseFormat().getType().name());
        assertEquals("JSON_OBJECT",settings.responseFormat().getType().name());

        properties.clear();
        var openaiEnv=Map.of("PAYDAY_LIVE_AI_PROVIDER","OPENAI","OPENAI_MODEL","gpt-test",
                "OPENAI_API_KEY","openai-placeholder","OPENAI_REASONING_EFFORT","medium");
        var openai=LiveProviderSettings.from(openaiEnv);
        openai.configure(registry,openaiEnv);
        assertFalse(openai.jsonObjectMode());
        assertEquals("openai",properties.get("app.ai.provider").get());
        assertEquals("gpt-test",properties.get("app.ai.openai.model").get());
        assertEquals("openai-placeholder",properties.get("app.ai.openai.api-key").get());
        assertFalse(properties.containsKey("app.ai.gemini.api-key"));
        assertEquals("medium", properties.get("app.ai.openai.reasoning-effort").get());
        assertEquals("medium", openai.optionsBuilder(openaiEnv).build().getReasoningEffort());
        assertEquals("medium", openai.reasoningEffortLabel(openaiEnv));
        assertThrows(IllegalArgumentException.class, () -> openai.reasoningEffort(
                Map.of("OPENAI_REASONING_EFFORT","invalid")));
        assertEquals("provider-default", openai.reasoningEffortLabel(Map.of()));
    }

    @Test
    @DisplayName("격리 실모델 어댑터는 별도 승인과 정확한 등록표를 매 전송에 강제한다")
    void isolatedClientDoesNotBypassApproval() {
        var registry = mock(com.won.payday.ai.prompt.V5PromptRegistry.class);
        var env = new HashMap<>(Map.of("PAYDAY_LIVE_AI_PROVIDER","GEMINI", "GEMINI_MODEL","gemini-test",
                "GEMINI_API_KEY","synthetic-no-network",
                "PAYDAY_LIVE_AI_PROJECT_INPUTS_APPROVED_PROVIDER","GEMINI"));
        assertThrows(IllegalStateException.class, () -> LiveProviderSettings.isolatedProjectClient(registry, env));
        env.put("PAYDAY_APPROVED_LIVE_AI_TEST","true");
        assertThrows(com.won.payday.global.exception.BusinessException.class,
                () -> LiveProviderSettings.isolatedProjectClient(registry, env));
        when(registry.permitsProvider("gemini","gemini-test")).thenReturn(true);
        env.put("CI","true");
        assertThrows(IllegalStateException.class, () -> LiveProviderSettings.isolatedProjectClient(registry, env));
        env.remove("CI");
        env.put("PAYDAY_LIVE_AI_OUTPUT_TOKENS","0");
        assertThrows(IllegalArgumentException.class, () -> LiveProviderSettings.isolatedProjectClient(registry, env));
        env.put("PAYDAY_LIVE_AI_OUTPUT_TOKENS","123");
        var client = LiveProviderSettings.isolatedProjectClient(registry, env);
        when(registry.permitsProvider("gemini","gemini-test")).thenReturn(false);
        assertFalse(client.enabled());
        assertEquals(com.won.payday.global.exception.ErrorCode.AI_DISABLED,
                assertThrows(com.won.payday.global.exception.BusinessException.class,
                        () -> client.generate("synthetic", "{}")).getErrorCode());
    }
}
