package com.won.payday.ai.service;

import com.won.payday.ai.contract.V5WireGuard;
import com.won.payday.ai.contract.V5JsonSchemaValidator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import static com.won.payday.ai.service.V5RequestAssembler.require;
import static com.won.payday.ai.service.V5RequestAssembler.object;

/** 재개 판단만 담당한다. 세션 저장, 고객 질문 정책 및 금융 계산은 호출자가 담당한다. */
@Component
@RequiredArgsConstructor
public class V5Continuation {
    private final V5WireGuard guard;
    private final V5JsonSchemaValidator schema;
    public enum Action { ACCEPT_PROPOSAL, WAIT_FOR_ANSWER, CALCULATE, BLOCKED }
    public record QuestionGate(boolean customerOnly, boolean alternativesVerified,
                               boolean materialDifference, boolean unresolved) {}
    public record CalcScope(Map<String, Set<String>> targets, Set<String> scenarios,
                            long comparisonEndDay, long maxExecutionDay, Set<String> accounts) {}
    public Action decide(V5RequestAssembler.Request request, V5ModelGateway.WireResult result,
                         Set<String> answeredQuestionIds, Set<String> seenCalculationSignatures,
                         QuestionGate questionGate, CalcScope calcScope) {
        String stage = request.key().substring(request.key().indexOf('.') + 1);
        require(request.key().equals(result.role()+"."+result.stage()), "호출 단계 불일치");
        var response = result.response();
        guard.validateResponse(stage, response, null, request.evidenceIds());
        return switch (String.valueOf(response.get("type"))) {
            case "QUESTION" -> {
                require(questionGate != null, "질문 검증 누락");
                guard.validateQuestionGate(response, stage, request.evidenceIds(), questionGate.customerOnly(),
                        questionGate.alternativesVerified(), questionGate.materialDifference(), questionGate.unresolved());
                require(!answeredQuestionIds.contains(object(response.get("payload")).get("question_id")), "이미 응답한 질문");
                yield Action.WAIT_FOR_ANSWER;
            }
            case "CALC" -> {
                require(calcScope != null, "계산 범위 누락");
                guard.validateCalculation(stage, response, request.evidenceIds(), calcScope.targets(), calcScope.scenarios(),
                        calcScope.comparisonEndDay(), calcScope.maxExecutionDay(), calcScope.accounts());
                require(!seenCalculationSignatures.contains(signature(response)), "동일 계산 반복 요청");
                yield Action.CALCULATE;
            }
            case "BLOCKED" -> Action.BLOCKED;
            case "PLAN", "FACT_PACK" -> Action.ACCEPT_PROPOSAL;
            default -> throw new IllegalArgumentException("재개 대상 단계가 아닙니다.");
        };
    }
    /** 키 순서가 달라도 동일한 계산을 식별한다. 근거 ID 순서에 의존하지 않는다. */
    public String signature(Map<String, Object> response) {
        var p = object(response.get("payload"));
        return schema.writeJson(Map.of("operation", p.get("operation"), "inputs", canonical(p.get("inputs"))));
    }
    private Object canonical(Object value) {
        if (value instanceof Map<?,?> map) {
            var sorted = new TreeMap<String, Object>();
            map.forEach((k, v) -> sorted.put((String)k, canonical(v)));
            return sorted;
        }
        if (value instanceof List<?> list) return list.stream().map(this::canonical).toList();
        if (value instanceof Number n) return new java.math.BigDecimal(n.toString()).stripTrailingZeros();
        return value;
    }
    /** 동일 버전의 검증된 계산 결과만 추가하고, 동일 프롬프트를 다시 조립할 수 있게 한다. */
    public List<Map<String, Object>> appendCalculation(V5RequestAssembler.Request request,
                 V5ModelGateway.WireResult result, List<Map<String, Object>> previous, Map<String, Object> calculated) {
        require(request.key().equals(result.role()+"."+result.stage())
                && "CALC".equals(result.response().get("type")), "계산 응답 아님");
        schema.validate("internal/calculation-result", calculated);
        require(result.requestId().equals(calculated.get("request_id")), "계산 요청 ID 불일치");
        var context = object(calculated.get("context"));
        require(request.runId().equals(context.get("run_id"))
                && new java.math.BigDecimal(context.get("data_version").toString())
                    .compareTo(java.math.BigDecimal.valueOf(request.dataVersion())) == 0, "계산 버전 불일치");
        V5RequestAssembler.verifyEvidence(calculated, request.evidenceIds());
        require(previous.stream().noneMatch(p -> Objects.equals(p.get("calculation_id"), calculated.get("calculation_id"))
                || Objects.equals(p.get("request_id"), calculated.get("request_id"))), "계산 결과 중복");
        var next = new ArrayList<>(previous);
        next.add(schema.readObject(schema.writeJson(calculated)));
        return List.copyOf(next);
    }
}
