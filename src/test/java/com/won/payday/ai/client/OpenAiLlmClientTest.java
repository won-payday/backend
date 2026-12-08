package com.won.payday.ai.client;

import com.openai.errors.OpenAIServiceException;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.net.SocketTimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.metadata.EmptyUsage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.template.NoOpTemplateRenderer;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(OutputCaptureExtension.class)
class OpenAiLlmClientTest {
    private ChatClient client;
    private ChatClient.ChatClientRequestSpec request;
    private ChatClient.CallResponseSpec call;
    private OpenAiLlmClient llm;

    @BeforeEach
    void setUp() {
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        client = mock(ChatClient.class);
        request = mock(ChatClient.ChatClientRequestSpec.class);
        call = mock(ChatClient.CallResponseSpec.class);
        when(builder.build()).thenReturn(client);
        when(client.prompt()).thenReturn(request);
        when(request.templateRenderer(any(NoOpTemplateRenderer.class))).thenReturn(request);
        when(request.system(anyString())).thenReturn(request);
        when(request.user(anyString())).thenReturn(request);
        when(request.call()).thenReturn(call);
        var model = mock(OpenAiChatModel.class);
        when(model.getOptions()).thenReturn(OpenAiChatOptions.builder().maxRetries(0).build());
        llm = new OpenAiLlmClient(builder,model);
    }

    @Test
    @DisplayName("실제 적용된 모델 옵션에 SDK 재시도가 남아 있으면 공급자 어댑터 초기화를 차단")
    void rejectsUnsafeSdkRetryOverride() {
        var builder = mock(ChatClient.Builder.class);
        var model = mock(OpenAiChatModel.class);
        when(model.getOptions()).thenReturn(OpenAiChatOptions.builder().maxRetries(1).build());
        assertThrows(IllegalStateException.class,()->new OpenAiLlmClient(builder,model));
        verifyNoInteractions(builder);
    }

    @Test
    @DisplayName("시스템 원문과 JSON을 그대로 전달하고 응답과 사용량을 반환한다")
    void generates() {
        ChatResponse response = responseWith("OK");
        Usage usage = mock(Usage.class);
        when(usage.getPromptTokens()).thenReturn(12);
        when(usage.getCompletionTokens()).thenReturn(3);
        when(usage.getTotalTokens()).thenReturn(15);
        when(response.getMetadata().getUsage()).thenReturn(usage);
        when(response.getResult().getMetadata().getFinishReason()).thenReturn("stop");
        when(call.chatResponse()).thenReturn(response);

        LlmResult result = llm.generate("system {example}", "{\"input\":1}");
        assertEquals("OK", result.content());
        assertEquals(12, result.promptTokens());
        assertEquals(3, result.completionTokens());
        assertEquals(15, result.totalTokens());
        assertEquals(LlmResult.FinishReason.STOP,result.finishReason());
        assertTrue(result.elapsedMillis() >= 0);
        assertFalse(result.toString().contains("OK"));
        verify(request).templateRenderer(any(NoOpTemplateRenderer.class));
        verify(request).system("system {example}");
        verify(request).user("{\"input\":1}");
        verify(call, times(1)).chatResponse();
    }

    @Test
    @DisplayName("공급자 종료 사유는 고정 분류만 보존하고 임의 문자열을 로그에 노출하지 않는다")
    void safeFinishReason(CapturedOutput output) {
        var response = responseWith("OK");
        when(response.getResult().getMetadata().getFinishReason()).thenReturn("MAX_TOKENS");
        when(call.chatResponse()).thenReturn(response);
        assertEquals(LlmResult.FinishReason.LENGTH,llm.generate("system","input").finishReason());
        when(response.getResult().getMetadata().getFinishReason()).thenReturn("synthetic-private-reason");
        var result = llm.generate("system","input");
        assertEquals(LlmResult.FinishReason.OTHER,result.finishReason());
        assertFalse(result.toString().contains("synthetic-private-reason"));
        assertFalse(output.toString().contains("synthetic-private-reason"));
        assertEquals(LlmResult.FinishReason.FILTERED,LlmResult.FinishReason.fromProvider("content_filter"));
        assertEquals(LlmResult.FinishReason.UNKNOWN,LlmResult.FinishReason.fromProvider(null));
    }

    @Test
    @DisplayName("사용량 미제공은 0이 아니라 null로 반환한다")
    void unknownUsage() {
        ChatResponse response = responseWith("OK");
        when(response.getMetadata().getUsage()).thenReturn(new EmptyUsage());
        when(call.chatResponse()).thenReturn(response);
        LlmResult result = llm.generate("system", "input");
        assertNull(result.promptTokens());
        assertNull(result.completionTokens());
        assertNull(result.totalTokens());
    }

    @Test
    @DisplayName("빈 응답은 공통 오류 코드로 처리한다")
    void rejectsBlankResponse() {
        // 응답 목 객체를 먼저 만들어 Mockito 스텁 설정이 중첩되지 않게 한다.
        ChatResponse blankResponse = responseWith(" ");
        when(call.chatResponse()).thenReturn(blankResponse);
        assertFailure(ErrorCode.AI_EMPTY_RESPONSE, () -> llm.generate("system", "input"));
        when(call.chatResponse()).thenReturn(null);
        assertFailure(ErrorCode.AI_EMPTY_RESPONSE, () -> llm.generate("system", "input"));
    }

    @Test
    @DisplayName("비정상 종료의 빈 응답은 종료 사유와 사용량을 게이트웨이에 보존한다")
    void preservesEmptyAbnormalFinishMetadata(CapturedOutput output) {
        var response=responseWith("");
        var usage=mock(Usage.class);
        when(usage.getPromptTokens()).thenReturn(12);
        when(usage.getCompletionTokens()).thenReturn(0);
        when(usage.getTotalTokens()).thenReturn(12);
        when(response.getMetadata().getUsage()).thenReturn(usage);
        when(response.getResult().getMetadata().getFinishReason()).thenReturn("unexpected_tool_call");
        when(call.chatResponse()).thenReturn(response);
        var result=llm.generate("system","input");
        assertEquals(LlmResult.FinishReason.TOOL_CALL,result.finishReason());
        assertEquals(LlmResult.OutputState.EMPTY,result.outputState());
        assertEquals(0,result.completionTokens());
        assertTrue(output.toString().contains("finishReason=TOOL_CALL outputTokens=0"));
        assertEquals(LlmResult.FinishReason.REFUSED,LlmResult.FinishReason.fromProvider("refusal"));
        assertEquals(LlmResult.FinishReason.FILTERED,LlmResult.FinishReason.fromProvider("image_safety"));
        assertEquals(LlmResult.OutputState.ZERO_REPORTED,new LlmResult("{}",12,0,12,1).outputState());
        assertEquals(LlmResult.OutputState.TEXT,new LlmResult("{}",null,null,null,1).outputState());
    }

    @Test
    @DisplayName("비활성화 상태에서 가짜 성공을 반환하지 않는다")
    void disabledClientFails() {
        assertFailure(ErrorCode.AI_DISABLED, () -> new DisabledLlmClient().generate("system", "input"));
    }

    @Test
    @DisplayName("빈 입력은 모델에 보내지 않는다")
    void rejectsBlankInput() {
        assertFailure(ErrorCode.INVALID_INPUT, () -> llm.generate(" ", "input"));
        assertFailure(ErrorCode.INVALID_INPUT, () -> llm.generate("system", null));
        verifyNoInteractions(client);
    }

    @Test
    @DisplayName("공급자 오류의 상태 코드만 기록하며 민감한 원문과 원인을 반환하지 않는다")
    void sanitizesFailure(CapturedOutput output) {
        OpenAIServiceException provider = mock(OpenAIServiceException.class);
        when(provider.statusCode()).thenReturn(429);
        when(call.chatResponse()).thenThrow(new RuntimeException("synthetic-secret-body", provider));
        BusinessException error = assertFailure(ErrorCode.AI_CALL_FAILED, () -> llm.generate("system", "input"));
        assertEquals(ErrorCode.AI_CALL_FAILED.getMessage(), error.getMessage());
        assertNull(error.getCause());
        var classified=assertInstanceOf(LlmProviderException.class,error);
        assertEquals(429,classified.httpStatus());
        assertTrue(classified.retryable());
        assertTrue(output.toString().contains("httpStatus=429"));
        assertFalse(output.toString().contains("synthetic-secret-body"));
    }

    @Test
    @DisplayName("타임아웃은 원인 클래스명만 기록한다")
    void logsTimeoutType(CapturedOutput output) {
        when(call.chatResponse()).thenThrow(new RuntimeException("synthetic-private-request",
                new SocketTimeoutException("synthetic-private-request")));
        var classified=assertInstanceOf(LlmProviderException.class,
                assertFailure(ErrorCode.AI_CALL_FAILED, () -> llm.generate("system", "input")));
        assertNull(classified.httpStatus());
        assertTrue(classified.retryable());
        assertTrue(output.toString().contains("SocketTimeoutException"));
        assertFalse(output.toString().contains("synthetic-private-request"));
    }

    @Test
    @DisplayName("SDK 전체 요청 timeout만 고정 전송 예외로 식별하고 취소/기타 중단은 재시도하지 않는다")
    void distinguishesSdkCallDeadlineFromCancellation(CapturedOutput output) {
        var timeout = new java.io.InterruptedIOException("timeout");
        timeout.initCause(new java.io.IOException("Canceled")); // OkHttp timeoutExit cancels the call itself.
        var sdkTimeout = new com.openai.errors.OpenAIIoException("synthetic-private",timeout);
        when(call.chatResponse()).thenThrow(new RuntimeException("wrapped",sdkTimeout));
        var failure=assertInstanceOf(LlmProviderException.class,
                assertFailure(ErrorCode.AI_CALL_FAILED,()->llm.generate("system","input")));
        assertTrue(failure.retryable());
        assertNull(failure.getCause());
        for (Throwable cause : java.util.List.of(
                new com.openai.errors.OpenAIIoException("synthetic-private",new java.io.InterruptedIOException("interrupted")),
                new com.openai.errors.OpenAIIoException("synthetic-private",new java.io.InterruptedIOException("executor rejected")),
                new com.openai.errors.OpenAIIoException("synthetic-private",new java.io.IOException("Canceled")),
                new java.io.InterruptedIOException("timeout"),
                new java.util.concurrent.CancellationException("synthetic-private"),
                new InterruptedException("synthetic-private"))) {
            doThrow(new RuntimeException("wrapped",cause)).when(call).chatResponse();
            var cancelled=assertInstanceOf(LlmProviderException.class,
                    assertFailure(ErrorCode.AI_CALL_FAILED,()->llm.generate("system","input")));
            assertFalse(cancelled.retryable(),cause.getClass().getSimpleName());
            assertNull(cancelled.getCause());
        }
        assertFalse(output.toString().contains("synthetic-private"));
    }

    @Test
    @DisplayName("두 호환 공급자의 일시 오류와 영구·미확인 오류를 안전하게 구분한다")
    void classifiesTransientOnly() {
        for (int status : new int[]{408,429,500,502,503,504})
            assertTrue(new LlmProviderException(status,false).retryable());
        for (int status : new int[]{400,401,403,404,422,501})
            assertFalse(new LlmProviderException(status,true).retryable());
        assertFalse(new LlmProviderException(null,false).retryable());
        assertTrue(new LlmProviderException(null,true).retryable());
        var unavailable=mock(OpenAIServiceException.class);
        when(unavailable.statusCode()).thenReturn(503);
        when(call.chatResponse()).thenThrow(new RuntimeException("synthetic-private",unavailable));
        var failure=assertInstanceOf(LlmProviderException.class,
                assertFailure(ErrorCode.AI_CALL_FAILED,()->llm.generate("system","input")));
        assertEquals(503,failure.httpStatus());
        assertTrue(failure.retryable());
        assertNull(failure.getCause());
    }

    private ChatResponse responseWith(String content) {
        ChatResponse response = mock(ChatResponse.class, RETURNS_DEEP_STUBS);
        when(response.getResult().getOutput().getText()).thenReturn(content);
        return response;
    }

    private BusinessException assertFailure(ErrorCode expected, Runnable action) {
        BusinessException error = assertThrows(BusinessException.class, action::run);
        assertEquals(expected, error.getErrorCode());
        return error;
    }
}
