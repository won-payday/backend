package com.won.payday.ai.client;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "spring.ai.model.chat", havingValue = "none", matchIfMissing = true)
public class DisabledLlmClient implements LlmClient {
    @Override
    public boolean enabled() {
        return false;
    }

    @Override
    public LlmResult generate(String systemPrompt, String userPrompt) {
        throw new BusinessException(ErrorCode.AI_DISABLED);
    }
}
