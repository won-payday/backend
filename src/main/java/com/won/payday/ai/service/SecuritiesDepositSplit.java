package com.won.payday.ai.service;

import static com.won.payday.ai.service.AnalysisCandidateVerifier.amount;
import static com.won.payday.ai.service.AnalysisCandidateVerifier.isScheduledSecurities;
import static com.won.payday.ai.service.AnalysisCandidateVerifier.rows;
import static com.won.payday.ai.service.AnalysisCandidateVerifier.strings;
import static com.won.payday.ai.service.V5RequestAssembler.object;
import static com.won.payday.ai.service.V5ReservationProjection.row;

import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.ai.service.AnalysisCandidateVerifier.Rule;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * 당일 증권계좌 직접 입금의 일부만 입금하고 나머지를 추가 여유금으로 남기는 분할안을 지원한다.
 * 서버가 이미 검산한 원래 입금 범위(최소·최대·단위·실행일) 안에서만 새 정확한 금액의 검산 결과를 만든다.
 * 계좌 한도·선택 예산·근거·실행일 검사는 기존 admissibleOptional과 후보 검증기를 그대로 거친다.
 * 정기이체(KEEP)·약정·견적·날짜는 바꾸지 않으며, 매수나 수익을 계산하지 않는다.
 */
final class SecuritiesDepositSplit {
    private SecuritiesDepositSplit() {}

    record Recalculated(Rule rule, Map<String,Object> calculation) {}

    /** 직접 증권 입금 옵션의 원래 검산 결과. 정확히 하나가 아니면 null. */
    private static Map<String,Object> sourceCalculation(Rule source, List<Map<String,Object>> base) {
        var refs = strings(source.option().get("calculation_refs"));
        if (refs.size() != 1) return null;
        var matches = base.stream().filter(c -> refs.getFirst().equals(c.get("calculation_id"))
                && c.get("option") instanceof Map<?,?>).toList();
        return matches.size() == 1 ? matches.getFirst() : null;
    }

    private static boolean direct(Rule rule) {
        return !rule.required() && rule.limits() != null
                && "SECURITIES_DEPOSIT".equals(rule.limits().category()) && !isScheduledSecurities(rule.option());
    }

    /**
     * 같은 옵션의 원래 검산 범위 안에서 새 정확한 입금 원금을 계산한다. 조건을 벗어나면 null.
     * 수정 비교(API-20)·최종 적용 재검산과 두지 후보 준비가 같은 규칙을 사용한다.
     */
    static Recalculated recalculate(V5JsonSchemaValidator schema, Map<String,Object> context, Rule source,
                                    long value, Long execution, Map<String,Long> caps, long budget,
                                    List<Map<String,Object>> base) {
        if (!direct(source)) return null;
        var originalCalc = sourceCalculation(source, base);
        if (originalCalc == null) return null;
        var raw = object(originalCalc.get("option"));
        if (raw.get("amount_range") == null) return null;
        var range = object(raw.get("amount_range"));
        long min = amount(range.get("min_krw")), max = amount(range.get("max_krw")), step = amount(range.get("step_krw"));
        if (!"SECURITIES_DEPOSIT".equals(raw.get("purpose"))
                || !Objects.equals(raw.get("option_id"), source.option().get("option_id"))
                || !Objects.equals(raw.get("purpose"), source.option().get("purpose"))
                || !Objects.equals(raw.get("account_ref"), source.option().get("account_ref"))
                || !Objects.equals(raw.get("target_ref"), source.option().get("target_ref"))
                || !Objects.equals(raw.get("obligation_ref"), source.option().get("obligation_ref"))
                || execution == null || raw.get("execution_day") == null || amount(raw.get("execution_day")) != execution
                || step <= 0 || value < min || value > max || value > amount(source.option().get("new_allocation_krw"))
                || (value - min) % step != 0
                || !"CONDITIONAL".equals(originalCalc.get("status")) || !List.of().equals(originalCalc.get("blockers"))
                || raw.get("obligation_ref") != null || !List.of().equals(raw.get("existing_funding"))) return null;
        String id = "calc-" + UUID.randomUUID();
        var option = new LinkedHashMap<>(source.option());
        option.put("new_allocation_krw", value);
        option.put("execution_total_krw", value);
        option.put("calculation_refs", List.of(id));
        option.put("amount_range", row("min_krw", value, "max_krw", value, "step_krw", 1));
        // 내부 계산 옵션의 원래 구조를 보존한다.
        var calculated = new LinkedHashMap<>(raw);
        for (String key : List.of("new_allocation_krw","execution_total_krw","calculation_refs","amount_range"))
            calculated.put(key, option.get(key));
        var calculation = row("request_id", "req-" + UUID.randomUUID(), "calculation_id", id, "context", context,
                "status", "CONDITIONAL", "amount_krw", value, "effects", List.of(), "option", calculated,
                "forecast", null, "asset_score", null, "blockers", List.of(), "evidence_refs", calculated.get("evidence_refs"));
        schema.validate("internal/calculation-result", calculation);
        var admitted = AnalysisFinancialInputs.admissibleOptional(option, List.of(calculation), context, caps,
                budget, Math.toIntExact(amount(context.get("next_payday"))));
        return admitted == null ? null : new Recalculated(AnalysisFinancialInputs.rule(admitted), calculation);
    }

    /**
     * 모델에게 보여 줄 준비 자료에서 당일 직접 증권 입금 옵션만 검산된 원래 범위로 되돌린다.
     * 최댓값은 서버가 허용한 정확한 금액(계좌 한도·선택 예산 반영)을 넘지 않는다. 다른 옵션은 그대로다.
     */
    static Map<String,Object> exposeRanges(Map<String,Object> facts, List<Rule> rules, List<Map<String,Object>> base) {
        var copy = new LinkedHashMap<>(facts);
        var options = new ArrayList<Map<String,Object>>();
        boolean changed = false;
        for (var option : rows(facts.get("options"))) {
            var updated = option;
            var matches = rules.stream().filter(r -> direct(r)
                    && Objects.equals(r.option().get("option_id"), option.get("option_id"))).toList();
            if (matches.size() == 1) {
                var rule = matches.getFirst();
                var calc = sourceCalculation(rule, base);
                var raw = calc == null ? null : object(calc.get("option"));
                if (raw != null && raw.get("amount_range") != null && option.get("amount_range") != null) {
                    var range = object(raw.get("amount_range"));
                    long min = amount(range.get("min_krw")), step = amount(range.get("step_krw"));
                    long max = rule.limits().maxKrw();
                    if (min > 0 && step > 0 && min < max) {
                        long top = max - (max - min) % step;
                        updated = new LinkedHashMap<>(option);
                        updated.put("amount_range", row("min_krw", min, "max_krw", top, "step_krw", step));
                        changed = true;
                    }
                }
            }
            options.add(updated);
        }
        if (!changed) return facts;
        copy.put("options", List.copyOf(options));
        return copy;
    }

    /**
     * 모델 PLAN의 증권 입금액이 정확한 서버 옵션과 다르면, 같은 계좌·실행일·근거로 유일하게 식별되는
     * 직접 입금 옵션을 새 정확한 금액으로 재검산한 규칙으로 바꾼다. 식별·재검산 실패 시 원래 규칙을 유지하여
     * 기존 후보 검증기가 그대로 거절하게 한다(우회 없음).
     */
    static List<Rule> rulesForPlan(V5JsonSchemaValidator schema, Map<String,Object> context, Map<String,Object> response,
                                   List<Rule> rules, Map<String,Long> caps, long budget, List<Map<String,Object>> base) {
        if (!"PLAN".equals(response.get("type")) || !(response.get("payload") instanceof Map<?,?> payload)
                || !(payload.get("items") instanceof List<?> items)) return rules;
        var result = new ArrayList<>(rules);
        for (var item : rows(items)) {
            if (!"SECURITIES_DEPOSIT".equals(item.get("category")) || !(item.get("amount_krw") instanceof Number n)
                    || !(item.get("execution_day") instanceof Number day) || !(item.get("evidence_ids") instanceof List<?> ev)) continue;
            long value = n.longValue();
            var evidence = ev.stream().map(String::valueOf).toList();
            var candidates = new ArrayList<Integer>();
            for (int i = 0; i < result.size(); i++) {
                var r = result.get(i);
                if (direct(r) && Objects.equals(r.limits().accountRef(), item.get("account_ref"))
                        && Objects.equals(r.limits().executionDay(), day.longValue())
                        && r.limits().evidenceIds().containsAll(evidence)) candidates.add(i);
            }
            if (candidates.size() != 1) continue;
            int index = candidates.getFirst();
            var current = result.get(index).limits();
            if (value >= current.minKrw() && value <= current.maxKrw()) continue; // 기존 정확한 옵션으로 충분
            var recalculated = recalculate(schema, context, result.get(index), value, day.longValue(), caps, budget, base);
            if (recalculated != null) result.set(index, recalculated.rule());
        }
        return List.copyOf(result);
    }
}
