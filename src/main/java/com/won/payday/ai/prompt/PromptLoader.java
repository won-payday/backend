package com.won.payday.ai.prompt;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

@Component
public class PromptLoader {
    public String load(String path) {
        if (path == null || !path.matches("[a-zA-Z0-9_-]+(/[a-zA-Z0-9_-]+)*\\.md")) {
            throw new IllegalArgumentException("허용되지 않은 프롬프트 경로입니다.");
        }
        try {
            String prompt = new ClassPathResource("prompts/" + path)
                    .getContentAsString(StandardCharsets.UTF_8);
            if (prompt.isBlank()) {
                throw new IllegalStateException("프롬프트가 비어 있습니다.");
            }
            return prompt;
        } catch (IOException exception) {
            throw new IllegalStateException("프롬프트를 읽을 수 없습니다.", exception);
        }
    }

    public String loadWithCommon(String rolePath) {
        return load("common/financial-rules.md") + "\n\n" + load(rolePath);
    }
}
