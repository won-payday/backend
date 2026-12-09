package com.won.payday.ai.prompt;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import static org.junit.jupiter.api.Assertions.*;

class PromptLoaderTest {
    private final PromptLoader loader = new PromptLoader();

    @Test
    @DisplayName("UTF-8 프롬프트를 읽는다")
    void loadsPrompt() {
        assertTrue(loader.load("smoke/system.md").contains("연결 확인용"));
        assertEquals(loader.load("smoke/system.md"), loader.load("prompts/smoke/system.md"));
    }

    @Test
    @DisplayName("v5 등록표의 모든 프롬프트 경로를 읽으며 접두어를 중복 적용하지 않는다")
    void loadsV5RegistryPaths() throws Exception {
        String registry = new ClassPathResource("prompts/personas-v5/registry.json")
                .getContentAsString(StandardCharsets.UTF_8);
        var matcher = Pattern.compile("\"(prompts/[^\"\\s]+\\.txt)\"").matcher(registry);
        var paths = new HashSet<String>();
        while (matcher.find()) {
            String path = matcher.group(1);
            paths.add(path);
            String content = loader.load(path);
            assertFalse(content.isBlank(), path);
            assertEquals(content, loader.load(path.substring("prompts/".length())), path);
        }
        // 팀 원문 14개 및 공통·단계별 부록 7개.
        assertEquals(21, paths.size());
    }

    @Test
    @DisplayName("상위 디렉터리 접근과 허용되지 않은 확장자를 차단한다")
    void rejectsTraversal() {
        for (String path : new String[]{"../application.yml", "/smoke/system.md",
                "prompts/../smoke/system.md", "personas-v5/../smoke/system.md",
                "personas-v5//common.txt", "prompts\\smoke\\system.md",
                "personas-v5/registry.json", "smoke/system.md.exe", "smoke/..txt"}) {
            assertThrows(IllegalArgumentException.class, () -> loader.load(path), path);
        }
        assertThrows(IllegalArgumentException.class, () -> loader.load(null));
    }

    @Test
    @DisplayName("없는 프롬프트는 실패로 처리한다")
    void rejectsMissingPrompt() {
        assertThrows(IllegalStateException.class, () -> loader.load("missing/system.md"));
    }
}
