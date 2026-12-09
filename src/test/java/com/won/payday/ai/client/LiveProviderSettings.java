package com.won.payday.ai.client;

import java.util.Map;
import com.won.payday.ai.prompt.V5PromptRegistry;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.ai.openai.OpenAiChatModel.ResponseFormat;

/** 승인된 로컬 테스트 전용. 운영 공급자와 등록표의 활성화 정책은 변경하지 않는다. */
public record LiveProviderSettings(String provider, String baseUrl, String model, String keyVariable) {
    public static LiveProviderSettings from(Map<String,String> env) {
        String provider=env.get("PAYDAY_LIVE_AI_PROVIDER");
        if (!"OPENAI".equals(provider) && !"GEMINI".equals(provider))
            throw new IllegalArgumentException("PAYDAY_LIVE_AI_PROVIDER=OPENAI 또는 GEMINI 명시 필요");
        var selected = LlmProvider.valueOf(provider);
        return new LiveProviderSettings(provider, selected.baseUrl(),
                selected.requireModel(env.get(provider + "_MODEL")), selected.keyVariable());
    }

    private LlmProvider selectedProvider() { return LlmProvider.valueOf(provider); }

    public String requireKey(Map<String,String> env) {
        return selectedProvider().requireKey(env.get(keyVariable));
    }

    org.springframework.ai.openai.OpenAiChatOptions.Builder optionsBuilder(Map<String,String> env) {
        return selectedProvider().optionsBuilder(model, requireKey(env), reasoningEffort(env));
    }

    public String reasoningEffort(Map<String,String> env) {
        return selectedProvider().reasoningEffort(env.get("OPENAI_REASONING_EFFORT"));
    }

    public String reasoningEffortLabel(Map<String,String> env) {
        if (!"OPENAI".equals(provider)) return "not-applicable";
        String effort=reasoningEffort(env);
        return effort.isEmpty() ? "provider-default" : effort;
    }

    public static void requireLocal(Map<String,String> env) {
        if ("true".equalsIgnoreCase(env.get("CI")) || "true".equalsIgnoreCase(env.get("GITHUB_ACTIONS")))
            throw new IllegalStateException("외부 모델 호출은 자동 CI에서 금지");
    }

    public static LiveProviderSettings requireApprovedProjectInputs(Map<String,String> env) {
        requireLocal(env);
        var settings=from(env);
        // 일반 true 플래그나 다른 공급자에 대한 이전 승인을 재사용하지 않는다.
        if (!settings.provider().equals(env.get("PAYDAY_LIVE_AI_PROJECT_INPUTS_APPROVED_PROVIDER")))
            throw new IllegalStateException("선택 공급자와 일치하는 프로젝트 입력 전송 승인 필요");
        return settings;
    }

    /** 기존 격리 하네스의 명시 승인 전용. WAS의 LlmClient bean으로 등록하지 않는다. */
    public static LlmClient isolatedProjectClient(V5PromptRegistry registry, Map<String,String> env) {
        if (!"true".equals(env.get("PAYDAY_APPROVED_LIVE_AI_TEST")))
            throw new IllegalStateException("명시적 격리 실모델 테스트 승인 필요");
        var settings = requireApprovedProjectInputs(env);
        registry.requireActivationAllowed();
        var provider = settings.selectedProvider();
        if (!registry.permitsProvider(provider.id(), settings.model()))
            throw new BusinessException(ErrorCode.AI_DISABLED);
        var options = settings.optionsBuilder(env);
        // 한도 실측은 명시적으로 승인한 후보 출력 상한에서만 수행한다. 생략 시 기존 하네스 계약 유지.
        String cap = env.get("PAYDAY_LIVE_AI_OUTPUT_TOKENS");
        if (cap != null) provider.applyOutputCap(options, Integer.parseInt(cap));
        var model = OpenAiChatModel.builder().options(options.build()).build();
        var adapter = new OpenAiLlmClient(ChatClient.builder(model), model);
        return new LlmClient() {
            @Override public boolean enabled() {
                return registry.permitsProvider(provider.id(), settings.model());
            }
            @Override public LlmResult generate(String system, String user) {
                registry.requireActivationAllowed();
                if (!enabled()) throw new BusinessException(ErrorCode.AI_DISABLED);
                return adapter.generate(system, user);
            }
        };
    }

    // 기존 OpenAI 경로는 유지하고 승인된 Gemini 호환 경로만 JSON 객체 모드로 검증한다.
    public boolean jsonObjectMode() { return selectedProvider().jsonObjectMode(); }
    public ResponseFormat responseFormat() { return selectedProvider().responseFormat(); }

    public void configure(DynamicPropertyRegistry registry,Map<String,String> env) {
        String secret=requireKey(env);
        // WAS 설정 계약의 바인딩 검사용. 실제 격리 프로젝트 호출은 isolatedProjectClient를 사용한다.
        var selected = selectedProvider();
        registry.add("app.ai.provider", selected::id);
        registry.add(selected.propertyPrefix() + ".model", this::model);
        registry.add(selected.propertyPrefix() + ".api-key", ()->secret);
        if (selected == LlmProvider.OPENAI) {
            String effort=reasoningEffort(env);
            registry.add(selected.propertyPrefix() + ".reasoning-effort", ()->effort);
        }
        // 통합 하네스의 호출 상한에 SDK 자동 재시도를 숨겨 더하지 않는다.
        registry.add("spring.ai.openai.max-retries",()->0);
        registry.add("spring.ai.openai.chat.max-retries",()->0);
    }
}
