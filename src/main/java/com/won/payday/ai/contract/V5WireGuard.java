package com.won.payday.ai.contract;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.stereotype.Component;

/** 팀 ZIP의 모델 응답 경계. 금융 검산 및 내부 정규화와 별개이다. */
@Component
public class V5WireGuard {
    private final V5JsonSchemaValidator schema;
    public V5WireGuard(V5JsonSchemaValidator schema) { this.schema = schema; }

    /** 원문 요청 봉투 및 공개 회의 투영 검증. 금융 payload 상세 매핑은 승인 전이다. */
    public void validateRequest(String key, Map<String,Object> request, String runId, long dataVersion) {
        require(key != null && key.matches("(common|pudding|wibee|dooji)\\.(analyze|prepare|open|challenge|reply|compare)"), "등록 키 오류");
        String[] parts = key.split("\\.");
        boolean meeting = Set.of("open","challenge","reply").contains(parts[1]);
        schema.validate(meeting ? "wire-meeting-request" : "wire-request", request);
        require(parts[0].equals(request.get("role")) && parts[1].equals(request.get("stage")), "등록 키 불일치");
        require(Objects.equals(runId,request.get("run_id")) && equal(dataVersion,request.get("data_version")), "분석 버전 불일치");
        if (meeting) {
            var payload = object(request.get("payload"));
            require(parts[0].equals(payload.get("speaker")), "화자 불일치");
            Set<Object> cardRoles = new HashSet<>(), planIds = new HashSet<>();
            for (Object card : (List<?>) payload.get("public_cards")) {
                var item = object(card);
                require(cardRoles.add(item.get("role")) && planIds.add(item.get("plan_ref")), "공개 카드 중복");
            }
            require(cardRoles.equals(Set.of("pudding","wibee","dooji")), "공개 카드 역할 누락");
            var history = (List<?>) payload.get("public_history");
            int turn = ((Number) payload.get("turn_no")).intValue();
            require(history.size() == turn - 1, "공개 이력 누락");
            List<Object> seenIds = new ArrayList<>();
            for (int i = 0; i < history.size(); i++) {
                var h = object(history.get(i));
                Object id = h.get("speech_id");
                require(equal(i+1,h.get("turn_no")) && seenIds.stream().noneMatch(x -> equal(x,id)), "발언 순서 또는 ID 오류");
                seenIds.add(id);
                validateSpeechText((String) h.get("stage"), (String) h.get("text"));
            }
            if (!parts[1].equals("open")) {
                var referenced = object(payload.get("referenced_speech"));
                require(!parts[0].equals(payload.get("addressed_to"))
                        && Objects.equals(payload.get("addressed_to"),referenced.get("speaker")), "응답 대상 불일치");
                require(history.stream().anyMatch(referenced::equals), "공개 이력에 없는 참조");
                if (parts[1].equals("reply")) require(referenced.equals(history.get(history.size()-1)), "직전 태클 참조 아님");
            }
        }
    }

    public void validateResponse(String stage, Map<String,Object> response, Object expectedSpeechId,
                                 Set<String> allowedEvidence) {
        require(stage != null && Set.of("analyze","prepare","open","challenge","reply","compare").contains(stage), "단계 오류");
        schema.validate("wire-" + stage + "-response", response);
        if (Set.of("open","challenge","reply").contains(stage)) {
            require(equal(expectedSpeechId,response.get("responds_to")), "발언 ID 불일치");
            validateSpeechText(stage, (String) response.get("text"));
            checkEvidence(response, allowedEvidence);
        } else if (stage.equals("compare")) {
            checkEvidence(response, allowedEvidence);
        } else {
            var payload = object(response.get("payload"));
            if (!"BLOCKED".equals(response.get("type"))) checkEvidence(payload, allowedEvidence);
            if ("QUESTION".equals(response.get("type"))) {
                List<?> choices = (List<?>) payload.get("choices");
                List<Object> seen = new ArrayList<>();
                for (Object entry : choices) {
                    Object value = object(entry).get("value");
                    require(seen.stream().noneMatch(v -> equal(v,value)), "중복 질문 선택값");
                    seen.add(value);
                }
                require(seen.stream().filter(Objects::nonNull).count() >= 2, "실행 가능한 선택 두 개 필요");
                if (stage.equals("analyze")) require(!"local_preference".equals(payload.get("scope")), "공통 분석 개인 질문 금지");
            }
            if ("PLAN".equals(response.get("type"))) {
                for (Object item : (List<?>) payload.get("items")) checkEvidence(object(item),allowedEvidence);
            }
        }
    }
    static void validateSpeechText(String stage, String text) {
        require(text != null && !text.isBlank(), "빈 발언");
        int length = text.codePointCount(0,text.length());
        if ("open".equalsIgnoreCase(stage)) {
            require(length <= 90, "첫 발언 길이 오류");
        } else {
            String[] lines = text.split("\\n", -1);
            require(length >= 60 && length <= 120 && lines.length >= 3 && lines.length <= 4
                    && Arrays.stream(lines).noneMatch(String::isBlank) && !text.contains("\r"), "발언 길이 또는 줄 수 오류");
        }
    }
    private static void checkEvidence(Map<String,Object> value, Set<String> allowed) {
        require(allowed.containsAll((List<?>) value.get("evidence_ids")), "허용되지 않은 근거");
    }
    private static boolean equal(Object a,Object b) {
        if (a instanceof Number x && b instanceof Number y) return new BigDecimal(x.toString()).compareTo(new BigDecimal(y.toString())) == 0;
        return Objects.equals(a,b);
    }
    @SuppressWarnings("unchecked")
    private static Map<String,Object> object(Object v) { return (Map<String,Object>) v; }
    private static void require(boolean condition,String reason) {
        if (!condition) throw new BusinessException(ErrorCode.INVALID_INPUT,reason);
    }
}
