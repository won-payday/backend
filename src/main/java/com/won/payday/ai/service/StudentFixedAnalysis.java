package com.won.payday.ai.service;

import static com.won.payday.ai.service.V5ReservationProjection.row;

import com.won.payday.ai.contract.V5WireGuard.AllowedOptionRange;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.UUID;

/**
 * 학생 체험용 결정론적 제안. 금융 정답/계좌/날짜를 상수로 복제하지 않는다.
 * 기존 AnalysisWorkflow의 실제 검산, 효과 연결, 공개 카드, 작업권 및 저장을 그대로 사용한다.
 * 실모델, 공급자 등록표 및 모델 예산과 별개이며 허용되지 않은 단계는 중단한다.
 */
final class StudentFixedAnalysis {
    private StudentFixedAnalysis() {}

    static V5ModelGateway.WireResult respond(AnalysisWorkflow.Prepared input, V5RequestAssembler.Request request) {
        if (!input.scope().runId().toString().equals(request.runId())
                || input.scope().dataVersion() != request.dataVersion())
            throw new BusinessException(ErrorCode.STALE_VERSION);
        String[] key = request.key().split("\\.");
        if (key.length != 2) throw denied();
        String role = key[0], stage = key[1];
        Map<String,Object> response;
        if ("common.analyze".equals(request.key())) {
            response = row("type","FACT_PACK","payload",request.payload().get("server_fact_pack"));
        } else if (AnalysisWorkflow.SEATS.contains(role) && "prepare".equals(stage)) {
            response = plan(input, role);
        } else if (AnalysisWorkflow.SEATS.contains(role) && "open".equals(stage)) {
            // 공개 첫 발표는 기존 서버의 검산된 카드 기반 문장으로 확정된다.
            response = row("text",switch(role) {
                case "pudding" -> "필수 생활비와 안전한 여유 자금을 먼저 확보해요.";
                case "wibee" -> "약정된 상환액을 먼저 확보하고 남는 원금을 비교해요.";
                case "dooji" -> "검산된 선택 범위 안에서 저축과 투자 가능성을 비교해요.";
                default -> throw denied();
            },"responds_to",null,"evidence_ids",List.of());
        } else {
            // 선택형 의견·수정은 기존 검산 서버 경로만 사용한다. 실모델로 우회하지 않는다.
            throw denied();
        }
        return new V5ModelGateway.WireResult(UUID.randomUUID().toString(),role,stage,response);
    }

    private static Map<String,Object> plan(AnalysisWorkflow.Prepared input, String role) {
        var items = new ArrayList<Map<String,Object>>();
        long remaining = input.budget();
        for (var rule : input.rules()) {
            if (!rule.required() || rule.limits() == null) continue;
            var limit = rule.limits();
            if (limit.minKrw() != limit.maxKrw() || limit.minKrw() > remaining)
                throw new IllegalStateException("학생 필수 배정 범위 오류");
            items.add(item(limit,limit.minKrw()));
            remaining = Math.subtractExact(remaining,limit.minKrw());
        }
        // 역할별 고정 전략. 정확히 검산된 당일 선택 옵션 한 개만 사용한다.
        // P01의 추가 상환 조건이 미확인이라면 위비도 현금을 남긴다.
        String category = switch (role) {
            case "pudding" -> "SAVING_DEPOSIT";
            case "wibee" -> "EXTRA_REPAYMENT";
            case "dooji" -> "SECURITIES_DEPOSIT";
            default -> throw denied();
        };
        final long available = remaining;
        var optional = input.rules().stream().filter(r -> !r.required() && r.limits()!=null
                && category.equals(r.limits().category()) && Objects.equals(r.limits().executionDay(),0L)
                && r.limits().minKrw()==r.limits().maxKrw()
                && r.limits().maxKrw()<=available
                && (!"SECURITIES_DEPOSIT".equals(category) || r.option().get("obligation_ref")==null))
                .findFirst().orElse(null);
        if (optional != null) {
            var limit = optional.limits();
            items.add(item(limit,limit.maxKrw()));
            remaining = Math.subtractExact(remaining,limit.maxKrw());
        }
        if (remaining > 0) {
            var holds = input.rules().stream().filter(r -> !r.required() && r.limits()!=null
                    && "EXTRA_CASH_RESERVE".equals(r.limits().category())).toList();
            if (holds.size()!=1) throw new IllegalStateException("학생 추가 현금 옵션 미확인");
            var hold=holds.getFirst().limits();
            if (remaining < hold.minKrw() || remaining > hold.maxKrw()
                    || (remaining-hold.minKrw())%hold.stepKrw()!=0)
                throw new IllegalStateException("학생 추가 현금 범위 오류");
            items.add(item(hold,remaining));
        }
        var evidence=new TreeSet<String>();
        items.forEach(i -> evidence.addAll(AnalysisCandidateVerifier.strings(i.get("evidence_ids"))));
        return row("type","PLAN","payload",row("items",items,"premises",List.of(),
                "benefit","검산된 필수 배정과 선택 원금을 지켜요.",
                "tradeoff","직접 실행 전에 최신 조건을 다시 확인해요.","evidence_ids",List.copyOf(evidence)));
    }

    private static Map<String,Object> item(AllowedOptionRange limit,long amount) {
        return row("category",limit.category(),"amount_krw",amount,"account_ref",limit.accountRef(),
                "execution_day",limit.executionDay(),"evidence_ids",limit.evidenceIds().stream().sorted().toList());
    }

    private static BusinessException denied() {
        return new BusinessException(ErrorCode.AI_ACCESS_DENIED);
    }
}
