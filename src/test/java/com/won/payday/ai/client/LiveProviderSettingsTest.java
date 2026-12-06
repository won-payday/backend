package com.won.payday.ai.client;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import java.util.HashMap;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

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
    @DisplayName("일반 CI 및 프로젝트 입력 전송 미승인 상태에서 실제 호출을 차단한다")
    void requiresExplicitApproval() {
        assertThrows(IllegalStateException.class,()->LiveProviderSettings.requireLocal(Map.of("CI","true")));
        assertThrows(IllegalStateException.class,()->LiveProviderSettings.requireApprovedProjectInputs(Map.of()));
        assertThrows(IllegalStateException.class,()->LiveProviderSettings.requireApprovedProjectInputs(
                Map.of("GITHUB_ACTIONS","true","PAYDAY_LIVE_AI_PROJECT_INPUTS_APPROVED","true")));
        assertDoesNotThrow(()->LiveProviderSettings.requireApprovedProjectInputs(
                Map.of("PAYDAY_LIVE_AI_PROJECT_INPUTS_APPROVED","true")));
    }

    @Test
    @DisplayName("실제 하네스 설정은 기본과 chat별 주소/키를 모두 동일 공급자로 고정한다")
    void bindsBothPropertyScopes() {
        var env=Map.of("PAYDAY_LIVE_AI_PROVIDER","GEMINI","GEMINI_MODEL","gemini-test",
                "GEMINI_API_KEY","test-placeholder");
        var settings=LiveProviderSettings.from(env);
        var properties=new HashMap<String,Supplier<Object>>();
        DynamicPropertyRegistry registry=(name,supplier)->properties.put(name,supplier);
        settings.configure(registry,env);
        assertEquals(settings.baseUrl(),properties.get("spring.ai.openai.base-url").get());
        assertEquals(settings.baseUrl(),properties.get("spring.ai.openai.chat.base-url").get());
        assertEquals("test-placeholder",properties.get("spring.ai.openai.api-key").get());
        assertEquals("test-placeholder",properties.get("spring.ai.openai.chat.api-key").get());
        assertEquals("gemini-test",properties.get("spring.ai.openai.chat.model").get());
        assertEquals(0,properties.get("spring.ai.openai.max-retries").get());
    }
}
