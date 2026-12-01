package com.won.payday.ai.service;

import com.won.payday.ai.client.LlmClient;
import com.won.payday.ai.client.LlmResult;
import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.ai.contract.V5WireGuard;
import com.won.payday.ai.prompt.V5PromptRegistry;
import com.won.payday.global.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class V5ModelGatewayTest {
    private final V5PromptRegistry registry = mock(V5PromptRegistry.class);
    private final V5JsonSchemaValidator schema = new V5JsonSchemaValidator();
    private final V5WireGuard guard = mock(V5WireGuard.class);
    private final LlmClient client = mock(LlmClient.class);
    private final V5ModelGateway gateway = new V5ModelGateway(registry, schema, guard, client);

    private void registered() {
        when(registry.loadForInspection("common.analyze")).thenReturn(
                new V5PromptRegistry.PromptEntry("common.analyze", "system", "request", "response"));
    }

    @Test void disabledRegistryNeverCallsProvider() {
        doThrow(new IllegalStateException("disabled")).when(registry).requireActivationAllowed();
        assertThrows(IllegalStateException.class, () -> gateway.invoke(
                "common.analyze", "run", 1, Map.of(), Set.of()));
        verifyNoInteractions(client);
    }

    @Test void invalidRequestNeverCallsProvider() {
        registered();
        doThrow(new IllegalStateException("invalid request")).when(guard)
                .validateRequestAgainstSession(anyString(), anyMap(), anyString(), anyLong(), anyMap());
        assertThrows(IllegalStateException.class, () -> gateway.invoke(
                "common.analyze", "run", 1, Map.of(), Set.of()));
        verifyNoInteractions(client);
    }

    @Test void retriesMalformedResponseWithSameEnvelope() {
        registered();
        when(client.generate(eq("system"), anyString()))
                .thenReturn(new LlmResult("{}", null, null, null, 1))
                .thenReturn(new LlmResult("{\"type\":\"BLOCKED\",\"payload\":{}}", null, null, null, 1));
        // First answer violates the real analyze response schema; the second is
        // accepted here by a mocked boundary to isolate retry/envelope behavior.
        doAnswer(inv -> {
            Map<?,?> response = inv.getArgument(1);
            if (response.isEmpty()) schema.validate("wire-analyze-response", Map.of());
            return null;
        }).when(guard).validateResponse(eq("analyze"), anyMap(), isNull(), anySet());
        var result = gateway.invoke("common.analyze", "run", 1, Map.of(), Set.of());
        assertEquals("BLOCKED", result.response().get("type"));
        var captured = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(client, times(2)).generate(eq("system"), captured.capture());
        assertEquals(captured.getAllValues().get(0), captured.getAllValues().get(1));
        assertEquals(result.requestId(), schema.readObject(captured.getValue()).get("request_id"));
    }

    @Test void rejectsDuplicateJsonAndStopsAfterTwoAttempts() {
        registered();
        when(client.generate(anyString(), anyString()))
                .thenReturn(new LlmResult("{\"type\":1,\"type\":2}", null, null, null, 1));
        assertThrows(BusinessException.class, () -> gateway.invoke(
                "common.analyze", "run", 1, Map.of(), Set.of()));
        verify(client, times(2)).generate(anyString(), anyString());
    }
}
