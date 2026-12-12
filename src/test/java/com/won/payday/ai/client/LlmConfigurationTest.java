package com.won.payday.ai.client;

import com.won.payday.ai.prompt.V5PromptRegistry;
import com.won.payday.ai.service.StudentAnalysisAccess;
import com.won.payday.ai.prompt.PromptLoader;
import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.member.service.JudgeAccessService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 합성 키만 사용하여 실제 application.yml의 WAS 설정 및 승인 경계를 검증한다. */
class LlmConfigurationTest {
    private final V5PromptRegistry registry = mock(V5PromptRegistry.class);
    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(LlmConfiguration.class)
            .withBean(V5PromptRegistry.class, () -> registry)
            .withBean(JudgeAccessService.class, () -> mock(JudgeAccessService.class))
            .withBean(StudentAnalysisAccess.class, () -> mock(StudentAnalysisAccess.class));

    @Test
    @DisplayName("OFF는 키·모델·등록표 승인과 무관하게 실제 호출을 차단한다")
    void disabled() {
        context.withPropertyValues("AI_CHAT_PROVIDER=none", "OPENAI_API_KEY=", "GEMINI_API_KEY=")
                .run(ctx -> {
                    assertNull(ctx.getStartupFailure());
                    var client = ctx.getBean(LlmClient.class);
                    assertInstanceOf(DisabledLlmClient.class, client);
                    assertFalse(client.enabled());
                    assertEquals(ErrorCode.AI_DISABLED, assertThrows(BusinessException.class,
                            () -> client.generate("system", "user")).getErrorCode());
                    verifyNoInteractions(registry);
                });
    }

    @Test
    @DisplayName("OpenAI 및 Gemini 환경변수는 서로 독립적으로 바인딩된다")
    void selectsProviderWithExactApproval() {
        when(registry.permitsProvider("openai", "gpt-5-mini")).thenReturn(true);
        when(registry.permitsProvider("gemini", "gemini-test")).thenReturn(true);
        context.withPropertyValues("AI_CHAT_PROVIDER=openai", "OPENAI_API_KEY=synthetic-openai",
                "OPENAI_MODEL=gpt-5-mini", "GEMINI_API_KEY=", "GEMINI_MODEL=")
                .run(ctx -> {
                    assertNull(ctx.getStartupFailure());
                    assertEquals(1, ctx.getBeansOfType(LlmClient.class).size());
                    assertTrue(ctx.getBean(LlmClient.class).enabled());
                });
        context.withPropertyValues("AI_CHAT_PROVIDER=gemini", "GEMINI_API_KEY=synthetic-gemini",
                "GEMINI_MODEL=gemini-test", "OPENAI_API_KEY=", "OPENAI_MODEL=gpt-other")
                .run(ctx -> {
                    assertNull(ctx.getStartupFailure());
                    assertEquals(1, ctx.getBeansOfType(LlmClient.class).size());
                    assertTrue(ctx.getBean(LlmClient.class).enabled());
                });
        verify(registry).permitsProvider("openai", "gpt-5-mini");
        verify(registry).permitsProvider("gemini", "gemini-test");
    }

    @Test
    @DisplayName("누락 키·모델, 다른 공급자, SDK 자동 재시도 덮어쓰기는 시작 실패")
    void refusesUnsafeConfig() {
        invalid("AI_CHAT_PROVIDER=other");
        invalid("AI_CHAT_PROVIDER=gemini", "GEMINI_MODEL=gemini-test",
                "GEMINI_API_KEY=", "OPENAI_API_KEY=synthetic-openai");
        invalid("AI_CHAT_PROVIDER=openai", "OPENAI_API_KEY=", "GEMINI_API_KEY=synthetic-gemini");
        invalid("AI_CHAT_PROVIDER=gemini", "GEMINI_MODEL=gpt-test", "GEMINI_API_KEY=synthetic");
        invalid("AI_CHAT_PROVIDER=gemini", "GEMINI_MODEL=", "GEMINI_API_KEY=synthetic");
        invalid("AI_CHAT_PROVIDER=openai", "OPENAI_API_KEY=synthetic", "spring.ai.openai.max-retries=1");
        invalid("AI_CHAT_PROVIDER=gemini", "GEMINI_MODEL=gemini-test", "GEMINI_API_KEY=synthetic",
                "spring.ai.openai.chat.max-retries=1");
        invalid("AI_CHAT_PROVIDER=none", "spring.ai.model.chat=openai");
        invalid("AI_CHAT_PROVIDER=openai", "OPENAI_API_KEY=synthetic", "OPENAI_REASONING_EFFORT=invalid");
        invalid("AI_CHAT_PROVIDER=gemini", "GEMINI_MODEL=gemini-test", "GEMINI_API_KEY=synthetic",
                "spring.ai.chat.client.observations.log-prompt=true");
        invalid("AI_CHAT_PROVIDER=openai", "OPENAI_API_KEY=synthetic",
                "spring.ai.chat.observations.log-completion=true");
    }

    private void invalid(String... properties) {
        context.withPropertyValues(properties).run(ctx -> assertNotNull(ctx.getStartupFailure()));
    }

    @Test
    @DisplayName("OpenAI 추론 수준은 허용 값만 적용하고 Gemini와 OFF에는 영향을 주지 않는다")
    void configuresReasoningOnlyForOpenAi() {
        for (String effort : new String[]{"", "low", "medium", "high"}) {
            context.withPropertyValues("AI_CHAT_PROVIDER=openai", "OPENAI_MODEL=gpt-6.1-terra",
                    "OPENAI_API_KEY=synthetic", "OPENAI_REASONING_EFFORT="+effort)
                    .run(ctx -> assertNull(ctx.getStartupFailure()));
            var options=LlmProvider.OPENAI.optionsBuilder("gpt-6.1-terra", "synthetic", effort).build();
            assertEquals(effort.isEmpty()?null:effort, options.getReasoningEffort());
            assertEquals(0, options.getMaxRetries());
        }
        context.withPropertyValues("AI_CHAT_PROVIDER=gemini", "GEMINI_MODEL=gemini-test",
                "GEMINI_API_KEY=synthetic", "OPENAI_REASONING_EFFORT=invalid")
                .run(ctx -> assertNull(ctx.getStartupFailure()));
        context.withPropertyValues("AI_CHAT_PROVIDER=none", "OPENAI_REASONING_EFFORT=invalid")
                .run(ctx -> assertNull(ctx.getStartupFailure()));
        var gemini=LlmProvider.GEMINI.optionsBuilder("gemini-test", "synthetic", "medium").build();
        assertNull(gemini.getReasoningEffort());
        assertEquals("JSON_OBJECT",gemini.getResponseFormat().getType().name());
    }

    @Test
    @DisplayName("등록표 잠금과 모델 불일치는 이미 구성한 어댑터에도 전송 직전 적용된다")
    void checksApprovalEverySend() {
        var delegate = mock(LlmClient.class);
        var budget = mock(PresentationAiBudget.class);
        var students = mock(StudentAnalysisAccess.class);
        var client = new LlmConfiguration.ApprovedClient(registry, LlmProvider.GEMINI, "gemini-test", delegate, budget, students);
        assertFalse(client.enabled());
        assertEquals(ErrorCode.AI_DISABLED, assertThrows(BusinessException.class,
                () -> client.generate("system", "user")).getErrorCode());
        verifyNoInteractions(delegate);
        when(registry.permitsProvider("gemini", "gemini-test")).thenReturn(true);
        var expected = new LlmResult("{}", 1, 1, 2, 3);
        when(delegate.generate("system", "user")).thenReturn(expected);
        assertTrue(client.enabled());
        assertEquals(ErrorCode.AI_ACCESS_DENIED, assertThrows(BusinessException.class,
                () -> client.generate("system", "user")).getErrorCode());
        doThrow(new BusinessException(ErrorCode.AI_ACCESS_DENIED)).when(students).requirePaidAllowed(2L);
        assertThrows(BusinessException.class, () -> client.admitRequest(2L));
        assertThrows(BusinessException.class, () -> client.generateForCustomer(2L, "system", "user"));
        verifyNoInteractions(budget, delegate);
        assertSame(expected, client.generateForCustomer(1L, "system", "user"));
        verify(budget).reserve(1L, "system", "user");
        when(registry.permitsProvider("gemini", "gemini-test")).thenReturn(false);
        assertThrows(BusinessException.class, () -> client.generateForCustomer(1L, "system", "user"));
        verify(delegate).generate("system", "user");
        verifyNoMoreInteractions(delegate);
    }

    @Test
    @DisplayName("재승인 대기 등록표와 WAS 설정을 결합해 이전 승인 조합도 OFF로 유지한다")
    void activationCandidateWithRealRegistry() {
        var actualRegistry = new V5PromptRegistry(new PromptLoader(), new V5JsonSchemaValidator());
        var actualContext = new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(LlmConfiguration.class)
                .withBean(V5PromptRegistry.class, () -> actualRegistry)
                .withBean(JudgeAccessService.class, () -> mock(JudgeAccessService.class))
                .withBean(StudentAnalysisAccess.class, () -> mock(StudentAnalysisAccess.class));
        actualContext.withPropertyValues("AI_CHAT_PROVIDER=none", "OPENAI_API_KEY=", "GEMINI_API_KEY=")
                .run(ctx -> {
                    assertNull(ctx.getStartupFailure());
                    assertInstanceOf(DisabledLlmClient.class, ctx.getBean(LlmClient.class));
                    assertFalse(ctx.getBean(LlmClient.class).enabled());
                });
        actualContext.withPropertyValues("AI_CHAT_PROVIDER=gemini", "GEMINI_MODEL=gemini-3.5-flash-lite",
                "GEMINI_API_KEY=synthetic-gemini", "OPENAI_API_KEY=")
                .run(ctx -> {
                    assertNull(ctx.getStartupFailure());
                    assertEquals(1, ctx.getBeansOfType(LlmClient.class).size());
                    assertInstanceOf(LlmConfiguration.ApprovedClient.class, ctx.getBean(LlmClient.class));
                    assertEquals(ErrorCode.AI_DISABLED, assertThrows(BusinessException.class,
                            () -> ctx.getBean(LlmClient.class).generate("synthetic", "synthetic")).getErrorCode());
                    assertFalse(ctx.getBean(LlmClient.class).enabled());
                });
        actualContext.withPropertyValues("AI_CHAT_PROVIDER=gemini", "GEMINI_MODEL=gemini-other",
                "GEMINI_API_KEY=synthetic-gemini")
                .run(ctx -> {
                    assertNull(ctx.getStartupFailure());
                    assertFalse(ctx.getBean(LlmClient.class).enabled());
                });
        actualContext.withPropertyValues("AI_CHAT_PROVIDER=openai", "OPENAI_MODEL=gpt-5-mini",
                "OPENAI_API_KEY=synthetic-openai")
                .run(ctx -> {
                    assertNull(ctx.getStartupFailure());
                    assertFalse(ctx.getBean(LlmClient.class).enabled());
                });
        // develop의 시연 후보(gpt-5.4-mini)도 #135 계약 재승인 전에는 OFF로 유지한다.
        actualContext.withPropertyValues("AI_CHAT_PROVIDER=openai", "OPENAI_MODEL=gpt-5.4-mini",
                "OPENAI_API_KEY=synthetic-openai")
                .run(ctx -> {
                    assertNull(ctx.getStartupFailure());
                    assertFalse(ctx.getBean(LlmClient.class).enabled());
                });
        // 실제 SDK 전송은 실행하지 않는다. 전송 직전 차단은 위 checksApprovalEverySend에서 모의 delegate로 검증한다.
    }

    @Test
    @DisplayName("고정 공급자 옵션은 올바른 주소·모델·JSON mode 및 SDK 0회 재시도를 사용한다")
    void providerOptions() {
        var gemini = LlmProvider.GEMINI.optionsBuilder("gemini-test", "synthetic-gemini").build();
        assertEquals("https://generativelanguage.googleapis.com/v1beta/openai/", gemini.getBaseUrl());
        assertEquals("gemini-test", gemini.getModel());
        assertEquals("JSON_OBJECT", gemini.getResponseFormat().getType().name());
        assertEquals(0, gemini.getMaxRetries());
        var openai = LlmProvider.OPENAI.optionsBuilder("gpt-test", "synthetic-openai").build();
        assertEquals("https://api.openai.com/v1", openai.getBaseUrl());
        assertEquals("gpt-test", openai.getModel());
        assertEquals(0, openai.getMaxRetries());
    }
}
