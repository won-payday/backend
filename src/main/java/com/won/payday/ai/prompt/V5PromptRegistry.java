package com.won.payday.ai.prompt;

import com.won.payday.ai.contract.V5JsonSchemaValidator;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/** v5 등록표 순서대로 프롬프트를 조합한다. 이 클래스는 모델을 호출하지 않는다. */
@Component
@RequiredArgsConstructor
public class V5PromptRegistry {
    private static final String RESOURCE = "prompts/personas-v5/registry.json";
    private final PromptLoader loader;
    private final V5JsonSchemaValidator schema;

    public record PromptEntry(String key, String prompt, String requestSchema, String responseSchema) {}

    private Map<String, Object> registry() {
        try {
            return schema.readObject(new ClassPathResource(RESOURCE).getContentAsString(StandardCharsets.UTF_8));
        } catch (IOException ex) {
            throw new IllegalStateException("v5 프롬프트 등록표를 읽을 수 없습니다.", ex);
        }
    }

    private static Map<?, ?> object(Object value) {
        if (!(value instanceof Map<?, ?> map)) throw new IllegalStateException("등록표 형식 오류");
        return map;
    }

    public Set<String> registeredKeys() {
        Set<String> result = new LinkedHashSet<>();
        for (Object key : object(registry().get("entries")).keySet()) {
            if (!(key instanceof String text)) throw new IllegalStateException("등록표 키 오류");
            result.add(text);
        }
        return Collections.unmodifiableSet(result);
    }

    public PromptEntry loadForInspection(String key) {
        Object raw = object(registry().get("entries")).get(Objects.requireNonNull(key));
        if (raw == null) throw new IllegalArgumentException("등록되지 않은 v5 호출 키");
        Map<?, ?> metadata = object(raw);
        if (!(metadata.get("prompt_files") instanceof List<?> paths) || paths.size() != 3)
            throw new IllegalStateException("프롬프트 결합 규칙 오류");
        List<String> prompts = new ArrayList<>();
        for (Object path : paths) {
            if (!(path instanceof String value) || !value.startsWith("prompts/personas-v5/"))
                throw new IllegalStateException("프롬프트 경로 오류");
            prompts.add(loader.load(value));
        }
        if (!(metadata.get("request_schema") instanceof String request)
                || !(metadata.get("response_schema") instanceof String response))
            throw new IllegalStateException("스키마 경로 오류");
        return new PromptEntry(key, String.join("\n\n", prompts), request, response);
    }

    public void requireActivationAllowed() {
        if (!activationAllowed())
            throw new IllegalStateException("v5 실제 모델 호출은 통합 검증 전까지 비활성입니다.");
    }

    public boolean activationAllowed() {
        return Boolean.TRUE.equals(registry().get("activation_allowed"));
    }
}
