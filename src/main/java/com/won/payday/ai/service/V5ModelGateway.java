package com.won.payday.ai.service;

import com.won.payday.ai.client.LlmClient;
import com.won.payday.ai.client.LlmResult;
import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.ai.contract.V5WireGuard;
import com.won.payday.ai.prompt.V5PromptRegistry;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 모델 호출의 내부 경계이며 컨트롤러나 실행·승인 서비스가 아니다.
 * 인증 고객의 동일 run/version에 속한 서버 투영과 근거 집합만 전달한다.
 * 클라이언트가 직접 제공한 payload는 사용하지 않는다.
 */
@Component
@RequiredArgsConstructor
public class V5ModelGateway {
    private static final Set<String> MEETING = Set.of("open", "challenge", "reply");
    private final V5PromptRegistry registry;
    private final V5JsonSchemaValidator schema;
    private final V5WireGuard guard;
    private final LlmClient client;


    /**
     * 형식 검증을 거친 제안이며 승인안이나 공개 가능한 발언이 아니다.
     * 모델 원본 응답을 저장하거나 로그에 남기지 않는다.
     * 공개 전에 서버 후속 검증과 원자적인 세션 상태 전이가 필요하다.
     */
    public record WireResult(String requestId, String role, String stage,
                             Map<String,Object> response) {
        @Override public String toString() {
            return "WireResult[contract-checked, not approved]";
        }
    }

    /** 선택적 수정 비교의 호출 여부만 판단한다. 실제 호출 시 기존 승인 게이트를 다시 확인한다. */
    boolean comparisonEnabled() {
        return registry.activationAllowed() && client.enabled();
    }

    /** 의견의 선택적 호출만 판단. 실제 호출은 기존 승인 게이트를 다시 검증한다. */
    boolean opinionEnabled() {
        return registry.activationAllowed() && client.enabled();
    }

    public WireResult invoke(String key, String runId, long dataVersion,
                             Map<String,Object> serverPayload, Set<String> serverEvidenceIds) {
        registry.requireActivationAllowed();
        var entry = registry.loadForInspection(key);
        String[] parts = key.split("\\.");
        String role = parts[0], stage = parts[1];
        String requestId = UUID.randomUUID().toString();
        Set<String> evidence = Set.copyOf(serverEvidenceIds);
        // 재시도와 모델 응답이 서버 투영을 변경하지 못하도록 복사한다.
        var payload = schema.readObject(schema.writeJson(serverPayload));
        var request = new LinkedHashMap<String,Object>();
        request.put("run_id", runId);
        request.put("data_version", dataVersion);
        request.put("request_id", requestId);
        request.put("role", role);
        request.put("stage", stage);
        request.put("payload", payload);
        try {
            guard.validateRequestAgainstSession(key, request, runId, dataVersion, payload);
        } catch (BusinessException e) {
            if (e.getErrorCode() != ErrorCode.INVALID_INPUT) throw e;
            throw new IllegalStateException("서버 AI 요청 계약 검증 실패");
        }
        if (MEETING.contains(stage)) {
            var publicIds = ids((List<?>) payload.get("public_evidence"), "evidence_id");
            if (!evidence.containsAll(publicIds)) {
                throw new IllegalStateException("공개 근거가 서버 범위를 벗어났습니다.");
            }
            evidence = publicIds;
        }
        Object expectedSpeechId = payload.get("referenced_speech") instanceof Map<?,?> speech
                ? speech.get("speech_id") : null;
        String userJson = schema.writeJson(request);

        // 응답 형식 오류나 공급자 호출 실패만 한 번 재시도한다.
        // 요청 자체 오류, 비활성 상태, BLOCKED 응답은 재시도하지 않는다.
        // SDK 자체 재시도는 별도 설정이다.
        for (int attempt = 0; attempt < 2; attempt++) {
            LlmResult result;
            try {
                result = client.generate(entry.prompt(), userJson);
                if (result == null || result.content() == null || result.content().isBlank()) {
                    throw new BusinessException(ErrorCode.AI_EMPTY_RESPONSE);
                }
            } catch (BusinessException e) {
                var code = e.getErrorCode();
                if (code == ErrorCode.INVALID_INPUT) {
                    // 공급자에 전달할 내부 입력 자체가 잘못된 경우 재시도하지 않는다.
                    throw new IllegalStateException("AI 호출 입력 검증 실패");
                }
                if (code != ErrorCode.AI_CALL_FAILED && code != ErrorCode.AI_EMPTY_RESPONSE) throw e;
                if (attempt == 1) throw new BusinessException(ErrorCode.AI_CALL_FAILED);
                continue;
            }
            try {
                var response = schema.readObject(result.content());
                // ANALYZE/PREPARE의 CALC는 재개 경계에서 형식·연산·대상·근거를 함께 검증한다.
                // 잘못된 CALC도 안전한 REJECTED로 교정할 수 있도록 여기서 먼저 소모하지 않는다.
                boolean calculation = "CALC".equals(response.get("type")) && Set.of("analyze","prepare").contains(stage);
                if (!calculation) guard.validateResponse(stage, response, expectedSpeechId, evidence);
                if ("FACT_PACK".equals(response.get("type"))) {
                    // 설명 수정이 허용된 경우에도 모델이 만든 사실은 사용하지 않는다.
                    var facts = guard.validateFactPack(response, object(payload.get("server_fact_pack")), evidence);
                    response = new LinkedHashMap<>(Map.of("type", "FACT_PACK", "payload", facts));
                } else if ("compare".equals(stage)) {
                    guard.validateCompare(response, evidence, ids((List<?>) payload.get("changes"), "item_ref"),
                            ids((List<?>) object(payload.get("validation")).get("blockers"), "issue_ref"));
                }
                return new WireResult(requestId, role, stage, response);
            } catch (BusinessException e) {
                if (e.getErrorCode() != ErrorCode.INVALID_INPUT) throw e;
                if (attempt == 1) {
                    // 거절된 JSON, 고객 답변, 공급자 오류 상세는 응답에 포함하지 않는다.
                    throw new BusinessException(ErrorCode.AI_CALL_FAILED, "AI 응답을 검증할 수 없습니다.");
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
