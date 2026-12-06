package com.won.payday.ai.client;

import java.util.Map;
import org.springframework.test.context.DynamicPropertyRegistry;

/** 승인된 로컬 테스트 전용. 운영 공급자와 등록표의 활성화 정책은 변경하지 않는다. */
public record LiveProviderSettings(String provider, String baseUrl, String model, String keyVariable) {
    public static LiveProviderSettings from(Map<String,String> env) {
        String provider=env.get("PAYDAY_LIVE_AI_PROVIDER");
        if ("OPENAI".equals(provider)) {
            return select(provider,"https://api.openai.com/v1",env.get("OPENAI_MODEL"),"OPENAI_API_KEY","gpt-");
        }
        if ("GEMINI".equals(provider)) {
            return select(provider,"https://generativelanguage.googleapis.com/v1beta/openai/",
                    env.get("GEMINI_MODEL"),"GEMINI_API_KEY","gemini-");
        }
        throw new IllegalArgumentException("PAYDAY_LIVE_AI_PROVIDER=OPENAI 또는 GEMINI 명시 필요");
    }

    private static LiveProviderSettings select(String provider,String endpoint,String model,String key,String prefix) {
        if (model==null || !model.startsWith(prefix) || !model.matches("[a-zA-Z0-9][a-zA-Z0-9._:-]{0,127}"))
            throw new IllegalArgumentException("공급자에 맞는 승인된 모델명 명시 필요");
        return new LiveProviderSettings(provider,endpoint,model,key);
    }

    public String requireKey(Map<String,String> env) {
        String key=env.get(keyVariable);
        if (key==null || key.isBlank()) throw new IllegalArgumentException(keyVariable+" 환경 변수 필요");
        return key;
    }

    public static void requireLocal(Map<String,String> env) {
        if ("true".equalsIgnoreCase(env.get("CI")) || "true".equalsIgnoreCase(env.get("GITHUB_ACTIONS")))
            throw new IllegalStateException("외부 모델 호출은 자동 CI에서 금지");
    }

    public static void requireApprovedProjectInputs(Map<String,String> env) {
        requireLocal(env);
        if (!"true".equals(env.get("PAYDAY_LIVE_AI_PROJECT_INPUTS_APPROVED")))
            throw new IllegalStateException("선택 공급자에 대한 프로젝트 프롬프트 및 합성 입력 전송 승인 필요");
    }

    public void configure(DynamicPropertyRegistry registry,Map<String,String> env) {
        String secret=requireKey(env);
        // Spring AI 2.0의 chat별 설정 우선순위에서도 다른 공급자 키가 섞이지 않도록 동일하게 고정한다.
        registry.add("spring.ai.openai.base-url",this::baseUrl);
        registry.add("spring.ai.openai.chat.base-url",this::baseUrl);
        registry.add("spring.ai.openai.api-key",()->secret);
        registry.add("spring.ai.openai.chat.api-key",()->secret);
        registry.add("spring.ai.openai.chat.model",this::model);
        // 통합 하네스의 호출 상한에 SDK 자동 재시도를 숨겨 더하지 않는다.
        registry.add("spring.ai.openai.max-retries",()->0);
        registry.add("spring.ai.openai.chat.max-retries",()->0);
    }
}
