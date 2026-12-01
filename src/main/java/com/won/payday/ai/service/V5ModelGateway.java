package com.won.payday.ai.service;

import com.won.payday.ai.client.LlmClient;
import com.won.payday.ai.client.LlmResult;
import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.ai.contract.V5WireGuard;
import com.won.payday.ai.prompt.V5PromptRegistry;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Internal model boundary; never a controller or an execution/approval service.
 * The caller MUST supply the authenticated customer's server-owned projection
 * and evidence set from the same run/version. No client-provided payloads.
 */
@Component
public class V5ModelGateway {
    private static final Set<String> MEETING = Set.of("open", "challenge", "reply");
    private final V5PromptRegistry registry;
    private final V5JsonSchemaValidator schema;
    private final V5WireGuard guard;
    private final LlmClient client;

    public V5ModelGateway(V5PromptRegistry registry, V5JsonSchemaValidator schema,
                          V5WireGuard guard, LlmClient client) {
        this.registry = registry;
        this.schema = schema;
        this.guard = guard;
        this.client = client;
    }

    /**
     * A wire-checked proposal, NOT an approved plan or a publishable speech.
     * Do not persist/log the original model response. Subsequent server checks
     * and atomic session transition are required before publishing any result.
     */
    public record WireResult(String requestId, String role, String stage,
                             Map<String,Object> response) {
        @Override public String toString() {
            return "WireResult[contract-checked, not approved]";
        }
    }

    public WireResult invoke(String key, String runId, long dataVersion,
                             Map<String,Object> serverPayload, Set<String> serverEvidenceIds) {
        registry.requireActivationAllowed();
        var entry = registry.loadForInspection(key);
        String[] parts = key.split("\\.");
        String role = parts[0], stage = parts[1];
        String requestId = UUID.randomUUID().toString();
        Set<String> evidence = Set.copyOf(serverEvidenceIds);
        // Snapshot the trusted projection; neither a retry nor model output may change it.
        var payload = schema.readObject(schema.writeJson(serverPayload));
        var request = new LinkedHashMap<String,Object>();
        request.put("run_id", runId);
        request.put("data_version", dataVersion);
        request.put("request_id", requestId);
        request.put("role", role);
        request.put("stage", stage);
        request.put("payload", payload);
        guard.validateRequestAgainstSession(key, request, runId, dataVersion, payload);
        if (MEETING.contains(stage)) {
            var publicIds = ids((List<?>) payload.get("public_evidence"), "evidence_id");
            if (!evidence.containsAll(publicIds)) {
                throw new BusinessException(ErrorCode.INVALID_INPUT, "Public evidence is outside the server scope.");
            }
            evidence = publicIds;
        }
        Object expectedSpeechId = payload.get("referenced_speech") instanceof Map<?,?> speech
                ? speech.get("speech_id") : null;
        String userJson = schema.writeJson(request);

        // Retry once for malformed output or a transient provider error. Never
        // retry an invalid request, disabled provider, or BLOCKED response.
        // Provider/SDK retries are separately configured.
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                LlmResult result = client.generate(entry.prompt(), userJson);
                if (result == null || result.content() == null || result.content().isBlank()) {
                    throw new BusinessException(ErrorCode.AI_EMPTY_RESPONSE);
                }
                var response = schema.readObject(result.content());
                guard.validateResponse(stage, response, expectedSpeechId, evidence);
                if ("FACT_PACK".equals(response.get("type"))) {
                    // Discard model-authored facts, including permitted explanatory edits.
                    var facts = guard.validateFactPack(response, object(payload.get("server_fact_pack")), evidence);
                    response = new LinkedHashMap<>(Map.of("type", "FACT_PACK", "payload", facts));
                } else if ("compare".equals(stage)) {
                    guard.validateCompare(response, evidence, ids((List<?>) payload.get("changes"), "item_ref"),
                            ids((List<?>) object(payload.get("validation")).get("blockers"), "issue_ref"));
                }
                return new WireResult(requestId, role, stage, response);
            } catch (BusinessException e) {
                var code = e.getErrorCode();
                if (code != ErrorCode.INVALID_INPUT && code != ErrorCode.AI_CALL_FAILED
                        && code != ErrorCode.AI_EMPTY_RESPONSE) throw e;
                if (attempt == 1) {
                    // Never include rejected JSON, a user answer, or provider detail.
                    throw new BusinessException(ErrorCode.AI_CALL_FAILED, "AI response could not be verified.");
                }
            }
        }
        throw new BusinessException(ErrorCode.AI_CALL_FAILED);
    }

    private static Set<String> ids(List<?> rows, String key) {
        Set<String> result = new HashSet<>();
        for (Object row : rows) result.add((String) object(row).get(key));
        return Set.copyOf(result);
    }

    @SuppressWarnings("unchecked")
    private static Map<String,Object> object(Object value) {
        return (Map<String,Object>) value;
    }
}
