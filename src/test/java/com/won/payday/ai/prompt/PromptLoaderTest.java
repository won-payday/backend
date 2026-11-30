package com.won.payday.ai.prompt;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PromptLoaderTest {
    private final PromptLoader loader = new PromptLoader();

    @Test
    @DisplayName("UTF-8 프롬프트를 읽는다")
    void loadsPrompt() {
        assertTrue(loader.load("smoke/system.md").contains("연결 확인용"));
    }

    @Test
    @DisplayName("상위 디렉터리 접근을 차단한다")
    void rejectsTraversal() {
        assertThrows(IllegalArgumentException.class, () -> loader.load("../application.yml"));
        assertThrows(IllegalArgumentException.class, () -> loader.load("/smoke/system.md"));
    }

    @Test
    @DisplayName("없는 프롬프트는 실패로 처리한다")
    void rejectsMissingPrompt() {
        assertThrows(IllegalStateException.class, () -> loader.load("missing/system.md"));
    }
}
