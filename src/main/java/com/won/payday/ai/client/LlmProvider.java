package com.won.payday.ai.client;

import java.time.Duration;
import java.util.Locale;
import org.springframework.ai.openai.OpenAiChatModel.ResponseFormat;
import org.springframework.ai.openai.OpenAiChatOptions;

/** 고정된 두 HTTPS 호환 주소만 사용한다. 금융/프롬프트 계약은 공급자와 분리한다. */
enum LlmProvider {
    OPENAI("https://api.openai.com/v1", "gpt-", false),
    GEMINI("https://generativelanguage.googleapis.com/v1beta/openai/", "gemini-", true);

    private final String baseUrl;
    private final String modelPrefix;
    private final boolean jsonObjectMode;

    LlmProvider(String baseUrl, String modelPrefix, boolean jsonObjectMode) {
        this.baseUrl = baseUrl;
        this.modelPrefix = modelPrefix;
        this.jsonObjectMode = jsonObjectMode;
    }

    static LlmProvider fromRuntime(String value) {
        return switch (value) {
            case "openai" -> OPENAI;
            case "gemini" -> GEMINI;
            default -> throw new IllegalArgumentException("AI_CHAT_PROVIDER는 none/openai/gemini 중 하나여야 합니다.");
        };
    }

    String id() { return name().toLowerCase(Locale.ROOT); }
    String baseUrl() { return baseUrl; }
    String keyVariable() { return name() + "_API_KEY"; }
    String propertyPrefix() { return "app.ai." + id(); }
    boolean jsonObjectMode() { return jsonObjectMode; }

    String requireModel(String model) {
        if (model == null || !model.startsWith(modelPrefix)
                || !model.matches("[a-zA-Z0-9][a-zA-Z0-9._:-]{0,127}"))
            throw new IllegalArgumentException(name() + "_MODEL에 공급자에 맞는 모델명을 지정해야 합니다.");
        return model;
    }

    String requireKey(String key) {
        if (key == null || key.isBlank())
            throw new IllegalArgumentException(keyVariable() + " 런타임 비밀 주입이 필요합니다.");
        return key;
    }

    ResponseFormat responseFormat() {
        return ResponseFormat.builder().type(jsonObjectMode
                ? ResponseFormat.Type.JSON_OBJECT : ResponseFormat.Type.TEXT).build();
    }

    void applyOutputCap(OpenAiChatOptions.Builder builder, int cap) {
        if (cap <= 0) throw new IllegalArgumentException("AI 출력 상한 설정 오류");
        if (this == GEMINI) builder.maxTokens(cap);
        else builder.maxCompletionTokens(cap);
    }

    OpenAiChatOptions.Builder optionsBuilder(String model, String key) {
        var builder = OpenAiChatOptions.builder()
                .baseUrl(baseUrl).apiKey(requireKey(key)).model(requireModel(model))
                .timeout(Duration.ofSeconds(60)).maxRetries(0);
        // Gemini 호환 모드만 JSON_OBJECT. OpenAI의 기존 응답 옵션은 유지한다.
        if (jsonObjectMode) builder.responseFormat(responseFormat());
        return builder;
    }
}
