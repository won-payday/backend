package com.won.payday.ai.client;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OpenAiLlmClientTest {
    @Test
    @DisplayName("공통 클라이언트는 시스템 및 사용자 프롬프트를 전달한다")
    void generates() {
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        when(builder.build()).thenReturn(client);
        when(client.prompt().system("system").user("input").call().content()).thenReturn("OK");
        assertEquals("OK", new OpenAiLlmClient(builder).generate("system", "input"));
    }

    @Test
    @DisplayName("빈 응답은 실패로 처리한다")
    void rejectsBlankResponse() {
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
        when(builder.build()).thenReturn(client);
        when(client.prompt().system("system").user("input").call().content()).thenReturn(" ");
        assertThrows(LlmCallException.class, () -> new OpenAiLlmClient(builder).generate("system", "input"));
    }

    @Test
    @DisplayName("비활성화 상태에서 가짜 성공을 반환하지 않는다")
    void disabledClientFails() {
        assertThrows(LlmCallException.class, () -> new DisabledLlmClient().generate("system", "input"));
    }
}
