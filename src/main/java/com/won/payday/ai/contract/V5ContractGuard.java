package com.won.payday.ai.contract;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.stereotype.Component;

/**
 * v5 내부 계약의 교차 필드 검사. 금융 계산·권한 확인·DB 트랜잭션을 대신하지 않는다.
 * 호출 서비스(#65)가 실제 세션의 검증값으로 이 검사를 호출해야 한다.
 */
@Component
public class V5ContractGuard {
    private static final Set<String> ROLES = Set.of("pudding", "wibee", "dooji");
    private final V5JsonSchemaValidator schema;

    public V5ContractGuard(V5JsonSchemaValidator schema) { this.schema = schema; }

    // 팀 승인과 원문 대조 전에는 등록표가 false인 경우 무조건 호출 금지.
    public void requireActivation() {
        try (InputStream in = getClass().getResourceAsStream("/prompts/personas-v5/registry.json")) {
            if (in == null || !Boolean.TRUE.equals(schema.readObject(
                    new String(in.readAllBytes(), StandardCharsets.UTF_8)).get("activation_allowed"))) {
                reject("AI 호출 비활성");
            }
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            reject("AI 등록표 확인 실패");
        }
    }

    /** 이전 내부 정규화 계약 전용. 팀 원문 모델 응답에 직접 사용하지 않는다. */
    public void validateQuestion(Map<String, Object> question) {
        schema.validate("internal/question", question);
        Set<Object> ids = new HashSet<>();
        for (var choice : objects(question.get("choices"))) {
            require(ids.add(choice.get("option_id")), "중복 선택지 ID");
        }
    }

    public void validateAnswer(Map<String, Object> question, Map<String, Object> answer, String expectedOwner) {
        validateQuestion(question);
        schema.validate("internal/answer", answer);
        require(Objects.equals(question.get("question_id"), answer.get("question_id")), "질문 ID 불일치");
        require(Objects.equals(question.get("scope"), answer.get("scope")), "질문 범위 불일치");
        require(Objects.equals(expectedOwner, answer.get("owner_agent")), "답변 소유자 불일치");
        switch ((String) answer.get("answer_type")) {
            case "DIRECT_AMOUNT" -> require(Boolean.TRUE.equals(question.get("allow_direct_amount")), "직접 입력 불가");
            case "SKIP" -> require(Boolean.TRUE.equals(question.get("allow_skip")), "건너뛰기 불가");
            case "OPTION" -> {
                var choice = objects(question.get("choices")).stream()
                        .filter(c -> Objects.equals(c.get("option_id"), answer.get("option_id"))).findFirst();
                require(choice.isPresent(), "존재하지 않는 선택지");
                // 서버가 보관한 선택지의 금액만 사용한다.
                require(sameNumber(choice.orElseThrow().get("amount_krw"), answer.get("amount_krw")), "선택 금액 불일치");
            }
            default -> reject("답변 유형 오류");
        }
    }

    public void validatePrepare(Map<String, Object> request, String runId, long dataVersion, String recipient) {
        schema.validate("internal/prepare-request", request);
        require(ROLES.contains(recipient) && recipient.equals(request.get("role")), "수신 역할 불일치");
        checkVersion(request, runId, dataVersion);
        var payload = object(request.get("payload"));
        require(recipient.equals(payload.get("agent_type")), "준비 역할 불일치");
        checkVersion(object(payload.get("context")), runId, dataVersion);
        var factPack = object(payload.get("fact_pack"));
        checkVersion(object(factPack.get("context")), runId, dataVersion);
        V5WireGuard.validateOptionRanges(factPack);
        for (var result : objects(payload.get("calculation_results"))) {
            checkVersion(object(result.get("context")), runId, dataVersion);
        }
        for (var answer : objects(payload.get("private_answers"))) {
            require(recipient.equals(answer.get("owner_agent")), "비공개 답변 소유자 불일치");
            require(Set.of("LOCAL_PREFERENCE", "LOCAL_CONDITION").contains(answer.get("scope")), "비공개 답변 범위 오류");
        }
        if (payload.get("local_context") != null) {
            var local = object(payload.get("local_context"));
            checkVersion(object(local.get("context")), runId, dataVersion);
            require(recipient.equals(local.get("owner_agent")), "개인 조건 소유자 불일치");
            V5WireGuard.validateOptionRanges(local);
            for (var constraint : objects(local.get("constraints"))) {
                require(recipient.equals(constraint.get("owner_agent")), "중첩 개인 조건 소유자 불일치");
            }
        }
    }

    // 서버가 금융 검산한 검증 객체만 받는다. 세 역할별 각각 VALID인지 확인한다.
    public void validateMeetingGate(List<Map<String, Object>> candidates, String runId, long dataVersion) {
        require(candidates.size() == 3, "후보 수 오류");
        Set<Object> roles = new HashSet<>(), planIds = new HashSet<>();
        for (var result : candidates) {
            schema.validate("internal/validated-candidate", result);
            require("VALID".equals(result.get("validation_status")), "금융 검증 미완료");
            var candidate = object(result.get("candidate"));
            checkVersion(object(candidate.get("context")), runId, dataVersion);
            require(roles.add(candidate.get("agent_type")), "후보 역할 중복");
            require(planIds.add(candidate.get("plan_id")), "계획 ID 중복");
        }
        require(roles.equals(ROLES), "후보 역할 누락");
    }

    /** 12/01 이전 고정 9턴 정규화 fixture 전용. 실제 요청 의견은 V5WireGuard 및 세션 서비스가 검증한다. */
    @Deprecated(forRemoval = false)
    public void validateMeetingState(Map<String, Object> state) {
        schema.validate("internal/meeting-state", state);
        List<?> seats = (List<?>) state.get("seat_order");
        var cards = objects(state.get("cards"));
        Set<Object> roles = new HashSet<>(), ids = new HashSet<>();
        for (var card : cards) {
            require(roles.add(card.get("role")) && ids.add(card.get("plan_ref")), "공개 카드 중복");
        }
        require(roles.equals(ROLES), "공개 카드 역할 누락");
        Set<Object> evidence = new HashSet<>();
        for (var card : cards) evidence.addAll((List<?>) card.get("public_evidence_ids"));
        var turns = objects(state.get("turns"));
        for (int i = 0; i < turns.size(); i++) {
            var turn = turns.get(i);
            int n = i + 1;
            require(number(turn.get("turn_no")) == n, "발언 순서 오류");
            String speaker;
            String stage;
            Integer respondsTo;
            if (n <= 3) {
                speaker = (String) seats.get(i);
                stage = "OPEN";
                respondsTo = null;
            } else {
                int pair = (n - 4) / 2;
                int challenger = Math.floorMod(seats.indexOf("wibee") - pair, 3);
                int target = (challenger + 1) % 3;
                boolean challenge = n % 2 == 0;
                speaker = (String) seats.get(challenge ? challenger : target);
                stage = challenge ? "CHALLENGE" : "REPLY";
                respondsTo = challenge ? target + 1 : n - 1;
            }
            require(speaker.equals(turn.get("speaker")) && stage.equals(turn.get("stage")), "화자 또는 단계 불일치");
            require(sameNumber(respondsTo, turn.get("responds_to")), "참조 발언 불일치");
            V5WireGuard.validateSpeechText(stage, (String) turn.get("text"));
            require(evidence.containsAll((List<?>) turn.get("evidence_ids")), "미공개 근거 참조");
        }
    }

    /** 과거 숫자 순번 기반 내부 fixture 전용. 실행 경로는 문자열 발언 ID를 사용한다. */
    @Deprecated(forRemoval = false)
    public void validateSpeechResponse(String stage, Map<String, Object> response, Integer expectedReference,
                                       Set<String> allowedEvidence) {
        require(Set.of("OPEN", "CHALLENGE", "REPLY").contains(stage), "발언 단계 오류");
        schema.validate("internal/" + stage.toLowerCase(Locale.ROOT) + "-response", response);
        V5WireGuard.validateSpeechText(stage, (String) response.get("text"));
        require(sameNumber(expectedReference, response.get("responds_to")), "참조 발언 불일치");
        require(allowedEvidence.containsAll((List<?>) response.get("evidence_ids")), "미공개 근거 참조");
        // 텍스트의 숫자·조건 및 비공개 재서술 여부는 검증된 카드와 별도로 대조해야 한다.
    }

    private static void checkVersion(Map<String, Object> context, String runId, long dataVersion) {
        require(runId.equals(context.get("run_id")) && number(context.get("data_version")) == dataVersion, "분석 버전 불일치");
    }
    private static long number(Object value) {
        if (!(value instanceof Number n)) { reject("숫자 형식 오류"); return 0; }
        try {
            return new java.math.BigDecimal(n.toString()).longValueExact();
        } catch (ArithmeticException | NumberFormatException e) {
            reject("정수 범위 오류");
            return 0;
        }
    }
    private static boolean sameNumber(Object a, Object b) {
        return a == null || b == null ? a == b : a instanceof Number && b instanceof Number && number(a) == number(b);
    }
    @SuppressWarnings("unchecked")
    private static Map<String, Object> object(Object value) {
        if (!(value instanceof Map<?, ?>)) reject("객체 형식 오류");
        return (Map<String, Object>) value;
    }
    private static List<Map<String, Object>> objects(Object value) {
        if (!(value instanceof List<?>)) reject("배열 형식 오류");
        return ((List<?>) value).stream().map(V5ContractGuard::object).toList();
    }
    private static void require(boolean valid, String reason) { if (!valid) reject(reason); }
    private static void reject(String reason) { throw new BusinessException(ErrorCode.INVALID_INPUT, reason); }
}
