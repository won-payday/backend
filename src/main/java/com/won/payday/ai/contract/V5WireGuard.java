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

    /** 원문 요청 봉투 및 공개 회의 투영 검증. 금융 payload 구조 및 공개 회의 투영 검증. 원천 소유권과 금융 검산은 별도다. */
    public void validateRequest(String key, Map<String,Object> request, String runId, long dataVersion) {
        require(key != null && key.matches("(common|pudding|wibee|dooji)\\.(analyze|prepare|open|challenge|reply|compare)"), "등록 키 오류");
        String[] parts = key.split("\\.");
        boolean meeting = Set.of("open","challenge","reply").contains(parts[1]);
        schema.validate(meeting ? "wire-meeting-request" : "wire-" + parts[1] + "-request", request);
        require(parts[0].equals(request.get("role")) && parts[1].equals(request.get("stage")), "등록 키 불일치");
        require(Objects.equals(runId,request.get("run_id")) && equal(dataVersion,request.get("data_version")), "분석 버전 불일치");
        var payload = object(request.get("payload"));
        if (!meeting) {
            if (parts[1].equals("compare")) {
                checkVersion(object(object(payload.get("selected_original")).get("context")),runId,dataVersion);
                checkVersion(object(object(payload.get("edited")).get("context")),runId,dataVersion);
            } else {
                checkVersion(object(payload.get("context")),runId,dataVersion);
            }
            for (Object result : (List<?>) payload.get("calculation_results")) {
                checkVersion(object(object(result).get("context")),runId,dataVersion);
            }
            if (parts[1].equals("prepare") && payload.get("local_context") != null) {
                var local = object(payload.get("local_context"));
                checkVersion(object(local.get("context")),runId,dataVersion);
                require(parts[0].equals(local.get("owner_agent")), "개인 조건 소유자 불일치");
                for (Object c : (List<?>) local.get("constraints")) require(parts[0].equals(object(c).get("owner_agent")), "개인 조건 소유자 불일치");
            }
        }
        if (meeting) {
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
            checkEvidenceTree(response, allowedEvidence);
        } else {
            var payload = object(response.get("payload"));
            if (!"BLOCKED".equals(response.get("type"))) checkEvidenceTree(payload, allowedEvidence);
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
            if ("CALC".equals(response.get("type"))) {
                var inputs = object(payload.get("inputs"));
                if (inputs.containsKey("comparison_end_day")) require(number(inputs.get("comparison_end_day")) >= number(inputs.get("execution_day")), "비교 종료일 오류");
            }
        }
    }
    /** expectedPayload는 브라우저/모델 값이 아닌 서버가 조립한 불변 세션 투영이어야 한다. */
    public void validateRequestAgainstSession(String key, Map<String,Object> request, String runId, long dataVersion,
                                               Map<String,Object> expectedPayload) {
        validateRequest(key,request,runId,dataVersion);
        require(deepEqual(expectedPayload,request.get("payload")), "서버 투영과 요청 불일치");
    }

    /** 실제 데이터/계산 결과로 구성한 공통 사실만 다음 단계로 전달한다. */
    public void validateFactPack(Map<String,Object> response, Map<String,Object> serverFacts, Set<String> allowedEvidence) {
        validateResponse("analyze",response,null,allowedEvidence);
        require("FACT_PACK".equals(response.get("type")), "공통 사실 응답 아님");
        require(deepEqual(serverFacts,response.get("payload")), "서버 검증 사실 불일치");
    }

    /** 계산 대상은 서버가 현재 고객·버전·근거·연산에 대해 허용한 참조 집합이다. */
    public void validateCalculation(Map<String,Object> response, Set<String> evidence,
                                    Map<String,Set<String>> targetsByOperation, Set<String> scenarioIds,
                                    long comparisonEndDay, long maxExecutionDay, Set<String> accountRefs) {
        validateResponse("prepare",response,null,evidence);
        require("CALC".equals(response.get("type")), "계산 요청 아님");
        var payload = object(response.get("payload"));
        String operation = (String) payload.get("operation");
        var inputs = object(payload.get("inputs"));
        require(targetsByOperation.containsKey(operation), "허용되지 않은 계산");
        if (inputs.containsKey("target_ref")) {
            require(targetsByOperation.get(operation).contains(inputs.get("target_ref")), "계산 대상 불일치");
        }
        if (inputs.get("scenario_id") != null) require(scenarioIds.contains(inputs.get("scenario_id")), "시나리오 불일치");
        if (inputs.containsKey("execution_day")) require(number(inputs.get("execution_day")) <= maxExecutionDay, "실행일 범위 오류");
        if (inputs.containsKey("comparison_end_day")) require(number(inputs.get("comparison_end_day")) == comparisonEndDay, "비교 종료일 불일치");
        if ("ASSET_SCORE".equals(operation)) {
            for (Object raw : (List<?>) inputs.get("items")) {
                var item = object(raw);
                require(accountRefs.contains(item.get("account_ref")), "계좌 소유권 불일치");
                if (item.get("execution_day") != null) require(number(item.get("execution_day")) <= maxExecutionDay, "실행일 범위 오류");
            }
        }
        // 계산 서비스가 계약 종류, 금액, 잔액, 옵션 및 조건을 최종 검증한다.
    }

    /** 서버의 검산된 옵션에서 모델 초안을 유일하게 매칭한다. 모델은 ID를 발급할 수 없다. */
    public record VerifiedOption(String optionId, String category, String accountRef, long amountKrw,
                                 Long executionDay, Set<String> evidenceIds) {
        public VerifiedOption { evidenceIds = Set.copyOf(evidenceIds); }
    }

    public List<String> matchPlan(Map<String,Object> response, long allocationBudget,
                                  List<VerifiedOption> options, Set<String> allowedEvidence) {
        validateResponse("prepare",response,null,allowedEvidence);
        require("PLAN".equals(response.get("type")) && allocationBudget > 0, "배분 원금 오류");
        var payload = object(response.get("payload"));
        Set<String> selected = new LinkedHashSet<>();
        long remaining = allocationBudget;
        for (Object raw : (List<?>) payload.get("items")) {
            var item = object(raw);
            long amount = number(item.get("amount_krw"));
            require(amount > 0 && amount <= remaining, "신규 원금 초과 또는 0원 항목");
            remaining -= amount;
            List<?> evidenceIds = (List<?>) item.get("evidence_ids");
            var matches = options.stream().filter(o -> Objects.equals(o.category(),item.get("category"))
                    && Objects.equals(o.accountRef(),item.get("account_ref"))
                    && o.amountKrw() == amount && equal(o.executionDay(),item.get("execution_day"))
                    && o.evidenceIds().containsAll(evidenceIds)).toList();
            require(matches.size() == 1, "검산 옵션이 없거나 모호함");
            require(selected.add(matches.get(0).optionId()), "동일 옵션 중복 사용");
        }
        require(remaining == 0, "배분 원금 미충족");
        return List.copyOf(selected);
    }

    public void validateCompare(Map<String,Object> response, Set<String> evidence,
                                Set<String> changedItemRefs, Set<String> issueRefs) {
        validateResponse("compare",response,null,evidence);
        Set<Object> changes = new HashSet<>(), issues = new HashSet<>();
        for (Object raw : (List<?>) response.get("changes")) require(changes.add(object(raw).get("item_ref")), "변경 항목 중복");
        for (Object raw : (List<?>) response.get("execution_issues")) require(issues.add(object(raw).get("issue_ref")), "실행 문제 중복");
        require(changes.equals(changedItemRefs), "서버 변경 항목 누락 또는 위조");
        require(issues.equals(issueRefs), "서버 실행 문제 누락 또는 위조");
    }

    /** 서버가 확인한 질문과 답변 값의 일치 여부. 미확인은 null로 보존한다. */
    public void validateAnswerValue(Map<String,Object> savedQuestion, Map<String,Object> answer) {
        schema.validate("wire-question",savedQuestion);
        schema.validate("wire-answer",answer);
        require(Objects.equals(savedQuestion.get("question_id"),answer.get("question_id")), "질문 ID 불일치");
        Object value = answer.get("answer");
        require(((List<?>)savedQuestion.get("choices")).stream()
                .map(V5WireGuard::object).anyMatch(c -> equal(c.get("value"),value)), "허용되지 않은 선택값");
        List<Object> uniqueValues = new ArrayList<>();
        for (Object raw : (List<?>)savedQuestion.get("choices")) {
            Object v = object(raw).get("value");
            require(uniqueValues.stream().noneMatch(x -> equal(x,v)), "중복 질문 선택값");
            uniqueValues.add(v);
        }
    }

    /** 질문의 네 조건은 실제 서버 검산/이미 받은 답을 통해 확인하고, 조건별 판단을 호출자가 전달한다. */
    public void validateQuestionGate(Map<String,Object> response, String stage, Set<String> evidence,
                                     boolean onlyCustomerKnows, boolean alternativesVerified,
                                     boolean materialDifference, boolean notResolvableFromKnownFacts) {
        validateResponse(stage,response,null,evidence);
        require("QUESTION".equals(response.get("type")), "질문 응답 아님");
        require(onlyCustomerKnows && alternativesVerified && materialDifference && notResolvableFromKnownFacts, "질문 필요 조건 미충족");
    }

    private static void checkVersion(Map<String,Object> context, String runId,long version) {
        require(Objects.equals(runId,context.get("run_id")) && equal(version,context.get("data_version")), "내부 분석 버전 불일치");
    }
    private static long number(Object v) {
        try { return new BigDecimal(((Number)v).toString()).longValueExact(); }
        catch (ArithmeticException | NumberFormatException | ClassCastException | NullPointerException e) {
            throw new BusinessException(ErrorCode.INVALID_INPUT,"정수 범위 오류");
        }
    }
    private static void checkEvidenceTree(Object value, Set<String> allowed) {
        if (value instanceof Map<?,?> map) {
            if (map.containsKey("evidence_ids")) require(allowed.containsAll((List<?>) map.get("evidence_ids")), "허용되지 않은 근거");
            for (Object child : map.values()) checkEvidenceTree(child,allowed);
        } else if (value instanceof List<?> list) {
            for (Object child : list) checkEvidenceTree(child,allowed);
        }
    }
    private static boolean deepEqual(Object a,Object b) {
        if (a instanceof Map<?,?> x && b instanceof Map<?,?> y) {
            return x.keySet().equals(y.keySet()) && x.keySet().stream().allMatch(k -> deepEqual(x.get(k),y.get(k)));
        }
        if (a instanceof List<?> x && b instanceof List<?> y) {
            if (x.size() != y.size()) return false;
            for (int i=0;i<x.size();i++) if (!deepEqual(x.get(i),y.get(i))) return false;
            return true;
        }
        return equal(a,b);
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
