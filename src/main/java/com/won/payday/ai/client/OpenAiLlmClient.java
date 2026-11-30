package com.won.payday.ai.client;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "spring.ai.model.chat", havingValue = "openai")
public class OpenAiLlmClient implements LlmClient {
    private final ChatClient chatClient;

    public OpenAiLlmClient(ChatClient.Builder builder) {
        this.chatClient = builder.build();
    }

    @Override
    public String generate(String systemPrompt, String userPrompt) {
        if (systemPrompt == null || systemPrompt.isBlank()
                || userPrompt == null || userPrompt.isBlank()) {
            throw new IllegalArgumentException("AI 입력이 비어 있습니다.");
        }
        final String content;
        try {
            content = chatClient.prompt()
                    .system(systemPrompt)
                    .user(userPrompt)
                    .call()
                    .content();
        } catch (RuntimeException exception) {
            // 공급자 오류에 요청 본문이나 인증 정보가 포함될 수 있어 외부로 전달하지 않는다.
            throw new LlmCallException("AI 모델 호출에 실패했습니다.");
        }
        if (content == null || content.isBlank()) {
            throw new LlmCallException("AI 응답이 비어 있습니다.");
        }
        return content;
    }
}
