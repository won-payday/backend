package com.won.payday.ai.contract;

import com.won.payday.global.domain.WonAmount;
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

    /** 요청 구조, 공개 회의 투영 및 분석 버전 검증. 원천 소유권과 금융 검산은 별도다. */
    public void validateRequest(String key, Map<String,Object> request, String runId, long dataVersion) {
        require(key != null && key.matches("(common|pudding|wibee|dooji)\\.(analyze|prepare|open|challenge|reply|compare)"), "등록 키 오류");
        String[] parts = key.split("\\.");
        boolean meeting = Set.of("open","challenge","reply").contains(parts[1]);
        schema.validate(meeting ? "wire-meeting-request" : "wire-" + parts[1] + "-request", request);
        require(parts[0].equals(request.get("role")) && parts[1].equals(request.get("stage")), "등록 키 불일치");
        require(Objects.equals(runId,request.get("run_id")) && equal(dataVersion,request.get("data_version")), "분석 버전 불일치");
        var payload = object(request.get("payload"));
        rejectMaturityPayoutFields(payload);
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
            if ("analyze".equals(parts[1])) {
                if (payload.get("server_fact_pack") != null) validateOptionRanges(object(payload.get("server_fact_pack")));
                validateAnalysisPolicies(payload);
            }
            if ("prepare".equals(parts[1])) {
                var factPack = object(payload.get("fact_pack"));
                checkVersion(object(factPack.get("context")),runId,dataVersion);
                validateOptionRanges(factPack);
            }
            if (parts[1].equals("prepare") && payload.get("local_context") != null) {
                var local = object(payload.get("local_context"));
                checkVersion(object(local.get("context")),runId,dataVersion);
                require(parts[0].equals(local.get("owner_agent")), "개인 조건 소유자 불일치");
                for (Object c : (List<?>) local.get("constraints")) require(parts[0].equals(object(c).get("owner_agent")), "개인 조건 소유자 불일치");
                validateOptionRanges(local);
            }
        }
        if (meeting) validateMeetingRequest(parts[0],parts[1],payload,dataVersion);
    }

    private static void rejectMaturityPayoutFields(Object value) {
        if (value instanceof Map<?,?> map) {
            require(!map.containsKey("maturity_payout_krw") && !map.containsKey("maturity_available_day")
                    && !map.containsKey("maturity_status"), "만기 지급 정보는 AI 입력 제외 대상");
            map.values().forEach(V5WireGuard::rejectMaturityPayoutFields);
        } else if (value instanceof List<?> list) {
            list.forEach(V5WireGuard::rejectMaturityPayoutFields);
        }
    }

    private void validateMeetingRequest(String speaker,String stage,Map<String,Object> payload,long dataVersion) {
        require(speaker.equals(payload.get("speaker")), "화자 불일치");
        Set<Object> cardRoles = new HashSet<>(), planIds = new HashSet<>();
        Set<Object> publicIds = new HashSet<>();
        for (Object raw : (List<?>)payload.get("public_evidence")) {
            require(publicIds.add(object(raw).get("evidence_id")), "공개 근거 중복");
        }
        for (Object raw : (List<?>) payload.get("public_cards")) {
            var card = object(raw);
            require(cardRoles.add(card.get("role")) && planIds.add(card.get("plan_ref")), "공개 카드 중복");
            require(equal(dataVersion,card.get("version")), "공개 카드 자료 버전 불일치");
            require(publicIds.containsAll((List<?>) card.get("public_evidence_ids")), "공개 카드 근거 불일치");
        }
        require(cardRoles.equals(Set.of("pudding","wibee","dooji")), "공개 카드 역할 누락");
        if(payload.containsKey("candidate_explanation_facts")) {
            require("open".equals(stage) && payload.get("candidate_explanation_facts")!=null,"후보 설명 요청 단계 오류");
            var explanation=object(payload.get("candidate_explanation_facts"));
            require(((List<?>)payload.get("public_cards")).stream().map(V5WireGuard::object)
                    .anyMatch(c->speaker.equals(c.get("role")) && Objects.equals(c.get("plan_ref"),explanation.get("plan_ref"))),
                    "후보 설명 요청 소유자 불일치");
            var factIds=new HashSet<>();
            for(Object raw:(List<?>)explanation.get("facts")) require(factIds.add(object(raw).get("fact_id")),"후보 설명 근거 중복");
        }
        var history = (List<?>)payload.get("public_history");
        long turn = number(payload.get("turn_no"));
        require(turn >= 1 && turn <= 15 && history.size() == turn - 1, "공개 이력 누락");
        Map<Object,Map<String,Object>> seen = new HashMap<>();
        Set<String> pairs = new HashSet<>();
        Set<Object> replied = new HashSet<>();
        List<String> seats = List.of("pudding","wibee","dooji");
        for (int i=0;i<history.size();i++) {
            var h = object(history.get(i));
            Object id = h.get("speech_id");
            int n = i + 1;
            require(id instanceof String && equal(n,h.get("turn_no")) && !seen.containsKey(id),
                    "발언 순서 또는 ID 오류");
            String role = (String)h.get("speaker");
            String actualStage = (String)h.get("stage");
            if (n <= 3) {
                require("open".equals(actualStage) && h.get("responds_to") == null
                        && seats.get(i).equals(role), "첫 소개 이력 오류");
            } else {
                validateOpinionReference(role,actualStage,h.get("responds_to"),seen,pairs,replied);
            }
            validateSpeechText(actualStage,(String)h.get("text"));
            require(publicIds.containsAll((List<?>)h.get("evidence_ids")), "공개 발언 근거 불일치");
            seen.put(id,h);
        }
        if (turn <= 3) {
            require("open".equals(stage) && seats.get((int)turn-1).equals(speaker), "첫 소개 화자 오류");
            return;
        }
        var referenced = object(payload.get("referenced_speech"));
        Object referenceId = referenced.get("speech_id");
        require(seen.containsKey(referenceId) && deepEqual(seen.get(referenceId),referenced),
                "서버 공개 발언 참조 불일치");
        require(Objects.equals(referenced.get("speaker"),payload.get("addressed_to")),
                "의견 대상 불일치");
        validateOpinionReference(speaker,stage,referenceId,seen,pairs,replied);
    }

    // 좌석이 아닌 고객 요청 조합을 검증한다. 실패 후 재개한 답변은 직전 턴이 아닐 수 있다.
    private static void validateOpinionReference(String speaker,String stage,Object ref,
            Map<Object,Map<String,Object>> seen,Set<String> pairs,Set<Object> replied) {
        var target = seen.get(ref);
        require(ref instanceof String && target != null && !speaker.equals(target.get("speaker")),
                "의견 참조 또는 자기 상대 오류");
        if ("challenge".equals(stage)) {
            require("open".equals(target.get("stage"))
                    && pairs.add(speaker+":"+target.get("speaker")), "동일 조합 반박 또는 첫 발표 참조 오류");
        } else {
            require("reply".equals(stage) && "challenge".equals(target.get("stage"))
                    && replied.add(ref), "재반박 단계 또는 중복 참조 오류");
            var opening = seen.get(target.get("responds_to"));
            require(opening != null && "open".equals(opening.get("stage"))
                    && speaker.equals(opening.get("speaker")), "재반박 안 주인 불일치");
        }
    }

    private static void validateAnalysisPolicies(Map<String,Object> payload) {
        var saving = object(payload.get("saving_investment"));
        var context = object(payload.get("context"));
        for (Object raw : (List<?>)saving.get("holdings")) {
            var holding = object(raw);
            if (holding.get("internal_score") != null) {
                require(Objects.equals(context.get("score_policy_version"),holding.get("classification_policy_version")),
                        "자산 분류표 버전 불일치");
            }
            if ("RATED".equals(holding.get("rating_status"))) require(holding.get("credit_rating") != null,"신용등급 누락");
            if ("OFFICIALLY_UNRATED".equals(holding.get("rating_status"))) require(holding.get("credit_rating") == null,"무등급·등급 모순");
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
                    require(value != null, "모름 선택지 대신 서버 건너뛰기 사용");
                    require(seen.stream().noneMatch(v -> equal(v,value)), "중복 질문 선택값");
                    seen.add(value);
                }
                require(seen.size() >= 2, "실행 가능한 선택 두 개 필요");
                if ("local_preference".equals(payload.get("scope")) || seen.stream().allMatch(Number.class::isInstance)) {
                    require(seen.size() == 2, "개인 선호 및 금액 선택지는 정확히 두 개 필요");
                }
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

    /** 서버 권위 사실을 비교하고, 모델 설명이 아니라 서버 원본의 독립 복사본을 반환한다. */
    public Map<String,Object> validateFactPack(Map<String,Object> response, Map<String,Object> serverFacts, Set<String> allowedEvidence) {
        validateResponse("analyze",response,null,allowedEvidence);
        require("FACT_PACK".equals(response.get("type")) && serverFacts != null, "서버 공통 자료 미확정");
        schema.validate("wire-fact-pack",serverFacts);
        checkEvidenceTree(serverFacts,allowedEvidence);
        validateOptionRanges(serverFacts);
        V5FactPackComparison.requireSameFacts(serverFacts,object(response.get("payload")));
        return schema.readObject(schema.writeJson(serverFacts));
    }

    /**
     * ANALYZE 완료 확인은 현재 서버 요청 ID에만 유효하다.
     * 금융 자료나 승인 권한을 모델 응답으로부터 생성하지 않고, 기존 FACT_PACK 검증을
     * 서버 원본 자체에 적용하여 스키마·근거·옵션 범위·중복 ID 검증과 독립 복사를 유지한다.
     */
    public Map<String,Object> validateFactPackAck(Map<String,Object> response, String requestId,
                                                  Map<String,Object> serverFacts, Set<String> allowedEvidence) {
        validateResponse("analyze",response,null,allowedEvidence);
        require("FACT_PACK_ACK".equals(response.get("type")) && requestId != null && !requestId.isBlank()
                && requestId.equals(object(response.get("payload")).get("request_id")), "공통 완료 확인 요청 불일치");
        require(serverFacts != null,"서버 공통 자료 미확정");
        return validateFactPack(Map.of("type","FACT_PACK","payload",serverFacts),serverFacts,allowedEvidence);
    }

    /** 공통·개인 옵션의 교차 필드 규칙. 두 계약 가드에서 동일하게 적용한다. */
    static void validateOptionRanges(Map<String,Object> facts) {
        for (Object raw : (List<?>)facts.get("options")) {
            var option = object(raw);
            if (option.get("amount_range") == null) continue; // 선택 금지(미확인/불가)
            var range = object(option.get("amount_range"));
            long min = number(range.get("min_krw")), max = number(range.get("max_krw")), step = number(range.get("step_krw"));
            require(min > 0 && max >= min && step > 0,"배분 범위 오류");
            long reference = number(option.get("new_allocation_krw"));
            require(reference >= min && reference <= max && (reference-min)%step == 0,"기준 금액 범위 오류");
            if (Set.of("LIVING_RESERVE","REQUIRED_PAYMENT").contains(option.get("purpose"))) require(min == max,"필수 배정액 변경 금지");
            require(Set.of("VALID","CONDITIONAL").contains(option.get("validation_status")),"미검증 옵션 범위 금지");
        }
    }

    /** 계산 대상은 서버가 현재 고객·버전·근거·연산에 대해 허용한 참조 집합이다. */
    public void validateCalculation(String stage, Map<String,Object> response, Set<String> evidence,
                                    Map<String,Set<String>> targetsByOperation, Set<String> scenarioIds,
                                    long comparisonEndDay, long maxExecutionDay, Set<String> accountRefs) {
        require(stage != null && Set.of("analyze","prepare").contains(stage), "계산 요청 단계 오류");
        validateResponse(stage,response,null,evidence);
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

    /** 서버가 약정/계좌/일정별로 산정한 허용 범위. 특정 선택 금액의 검산 결과는 아니다. */
    public record AllowedOptionRange(String optionId,String alternativeGroup,String category,String accountRef,
                                     String targetRef,String obligationRef,long minKrw,long maxKrw,long stepKrw,
                                     Long executionDay,Set<String> evidenceIds) {
        public AllowedOptionRange {
            require(optionId != null && category != null && accountRef != null
                    && minKrw > 0 && maxKrw >= minKrw && maxKrw <= WonAmount.MAX_KRW
                    && stepKrw > 0, "서버 배분 범위 오류");
            require(evidenceIds != null && !evidenceIds.isEmpty(),"서버 옵션 근거 누락");
            if (Set.of("LIVING_RESERVE","REQUIRED_PAYMENT").contains(category)) {
                require(minKrw == maxKrw,"필수 배정액 변경 금지");
            }
            evidenceIds = Set.copyOf(evidenceIds);
        }
    }
    public record PlanMatch(String optionId,String category,String accountRef,String targetRef,
                            String obligationRef,long amountKrw,Long executionDay) {}

    /**
     * 모델 PLAN 자체의 거절 사유. 원문, 계좌·금액·근거 ID를 보존하지 않는다.
     * 다른 호출자의 기존 INVALID_INPUT 계약은 유지하고 PREPARE 작업만 이를 별도로 교정한다.
     */
    public static final class PlanRejected extends BusinessException {
        public enum Reason {
            CATEGORY, ACCOUNT, AMOUNT_OR_STEP, EXECUTION_DAY, EVIDENCE, AMBIGUOUS,
            BUDGET, DUPLICATE_OPTION, EXCLUSIVE_OPTIONS, REQUIRED_MISSING
        }
        private final Reason reason;
        public PlanRejected(Reason reason, String safeMessage) {
            super(ErrorCode.INVALID_INPUT, safeMessage);
            this.reason = Objects.requireNonNull(reason);
        }
        public Reason reason() { return reason; }
    }

    private static void requirePlan(boolean condition, PlanRejected.Reason reason, String message) {
        if (!condition) throw new PlanRejected(reason, message);
    }

    /** 범위와 원금의 사전 검증. 반환된 매칭은 VALID/승인/고정안이 아니다. */
    public List<PlanMatch> matchPlan(Map<String,Object> response, long allocationBudget,
                                     List<AllowedOptionRange> options, Set<String> allowedEvidence) {
        validateResponse("prepare",response,null,allowedEvidence);
        require("PLAN".equals(response.get("type")) && allocationBudget > 0, "배분 원금 오류");
        require(!options.isEmpty(), "서버 배분 범위 없음");
        Set<String> knownOptions = new HashSet<>();
        for (AllowedOptionRange o : options) {
            require(knownOptions.add(o.optionId()),"서버 옵션 ID 중복");
            require(allowedEvidence.containsAll(o.evidenceIds()),"서버 옵션 근거 범위 오류");
        }
        var payload = object(response.get("payload"));
        Set<String> selected = new HashSet<>(), alternatives = new HashSet<>();
        List<PlanMatch> matched = new ArrayList<>();
        long remaining = allocationBudget;
        for (Object raw : (List<?>) payload.get("items")) {
            var item = object(raw);
            long amount = number(item.get("amount_krw"));
            requirePlan(amount > 0 && amount <= remaining, PlanRejected.Reason.BUDGET, "신규 원금 초과 또는 0원 항목");
            remaining -= amount;
            List<?> evidenceIds = (List<?>) item.get("evidence_ids");
            // 동일한 매칭 조건을 단계별로 적용해 안전한 실패 분류만 제공한다.
            final String mismatch = "허용 범위의 옵션이 없거나 모호함";
            var matches = options.stream().filter(o -> Objects.equals(o.category(),item.get("category"))).toList();
            requirePlan(!matches.isEmpty(), PlanRejected.Reason.CATEGORY, mismatch);
            matches = matches.stream().filter(o -> Objects.equals(o.accountRef(),item.get("account_ref"))).toList();
            requirePlan(!matches.isEmpty(), PlanRejected.Reason.ACCOUNT, mismatch);
            matches = matches.stream().filter(o -> amount >= o.minKrw() && amount <= o.maxKrw()
                    && (amount-o.minKrw())%o.stepKrw() == 0).toList();
            requirePlan(!matches.isEmpty(), PlanRejected.Reason.AMOUNT_OR_STEP, mismatch);
            matches = matches.stream().filter(o -> equal(o.executionDay(),item.get("execution_day"))).toList();
            requirePlan(!matches.isEmpty(), PlanRejected.Reason.EXECUTION_DAY, mismatch);
            matches = matches.stream().filter(o -> o.evidenceIds().containsAll(evidenceIds)).toList();
            requirePlan(!matches.isEmpty(), PlanRejected.Reason.EVIDENCE, mismatch);
            requirePlan(matches.size() == 1, PlanRejected.Reason.AMBIGUOUS, mismatch);
            var option = matches.get(0);
            requirePlan(selected.add(option.optionId()), PlanRejected.Reason.DUPLICATE_OPTION, "동일 옵션 중복 사용");
            if (option.alternativeGroup() != null) requirePlan(alternatives.add(option.alternativeGroup()), PlanRejected.Reason.EXCLUSIVE_OPTIONS, "상호 배타 옵션 중복");
            matched.add(new PlanMatch(option.optionId(),option.category(),option.accountRef(),option.targetRef(),
                    option.obligationRef(),amount,option.executionDay()));
        }
        requirePlan(remaining == 0, PlanRejected.Reason.BUDGET, "배분 원금 미충족");
        // 고정 생활비 및 필수 납부 전체의 충족 여부는 의무 목록/기존 재원을 사용한 전체 검산에서 확인.
        return List.copyOf(matched);
    }

    /**
     * 서버가 해당 선택 금액으로 다시 계산한 전체 후보만 고정할 수 있다.
     * validatedCandidate는 LLM 결과가 아닌 서버 금융 계산·잔액·의무·한도 검산기의 결과여야 한다.
     */
    public void validateRecalculatedPlan(List<PlanMatch> matched,Map<String,Object> validatedCandidate,
                                         String runId,long dataVersion,String role) {
        schema.validate("internal/validated-candidate",validatedCandidate);
        require("VALID".equals(validatedCandidate.get("validation_status"))
                && !((List<?>)validatedCandidate.get("calculation_refs")).isEmpty(),"전체 금융 검산 미완료");
        var candidate = object(validatedCandidate.get("candidate"));
        checkVersion(object(candidate.get("context")),runId,dataVersion);
        require(role != null && role.equals(candidate.get("agent_type")),"후보 역할 불일치");
        Map<String,PlanMatch> expected = new HashMap<>();
        for (PlanMatch match : matched) require(expected.putIfAbsent(match.optionId(),match)==null,"매칭 옵션 중복");
        long remaining = number(candidate.get("total_new_allocation_krw"));
        for (Object raw : (List<?>)candidate.get("items")) {
            var item = object(raw);
            long amount = number(item.get("new_allocation_krw"));
            if (amount == 0) {
                require("REQUIRED_PAYMENT".equals(item.get("purpose"))
                        && !((List<?>)item.get("existing_funding")).isEmpty(),"0원 신규 항목은 기존 재원 의무만 허용");
                continue;
            }
            PlanMatch match = expected.remove(item.get("option_id"));
            require(match != null && amount == match.amountKrw()
                    && Objects.equals(item.get("purpose"),match.category())
                    && Objects.equals(item.get("account_ref"),match.accountRef())
                    && Objects.equals(item.get("target_ref"),match.targetRef())
                    && Objects.equals(item.get("obligation_ref"),match.obligationRef())
                    && equal(item.get("execution_day"),match.executionDay()),"재계산 결과와 제안 항목 불일치");
            require(amount <= remaining,"재계산 원금 초과");
            remaining -= amount;
        }
        require(expected.isEmpty() && remaining == 0,"재계산 원금 또는 항목 누락");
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
        validateAnswerValue(savedQuestion, answer, Set.of());
    }

    /** 직접 금액 허용 집합은 같은 스냅샷에서 서버가 완전한 배분안을 검산한 결과만 사용한다. */
    public void validateAnswerValue(Map<String,Object> savedQuestion, Map<String,Object> answer,
                                    Set<Long> verifiedDirectAmounts) {
        schema.validate("wire-question",savedQuestion);
        schema.validate("wire-answer",answer);
        require(Objects.equals(savedQuestion.get("question_id"),answer.get("question_id")), "질문 ID 불일치");
        Object value = answer.get("answer");
        require(value == null || ((List<?>)savedQuestion.get("choices")).stream()
                .map(V5WireGuard::object).anyMatch(c -> equal(c.get("value"),value))
                || value instanceof Number && verifiedDirectAmounts.contains(number(value)), "허용되지 않은 선택값");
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
            require(length <= 120, "의견 길이 오류");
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
