package com.won.payday.ai.service;

import com.won.payday.ai.contract.V5WireGuard;
import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import java.util.ArrayList;
import java.util.List;
import java.util.HashSet;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import static com.won.payday.ai.service.V5RequestAssembler.require;
import static com.won.payday.ai.service.V5RequestAssembler.object;
import static com.won.payday.ai.service.V5ReservationProjection.row;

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
                require(!seenSignature(response,signature(response),seenCalculationSignatures), "동일 계산 반복 요청");
                yield Action.CALCULATE;
            }
            case "BLOCKED" -> Action.BLOCKED;
            case "PLAN", "FACT_PACK" -> Action.ACCEPT_PROPOSAL;
            default -> throw new IllegalArgumentException("재개 대상 단계가 아닙니다.");
        };
    }
    /** #21의 CALC 전용 재개 경로. 실제 호출/저장과 재시도 한도 설정은 오케스트레이터 책임이다. */
    public enum CalculationAction { RESUME, BLOCKED }
    public record CalculationStep(CalculationAction action, Map<String,Object> calculation,
                                  List<Map<String,Object>> calculations, Set<String> seenSignatures,
                                  int remainingCorrections) {
        @Override public String toString() { return "CalculationStep[redacted]"; }
    }

    /**
     * CALC는 decide보다 이 경로에서 먼저 처리한다.
     * 서버 상태 오류는 삼키지 않고, 모델의 검증 실패만 안전한 REJECTED로 반환한다.
     * remainingCorrections는 역할/단계/run/version에 대해 서버가 관리하는 남은 교정 재호출 횟수다.
     */
    public CalculationStep handleCalculation(V5RequestAssembler.Request request,V5ModelGateway.WireResult result,
            Map<String,Object> context,CalcScope calcScope,List<Map<String,Object>> previous,
            Set<String> seenSignatures,int remainingCorrections,Supplier<Map<String,Object>> calculator) {
        require(request!=null && result!=null && calcScope!=null && previous!=null && seenSignatures!=null
                && calculator!=null && remainingCorrections>=0,"서버 계산 재개 상태 누락");
        require(request.key().equals(result.role()+"."+result.stage())
                && Set.of("analyze","prepare").contains(result.stage())
                && result.response()!=null && "CALC".equals(result.response().get("type")),"서버 호출 단계 불일치");
        requireServerRequestId(result.requestId());
        validateServerSchema(schema,"internal/context",context);
        require(request.runId().equals(context.get("run_id"))
                && new java.math.BigDecimal(context.get("data_version").toString())
                    .compareTo(java.math.BigDecimal.valueOf(request.dataVersion()))==0,"서버 계산 문맥 불일치");
        require(request.payload()!=null && request.payload().get("context") instanceof Map<?,?> sentContext
                && schema.readObject(schema.writeJson(context)).equals(schema.readObject(schema.writeJson(sentContext))),
                "서버 요청과 계산 문맥 불일치");
        require(calcScope.targets()!=null && calcScope.scenarios()!=null && calcScope.accounts()!=null
                && calcScope.targets().values().stream().allMatch(Objects::nonNull),"서버 계산 허용 범위 누락");

        Map<String,Object> calculated=null;
        String signature=null;
        boolean repeated=false;
        try {
            guard.validateCalculation(result.stage(),result.response(),request.evidenceIds(),calcScope.targets(),
                    calcScope.scenarios(),calcScope.comparisonEndDay(),calcScope.maxExecutionDay(),calcScope.accounts());
            signature=signature(result.response());
            repeated=seenSignature(result.response(),signature,seenSignatures);
            if (repeated)
                calculated=rejectedCalculation(schema,context,result.requestId(),"CALC_REPEATED","이미 요청한 계산입니다. 같은 계산을 반복할 수 없습니다.");
        } catch (BusinessException e) {
            // V5WireGuard의 모델 응답 검증 실패만 변환한다. 서버 계산기의 예외는 이 블록 밖에서 발생한다.
            if (e.getErrorCode()!=ErrorCode.INVALID_INPUT) throw e;
            calculated=rejectedCalculation(schema,context,result.requestId(),"CALC_INPUT_INVALID","허용된 연산·대상·금액·날짜·근거를 확인해 주세요.");
        }
        if (calculated==null) calculated=calculator.get();
        validateServerSchema(schema,"internal/calculation-result",calculated);
        var calculatedContext=object(calculated.get("context"));
        require(schema.readObject(schema.writeJson(context)).equals(schema.readObject(schema.writeJson(calculatedContext))),
                "계산 결과 서버 문맥 불일치");
        var next=appendCalculation(request,result,previous,calculated);
        var signatures=new HashSet<>(seenSignatures);
        if (signature!=null) signatures.add(signature);
        boolean rejected="REJECTED".equals(calculated.get("status"));
        boolean blocked=repeated || rejected && remainingCorrections==0;
        return new CalculationStep(blocked?CalculationAction.BLOCKED:CalculationAction.RESUME,
                next.getLast(),next,Set.copyOf(signatures),rejected && !blocked?remainingCorrections-1:remainingCorrections);
    }

    /** 거절 원인만 전송한다. 모델 원문이나 검증되지 않은 참조, 금액, 옵션을 반사하지 않는다. */
    static Map<String,Object> rejectedCalculation(V5JsonSchemaValidator schema,Map<String,Object> context,
                                                   String requestId,String code,String message) {
        requireServerRequestId(requestId);
        var calculated=row("request_id",requestId,"calculation_id","calc-"+UUID.randomUUID(),"context",context,
                "status","REJECTED","amount_krw",null,"effects",List.of(),"option",null,"forecast",null,
                "asset_score",null,"blockers",List.of(row("code",code,"message",message,"evidence_refs",List.of())),
                "evidence_refs",List.of());
        validateServerSchema(schema,"internal/calculation-result",calculated);
        return calculated;
    }

    static void requireServerRequestId(String requestId) {
        require(requestId!=null && requestId.matches("[A-Za-z0-9][A-Za-z0-9_.:-]{0,127}"),"서버 계산 요청 ID 오류");
    }

    static void validateServerSchema(V5JsonSchemaValidator schema,String name,Map<String,Object> value) {
        try {
            schema.validate(name,value);
        } catch (BusinessException e) {
            if (e.getErrorCode()!=ErrorCode.INVALID_INPUT) throw e;
            throw new IllegalStateException("서버 AI 계산 계약 검증 실패");
        }
    }

    /** 프로세스/키 순서가 달라도 동일한 계산을 식별한다. 근거 ID 순서에 의존하지 않는다. */
    public String signature(Map<String, Object> response) {
        var p = object(response.get("payload"));
        var signed = new TreeMap<String, Object>();
        signed.put("operation", p.get("operation"));
        signed.put("inputs", canonical(p.get("inputs")));
        return com.won.payday.member.service.SetupReceipts.hash(signed);
    }

    private boolean seenSignature(Map<String,Object> response,String signature,Set<String> seen) {
        if (seen.contains(signature)) return true;
        if (seen.isEmpty()) return false;
        // #105의 기존 Map.of 두 키 순서 중 반대 순서로 저장된 TTL 체크포인트도 인식한다.
        // 새 서명은 정렬된 형식만 생성·저장하며 구버전 지문을 새로 저장하지 않는다.
        var p = object(response.get("payload"));
        var legacy = new java.util.LinkedHashMap<String,Object>();
        legacy.put("operation",p.get("operation"));
        legacy.put("inputs",canonical(p.get("inputs")));
        return seen.contains(com.won.payday.member.service.SetupReceipts.hash(legacy));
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
        validateServerSchema(schema,"internal/calculation-result",calculated);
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
