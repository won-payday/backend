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
            response = opening(role, request.payload());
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

    /**
     * #150 OPEN 계약: 서버가 만든 자기 후보 근거 카탈로그의 문구만 인용해 설명과 첫 발표를 고정한다.
     * 새 금액·비율을 만들지 않으며, 검증은 실모델 응답과 같은 AnalysisCandidateExplanation/OPEN 검사기를 거친다.
     */
    static V5ModelGateway.WireResult openingFallback(V5RequestAssembler.Request request) {
        String[] key=request.key().split("\\.");
        if(key.length!=2 || !AnalysisWorkflow.SEATS.contains(key[0]) || !"open".equals(key[1])) throw denied();
        return new V5ModelGateway.WireResult(UUID.randomUUID().toString(),key[0],key[1],opening(key[0],request.payload()));
    }

    private static Map<String,Object> opening(String role, Map<String,Object> payload) {
        if (!(payload.get("candidate_explanation_facts") instanceof Map<?,?> raw)) throw denied();
        var catalog = V5RequestAssembler.object(raw);
        var facts = AnalysisCandidateVerifier.rows(catalog.get("facts"));
        var advantages = facts.stream().filter(f -> "advantages".equals(f.get("kind"))).limit(2)
                .map(f -> claim(f, "특히 ", "을 확인했어요.")).toList();
        var drawbacks = facts.stream().filter(f -> "drawbacks".equals(f.get("kind"))).limit(2)
                .map(f -> claim(f, "다만 ", "도 함께 확인해야 해요.")).toList();
        String preferred = switch (role) {
            case "pudding" -> "저축";
            case "wibee" -> "상환";
            case "dooji" -> "증권";
            default -> throw denied();
        };
        var specific = facts.stream().filter(f -> !"f1".equals(f.get("fact_id"))
                && phrase(f).matches(".*[0-9][0-9,]*원.*")).toList();
        var reason = specific.stream().filter(f -> phrase(f).contains(preferred)).findFirst()
                .orElse(specific.isEmpty() ? null : specific.getFirst());
        if (reason == null) throw new IllegalStateException("학생 첫 발표 근거 미확인");
        String text = "이번엔 " + phrase(reason) + "에 집중했어요.";
        if (text.codePointCount(0, text.length()) > 90) text = "검산된 금액 범위 안에서 이번 안을 골랐어요.";
        var explanation = row("plan_ref", catalog.get("plan_ref"), "premises", List.of(),
                "advantages", advantages, "drawbacks", drawbacks,
                "final_reason", claim(reason, "이번엔 ", "에 집중했어요."));
        return row("text", text, "responds_to", null, "evidence_ids", List.of(), "candidate_explanation", explanation);
    }

    private static String phrase(Map<String,Object> fact) {
        return AnalysisCandidateVerifier.strings(fact.get("phrases")).getFirst();
    }

    private static Map<String,Object> claim(Map<String,Object> fact, String intro, String ending) {
        return row("fact_ids", List.of(fact.get("fact_id")), "text", intro + phrase(fact) + ending);
    }

    private static BusinessException denied() {
        return new BusinessException(ErrorCode.AI_ACCESS_DENIED);
    }
}
