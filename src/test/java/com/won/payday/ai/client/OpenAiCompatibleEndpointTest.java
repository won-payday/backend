package com.won.payday.ai.client;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

/** 실제 Spring AI SDK의 호환 경로 확인. 외부 연결 없이 loopback HTTP 서버만 사용한다. */
class OpenAiCompatibleEndpointTest {
    @Test
    @DisplayName("동일 어댑터가 OpenAI 및 Gemini 호환 주소의 경로와 모델을 유지한다")
    void sendsToSelectedCompatibilityPath() throws Exception {
        verify("/v1","gpt-test",false);
        verify("/v1beta/openai/","gemini-test",true);
    }

    private void verify(String basePath,String modelName,boolean jsonMode) throws Exception {
        var requestPath=new AtomicReference<String>();
        var requestBody=new AtomicReference<String>();
        var authorized=new AtomicReference<Boolean>();
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/",exchange->{
            try(exchange) {
                requestPath.set(exchange.getRequestURI().getPath());
                requestBody.set(new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8));
                authorized.set("Bearer synthetic-loopback-only".equals(exchange.getRequestHeaders().getFirst("Authorization")));
                var response="""
                        {"id":"synthetic-id","object":"chat.completion","created":1,"model":"%s",
                         "choices":[{"index":0,"message":{"role":"assistant","content":"OK"},"finish_reason":"stop"}],
                         "usage":{"prompt_tokens":12,"completion_tokens":3,"total_tokens":15}}
                        """.formatted(modelName).getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type","application/json");
                exchange.sendResponseHeaders(200,response.length);
                exchange.getResponseBody().write(response);
            }
        });
        server.start();
        try {
            var builder=OpenAiChatOptions.builder()
                    .baseUrl("http://127.0.0.1:"+server.getAddress().getPort()+basePath)
                    .apiKey("synthetic-loopback-only").model(modelName)
                    .timeout(Duration.ofSeconds(10)).maxRetries(0);
            if (jsonMode) {
                var settings=LiveProviderSettings.from(java.util.Map.of(
                        "PAYDAY_LIVE_AI_PROVIDER","GEMINI","GEMINI_MODEL",modelName));
                builder.responseFormat(settings.responseFormat());
            }
            var model=OpenAiChatModel.builder().options(builder.build()).build();
            LlmClient adapter=new OpenAiLlmClient(ChatClient.builder(model));
            var result=adapter.generate("Public synthetic {system}","{\"input\":1}");
            assertEquals((basePath.endsWith("/")?basePath:basePath+"/")+"chat/completions",requestPath.get());
            assertEquals(Boolean.TRUE,authorized.get());
            var body=JsonMapper.builder().build().readTree(requestBody.get());
            assertEquals(modelName,body.path("model").asText());
            if(jsonMode) {
                assertEquals("json_object",body.path("response_format").path("type").asText());
                assertFalse(body.path("response_format").has("json_schema"));
            } else {
                assertNotEquals("json_object",body.path("response_format").path("type").asText());
            }
            assertEquals("Public synthetic {system}",body.path("messages").get(0).path("content").asText());
            assertEquals("{\"input\":1}",body.path("messages").get(1).path("content").asText());
            assertEquals("OK",result.content());
            assertEquals(15,result.totalTokens());
        } finally {
            server.stop(0);
        }
    }
}
