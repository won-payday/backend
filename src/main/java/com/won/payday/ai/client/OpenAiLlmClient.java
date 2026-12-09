package com.won.payday.ai.client;

import com.openai.errors.OpenAIServiceException;
import com.openai.errors.OpenAIIoException;
import java.io.InterruptedIOException;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.metadata.EmptyUsage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.template.NoOpTemplateRenderer;

@Slf4j
public class OpenAiLlmClient implements LlmClient {
    private final ChatClient chatClient;

    public OpenAiLlmClient(ChatClient.Builder builder, OpenAiChatModel model) {
        // Spring AI 2.x의 SDK는 모델 생성 시 재시도 옵션을 적용한다.
        // 배포 환경의 상위/개별 옵션 덮어쓰기까지 확인하고 위험한 설정에서는 시작하지 않는다.
        if (model.getOptions().getMaxRetries() != 0)
            throw new IllegalStateException("AI SDK 자동 재시도는 0이어야 합니다.");
        this.chatClient = builder.build();
    }

    @Override
    public LlmResult generate(String systemPrompt, String userPrompt) {
        if (systemPrompt == null || systemPrompt.isBlank()
                || userPrompt == null || userPrompt.isBlank()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "AI 입력이 비어 있습니다.");
        }

        long started = System.nanoTime();
        final ChatResponse response;
        try {
            // v5 원문과 JSON의 중괄호를 템플릿 변수로 해석하지 않는다.
            response = chatClient.prompt()
                    .templateRenderer(new NoOpTemplateRenderer())
                    .system(systemPrompt)
                    .user(userPrompt)
                    .call()
                    .chatResponse();
        } catch (RuntimeException exception) {
            // 공급자 메시지·본문·스택 및 원인 예외를 API 응답에 전달하지 않는다.
            throw classifyFailure(exception);
        }
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        String content = response == null || response.getResult() == null
                || response.getResult().getOutput() == null
                ? null : response.getResult().getOutput().getText();
        var generation = response == null ? null : response.getResult();
        var metadata = generation == null ? null : generation.getMetadata();
        var finishReason = LlmResult.FinishReason.fromProvider(metadata == null ? null : metadata.getFinishReason());
        Usage usage = response == null || response.getMetadata() == null ? null : response.getMetadata().getUsage();
        boolean usageAvailable = usage != null && !(usage instanceof EmptyUsage);
        if (content == null || content.isBlank()) {
            log.warn("AI 모델 빈 응답: finishReason={} outputTokens={}",finishReason,
                    usageAvailable ? usage.getCompletionTokens() : null);
            // 비정상 종료는 게이트웨이에서 동일한 안전 정책을 적용할 수 있도록 종료/사용량만 반환한다.
            // 정상 종료/메타데이터 미제공의 빈 응답은 기존 오류 계약 유지.
            if (finishReason == LlmResult.FinishReason.STOP || finishReason == LlmResult.FinishReason.UNKNOWN)
                throw new BusinessException(ErrorCode.AI_EMPTY_RESPONSE);
            content = "";
        }

        if (!usageAvailable) {
            return new LlmResult(content, null, null, null, elapsedMillis,finishReason);
        }
        Integer promptTokens = usage.getPromptTokens();
        Integer completionTokens = usage.getCompletionTokens();
        Integer totalTokens = promptTokens == null || completionTokens == null
                ? null : usage.getTotalTokens();
        return new LlmResult(content, promptTokens, completionTokens, totalTokens, elapsedMillis,finishReason);
    }

    private LlmProviderException classifyFailure(RuntimeException exception) {
        Throwable cause = exception;
        Integer status = null;
        boolean timedOut = false;
        boolean cancelled = Thread.currentThread().isInterrupted();
        String causeType = exception.getClass().getSimpleName();
        // 래핑된 SDK 오류도 상태 코드만 추출하고 메시지 및 스택은 기록하지 않는다.
        for (int depth = 0; cause != null && depth < 10; depth++, cause = cause.getCause()) {
            causeType = cause.getClass().getSimpleName();
            if (cause instanceof OpenAIServiceException serviceException && status == null) {
                status = serviceException.statusCode();
            }
            if (cause instanceof java.net.SocketTimeoutException
                    || cause instanceof java.net.http.HttpTimeoutException
                    || cause instanceof java.util.concurrent.TimeoutException) timedOut = true;
            // openai-java 4.39.1 OkHttpClient.execute wraps IOException in OpenAIIoException.
            // OkHttp 4.12.0 RealCall.timeoutExit creates exactly InterruptedIOException("timeout").
            // Compare the fixed local transport marker only; never log or copy exception text.
            if (cause instanceof OpenAIIoException
                    && cause.getCause()!=null
                    && cause.getCause().getClass()==InterruptedIOException.class
                    && "timeout".equals(cause.getCause().getMessage())) timedOut = true;
            if (cause instanceof java.util.concurrent.CancellationException
                    || cause instanceof InterruptedException) cancelled = true;
        }
        log.warn("AI 모델 호출 실패: type={}, causeType={}, httpStatus={}",
                exception.getClass().getSimpleName(), causeType, status);
        // Explicit cancellation/interruption wins over transient classification; no new transmission.
        return new LlmProviderException(cancelled?null:status,timedOut&&!cancelled);
    }
}
