package com.won.payday.ai.client;

import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

/** 프로젝트 프롬프트·DB·개인정보를 전혀 읽지 않는 실제 연결 확인. */
@EnabledIfEnvironmentVariable(named="PAYDAY_APPROVED_PUBLIC_LLM_SMOKE",matches="true")
class ApprovedPublicLlmSmokeTest {
    @Test
    @DisplayName("승인된 공급자에서 공개 고정 JSON 메시지를 동일한 LLM 어댑터로 호출한다")
    void publicJsonOnly() {
        var env=System.getenv();
        LiveProviderSettings.requireLocal(env);
        var settings=LiveProviderSettings.from(env);
        var builder=OpenAiChatOptions.builder()
                .baseUrl(settings.baseUrl()).apiKey(settings.requireKey(env)).model(settings.model())
                .timeout(Duration.ofSeconds(60)).maxRetries(0);
        if (settings.jsonObjectMode()) builder.responseFormat(settings.responseFormat());
        var options=builder.build();
        var model=OpenAiChatModel.builder().options(options).build();
        LlmClient adapter=new OpenAiLlmClient(ChatClient.builder(model),model);
        var result=adapter.generate("Return only one JSON object. No markdown. Do not add fields.",
                "Return exactly {\"status\":\"OK\"}.");
        assertTrue(result.finishReason()==LlmResult.FinishReason.STOP
                || result.finishReason()==LlmResult.FinishReason.UNKNOWN,"비기밀 JSON 응답 종료 상태 불일치");
        try {
            var json=JsonMapper.builder().enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                    .enable(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .build().readTree(result.content());
            if (!json.isObject() || json.size()!=1 || !"OK".equals(json.path("status").asText()))
                fail("비기밀 JSON 응답 형식 불일치");
        } catch (RuntimeException error) {
            // 파싱 실패 시 공급자 원문/예외 메시지를 로그에 노출하지 않는다.
            fail("비기밀 JSON 응답 파싱 실패");
        }
        System.out.printf("PUBLIC_LLM_SMOKE provider=%s model=%s jsonObjectMode=%s millis=%d input=%s output=%s total=%s finishReason=%s%n",
                settings.provider(),settings.model(),settings.jsonObjectMode(),result.elapsedMillis(),result.promptTokens(),
                result.completionTokens(),result.totalTokens(),result.finishReason());
    }
}
