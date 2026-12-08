package com.won.payday.ai.client;

import com.won.payday.ai.prompt.V5PromptRegistry;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/** 한 WAS에서 단일 공급자를 선택한다. SDK 자동 설정/폴백과 중복 어댑터를 사용하지 않는다. */
@Configuration(proxyBeanMethods = false)
public class LlmConfiguration {

    @Bean
    LlmClient llmClient(Environment env, V5PromptRegistry registry,
                        ObjectProvider<ObservationRegistry> observations, ObjectProvider<MeterRegistry> meters) {
        if (!"none".equals(env.getProperty("spring.ai.model.chat", "none")))
            throw new IllegalStateException("Spring AI 자동 공급자 대신 AI_CHAT_PROVIDER를 사용해야 합니다.");
        String selected = env.getProperty("app.ai.provider", "none");
        if ("none".equals(selected)) return new DisabledLlmClient();

        LlmProvider provider = LlmProvider.fromRuntime(selected);
        // 기존 상위/chat별 설정 덮어쓰기가 0이 아니면 시작을 차단한다.
        if (!"0".equals(env.getProperty("spring.ai.openai.max-retries", "0"))
                || !"0".equals(env.getProperty("spring.ai.openai.chat.max-retries", "0")))
            throw new IllegalStateException("AI SDK 자동 재시도는 0이어야 합니다.");

        // 기존 관측/메트릭은 유지하되 프롬프트·응답 본문 관측의 재활성화는 허용하지 않는다.
        for (String scope : new String[]{"spring.ai.chat.observations.", "spring.ai.chat.client.observations."}) {
            if (!"false".equalsIgnoreCase(env.getProperty(scope + "log-prompt", "false"))
                    || !"false".equalsIgnoreCase(env.getProperty(scope + "log-completion", "false")))
                throw new IllegalStateException("AI 프롬프트·응답 본문 관측은 비활성화해야 합니다.");
        }
        String prefix = provider.propertyPrefix();
        String modelName = provider.requireModel(env.getProperty(prefix + ".model"));
        String key = provider.requireKey(env.getProperty(prefix + ".api-key"));
        String effort = provider == LlmProvider.OPENAI
                ? env.getProperty(prefix + ".reasoning-effort", "") : "";
        var observationRegistry = observations.getIfUnique(() -> ObservationRegistry.NOOP);
        var model = OpenAiChatModel.builder()
                .options(provider.optionsBuilder(modelName, key, effort).build())
                .observationRegistry(observationRegistry)
                .meterRegistry(meters.getIfUnique())
                .build();
        var adapter = new OpenAiLlmClient(ChatClient.builder(model, observationRegistry, null, null), model);
        return new ApprovedClient(registry, provider, modelName, adapter);
    }

    /** Gateway의 등록표 및 작업권 검사를 대체하지 않는 추가 전송 경계. */
    static final class ApprovedClient implements LlmClient {
        private final V5PromptRegistry registry;
        private final LlmProvider provider;
        private final String model;
        private final LlmClient delegate;

        ApprovedClient(V5PromptRegistry registry, LlmProvider provider, String model, LlmClient delegate) {
            this.registry = registry;
            this.provider = provider;
            this.model = model;
            this.delegate = delegate;
        }

        @Override
        public boolean enabled() {
            return registry.permitsProvider(provider.id(), model);
        }

        @Override
        public LlmResult generate(String systemPrompt, String userPrompt) {
            if (!enabled()) throw new BusinessException(ErrorCode.AI_DISABLED);
            return delegate.generate(systemPrompt, userPrompt);
        }
    }
}
