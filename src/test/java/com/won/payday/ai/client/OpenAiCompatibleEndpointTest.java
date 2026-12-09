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
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

/** 실제 Spring AI SDK의 호환 경로 확인. 외부 연결 없이 loopback HTTP 서버만 사용한다. */
class OpenAiCompatibleEndpointTest {
    @Test
    @DisplayName("동일 SDK가 공급자별 주소·모델·출력 토큰 제한을 실제 JSON에 전송한다")
    void sendsToSelectedCompatibilityPath() throws Exception {
        verify("/v1","gpt-test",false,"");
        verify("/v1","gpt-6.1-terra",false,"medium");
        verify("/v1beta/openai/","gemini-test",true,"medium");
    }

    @Test
    @DisplayName("운영 공통/채팅 SDK 재시도 설정은 0이며 실제 500 응답의 어댑터 호출 한 건은 HTTP 한 번만 전송")
    void sdkDoesNotRetryTransientHttpError() throws Exception {
        var loader = new org.springframework.beans.factory.config.YamlPropertiesFactoryBean();
        loader.setResources(new org.springframework.core.io.ClassPathResource("application.yml"));
        var properties = java.util.Objects.requireNonNull(loader.getObject());
        assertEquals("0",properties.getProperty("spring.ai.openai.max-retries"));
        assertEquals("0",properties.getProperty("spring.ai.openai.chat.max-retries"));
        verifyNoRetry(LlmProvider.OPENAI, "/v1", "gpt-test");
        verifyNoRetry(LlmProvider.GEMINI, "/v1beta/openai/", "gemini-test");
    }

    @Test
    @DisplayName("실제 호환 SDK timeout은 일시 실패이며 SDK 자체 전송은 한 번")
    void sdkTimeoutIsClassifiedWithoutHiddenRetry() throws Exception {
        for (var provider : LlmProvider.values()) {
            var attempts=new java.util.concurrent.atomic.AtomicInteger();
            var release=new java.util.concurrent.CountDownLatch(1);
            var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
            server.createContext("/",exchange->{
                try(exchange) {
                    attempts.incrementAndGet();
                    exchange.getRequestBody().readAllBytes();
                    try { release.await(10,java.util.concurrent.TimeUnit.SECONDS); }
                    catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                }
            });
            server.start();
            try {
                String name=provider==LlmProvider.OPENAI?"gpt-test":"gemini-test";
                var model=OpenAiChatModel.builder().options(provider.optionsBuilder(name,"synthetic-loopback-only")
                        .baseUrl("http://127.0.0.1:"+server.getAddress().getPort()+"/v1")
                        .timeout(Duration.ofSeconds(2)).build()).build();
                var adapter=new OpenAiLlmClient(ChatClient.builder(model),model);
                var error=assertThrows(LlmProviderException.class,()->adapter.generate("Return JSON","{}"));
                assertNull(error.httpStatus());
                assertTrue(error.retryable());
                assertEquals(1,attempts.get());
            } finally {
                release.countDown();
                server.stop(0);
            }
        }
    }

    private void verifyNoRetry(LlmProvider provider, String path, String modelName) throws Exception {
        var attempts = new java.util.concurrent.atomic.AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/",exchange->{
            try(exchange) {
                attempts.incrementAndGet();
                exchange.getRequestBody().readAllBytes();
                byte[] body="{\"error\":{\"message\":\"synthetic-error\",\"type\":\"server_error\"}}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type","application/json");
                exchange.sendResponseHeaders(500,body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        try {
            var model = OpenAiChatModel.builder().options(provider.optionsBuilder(modelName, "synthetic-loopback-only")
                    .baseUrl("http://127.0.0.1:"+server.getAddress().getPort()+path)
                    .timeout(Duration.ofSeconds(10)).build()).build();
            var adapter = new OpenAiLlmClient(ChatClient.builder(model),model);
            var error = assertThrows(com.won.payday.global.exception.BusinessException.class,
                    ()->adapter.generate("Return JSON","{\"input\":1}"));
            assertEquals(com.won.payday.global.exception.ErrorCode.AI_CALL_FAILED,error.getErrorCode());
            assertEquals(1,attempts.get(),"게이트웨이 밖 SDK 재전송 금지");
        } finally {
            server.stop(0);
        }
    }

    private void verify(String basePath,String modelName,boolean jsonMode,String effort) throws Exception {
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
            var provider = jsonMode ? LlmProvider.GEMINI : LlmProvider.OPENAI;
            var builder = provider.optionsBuilder(modelName, "synthetic-loopback-only",effort);
            assertEquals(provider.baseUrl(), builder.build().getBaseUrl());
            assertEquals(0, builder.build().getMaxRetries());
            provider.applyOutputCap(builder, 123);
            // 테스트에서만 고정 외부 주소를 loopback으로 대체한다.
            builder.baseUrl("http://127.0.0.1:"+server.getAddress().getPort()+basePath)
                    .timeout(Duration.ofSeconds(10));
            var model=OpenAiChatModel.builder().options(builder.build()).build();
            LlmClient adapter=new OpenAiLlmClient(ChatClient.builder(model),model);
            var result=adapter.generate("Public synthetic {system}","{\"input\":1}");
            assertEquals((basePath.endsWith("/")?basePath:basePath+"/")+"chat/completions",requestPath.get());
            assertEquals(Boolean.TRUE,authorized.get());
            var body=JsonMapper.builder().build().readTree(requestBody.get());
            assertEquals(modelName,body.path("model").asText());
            if (jsonMode || effort.isEmpty()) {
                assertFalse(body.hasNonNull("reasoning_effort"));
            } else {
                assertEquals(effort,body.path("reasoning_effort").asText());
                assertFalse(body.hasNonNull("temperature"));
                assertFalse(body.hasNonNull("top_p"));
            }
            if(jsonMode) {
                assertEquals(123, body.path("max_tokens").asInt());
                assertFalse(body.hasNonNull("max_completion_tokens"));
                assertEquals("json_object",body.path("response_format").path("type").asText());
                assertFalse(body.path("response_format").has("json_schema"));
            } else {
                assertEquals(123, body.path("max_completion_tokens").asInt());
                assertFalse(body.hasNonNull("max_tokens"));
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
