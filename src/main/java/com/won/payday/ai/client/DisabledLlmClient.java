package com.won.payday.ai.client;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "spring.ai.model.chat", havingValue = "none", matchIfMissing = true)
public class DisabledLlmClient implements LlmClient {
    @Override
    public String generate(String systemPrompt, String userPrompt) {
        throw new LlmCallException("AI 모델이 비활성화되어 있습니다.");
    }
}
