package com.won.payday.ai.service;

import static com.won.payday.ai.service.V5RequestAssembler.object;
import static com.won.payday.ai.service.V5RequestAssembler.require;
import static com.won.payday.ai.service.V5ReservationProjection.row;

import com.won.payday.ai.contract.V5WireGuard;
import com.won.payday.ai.contract.V5WireGuard.AllowedOptionRange;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class AnalysisCandidateVerifier {
    static final String SCHEDULED_SECURITIES_PREFIX = "scheduled-securities-";
    static final String SCHEDULED_SAVING_PREFIX = "scheduled-saving-";
    static final String SCHEDULED_DEBT_PREFIX = "scheduled-debt-";
    static final String SCHEDULED_DEBT_ESTIMATED_PREFIX = "scheduled-debt-estimated-";
    private final V5WireGuard guard;

    static boolean isScheduledSecurities(Map<String,Object> item) {
        return "SECURITIES_DEPOSIT".equals(item.get("purpose"))
                && item.get("option_id") instanceof String id && id.startsWith(SCHEDULED_SECURITIES_PREFIX);
    }

    static boolean isScheduledSaving(Map<String,Object> item) {
        return "SAVING_DEPOSIT".equals(item.get("purpose"))
                && item.get("option_id") instanceof String id && id.startsWith(SCHEDULED_SAVING_PREFIX);
    }

    static List<Map<String,Object>> rows(Object input) {
        return ((List<?>) input).stream().map(V5RequestAssembler::object).toList();
    }

    static List<String> strings(Object input) {
        return ((List<?>) input).stream().map(String.class::cast).toList();
    }

    static long amount(Object input) { return ((Number) input).longValue(); }
    private static Long nullableAmount(Object input) { return input == null ? null : amount(input); }

    record Rule(AllowedOptionRange limits, Map<String,Object> option, boolean required) {}

    Map<String,Object> verify(V5RequestAssembler.Scope scope, String role, Map<String,Object> context,
                              Map<String,Object> response, long budget, List<Rule> rules,
                              Set<String> evidence, Map<String,Map<String,Object>> existing,
                              Map<String,Long> optionalAccountCaps) {
        var matches = guard.matchPlan(response, budget, rules.stream().map(Rule::limits)
                .filter(o -> o != null).toList(), evidence);
        var chosen = new LinkedHashMap<String,Long>();
        matches.forEach(m -> chosen.put(m.optionId(), m.amountKrw()));
        var items = new ArrayList<Map<String,Object>>();
        var usedFunds = new HashSet<>();
        var optionalDebits = new LinkedHashMap<String,Long>();
        var calculationRefs = new HashSet<String>();
        var usedEvidence = new HashSet<String>();
        for (Rule rule : rules) {
            var source = rule.option();
            Long selected = rule.limits() == null ? Long.valueOf(0) : chosen.get(rule.limits().optionId());
            if (rule.required() && selected == null)
                throw new V5WireGuard.PlanRejected(V5WireGuard.PlanRejected.Reason.REQUIRED_MISSING, "필수금 누락");
            if (selected == null) continue;
            String purpose = (String) source.get("purpose");
            var funding = rows(source.get("existing_funding"));
            long funded = 0;
            for (var entry : funding) {
                Object id = entry.get("earmark_ref");
                var fund = existing.get(id);
                require(fund != null && usedFunds.add(id)
                        && source.get("obligation_ref") != null
                        && source.get("obligation_ref").equals(fund.get("obligation_ref"))
                        && source.get("account_ref").equals(fund.get("account_ref"))
                        && fund.get("remaining_krw") != null
                        && amount(entry.get("amount_krw")) <= amount(fund.get("remaining_krw")),
                        "후보의 기존 재원 사용 범위 오류");
                funded = Math.addExact(funded, amount(entry.get("amount_krw")));
            }
            boolean hold = Set.of("LIVING_RESERVE", "EXTRA_CASH_RESERVE").contains(purpose);
            Long total = nullableAmount(source.get("execution_total_krw"));
            require(hold ? funded == 0 : total != null && total == Math.addExact(selected, funded),
                    "실제 출금 총액 불일치");
            if (!hold && !rule.required()) {
                String account = (String) source.get("account_ref");
                Long cap = optionalAccountCaps.get(account);
                require(account != null && cap != null && cap >= 0, "선택 출금의 공통 계좌 한도 미검증");
                long previous = optionalDebits.getOrDefault(account, 0L);
                require(previous <= cap && total <= cap - previous, "선택 출금의 공통 계좌 한도 초과");
                optionalDebits.put(account, Math.addExact(previous,total));
            }
            var refs = strings(source.get("calculation_refs"));
            var itemEvidence = strings(source.get("evidence_ids"));
            require(!refs.isEmpty() && evidence.containsAll(itemEvidence), "검산 근거 누락");
            calculationRefs.addAll(refs);
            usedEvidence.addAll(itemEvidence);
            items.add(row("item_ref", UUID.randomUUID().toString(), "option_id", source.get("option_id"),
                    "purpose", purpose, "target_ref", source.get("target_ref"), "account_ref", source.get("account_ref"),
                    "obligation_ref", source.get("obligation_ref"), "new_allocation_krw", selected,
                    "existing_funding", funding, "execution_total_krw", total, "execution_day", source.get("execution_day"),
                    "deadline_day", source.get("deadline_day"), "quote_ref", source.get("quote_ref"),
                    "conditions", source.get("conditions"), "calculation_refs", refs, "evidence_refs", itemEvidence));
        }
        var candidate = row("plan_id", UUID.randomUUID().toString(), "agent_type", role, "context", context,
                "scenario_id", null, "total_new_allocation_krw", budget, "items", items,
                "advantages", List.of(), "downsides", List.of(), "conditions", List.of(),
                "post_deposit_score", null, "hypothetical_purchase_score", null,
                "evidence_refs", usedEvidence.stream().sorted().toList());
        var checked = row("candidate", candidate, "validation_status", "VALID", "validation_id", UUID.randomUUID().toString(),
                "blockers", List.of(), "calculation_refs", calculationRefs.stream().sorted().toList());
        guard.validateRecalculatedPlan(matches, checked, scope.runId().toString(), scope.dataVersion(), role);
        return checked;
    }

    static Map<String,Object> publicCard(Map<String,Object> checked, LocalDate asOf) {
        var c = object(checked.get("candidate"));
        var effects=AnalysisFinancialEffects.publicEffects(checked,asOf);
        String role=AnalysisWorkflow.role(c.get("agent_type"));
        boolean reduction="dooji_reduction".equals(c.get("scenario_id"));
        var lines=rows(c.get("items")).stream().map(i -> publicLine(i,asOf,reduction,
                effects.getOrDefault(i.get("item_ref"),List.of()))).toList();
        // 금융 카드와 모델 설명을 분리한다. 검산 직후/수정 재검산에서는 설명을 임의 생성하지 않는다.
        var card=row("candidateId", c.get("plan_id"), "role", role,
                "totalNewAllocationKrw", c.get("total_new_allocation_krw"),
                "lines", lines,
                "validationStatus", "VALID", "selectable", true, "issues", List.of(), "postDepositScore", AnalysisFinancialEffects.singleDepositScore(effects),
                "hypotheticalPurchaseScore", null);
        var explanation=AnalysisCandidateExplanation.project(card,checked.get("model_explanation"),strings(c.get("conditions")));
        card.put("premises",explanation.premises());
        card.put("advantages",explanation.advantages());
        card.put("drawbacks",explanation.drawbacks());
        card.put("finalReason",explanation.finalReason());
        return card;
    }

    private static Map<String,Object> publicLine(Map<String,Object> i, LocalDate asOf,boolean conditionalReduction,
                                                List<Map<String,Object>> effects) {
        String purpose = (String) i.get("purpose");
        String category = switch (purpose) {
            case "LIVING_RESERVE" -> "LIVING";
            case "EXTRA_CASH_RESERVE" -> "EXTRA_CASH";
            case "REQUIRED_PAYMENT" -> "REQUIRED_DEBT";
            case "EXTRA_REPAYMENT" -> "EXTRA_DEBT";
            case "SAVING_DEPOSIT" -> "SAVING";
            case "SECURITIES_DEPOSIT" -> "INVESTMENT";
            default -> throw new IllegalStateException("공개 후보 항목 유형 오류");
        };
        Long day = nullableAmount(i.get("execution_day"));
        Long deadline = nullableAmount(i.get("deadline_day"));
        long existing = rows(i.get("existing_funding")).stream().mapToLong(f -> amount(f.get("amount_krw"))).sum();
        boolean savingKeep = isScheduledSaving(i);
        boolean debtKeep = "REQUIRED_PAYMENT".equals(purpose)
                && i.get("option_id") instanceof String id && id.startsWith(SCHEDULED_DEBT_PREFIX);
        boolean estimatedDebt = debtKeep && ((String)i.get("option_id")).startsWith(SCHEDULED_DEBT_ESTIMATED_PREFIX);
        boolean keep = isScheduledSecurities(i) || savingKeep || debtKeep;
        // 직접 실행할 금융상품의 금액은 계획 검산 결과일 뿐, 최신 견적/잔액 재확인 전 확정 거래가 아니다.
        boolean needsRecheck = !keep && Set.of("EXTRA_REPAYMENT","SAVING_DEPOSIT","SECURITIES_DEPOSIT").contains(purpose);
        return row("lineId", i.get("item_ref"), "category", category, "purpose", purpose,
                "targetAccountRef", i.get("account_ref"), "targetLabel", null, "targetRef", i.get("target_ref"),
                "amountKrw", i.get("new_allocation_krw"), "existingFundingKrw", existing,
                "executionTotalKrw", keep ? null : i.get("execution_total_krw"), "executionDate", day == null ? null : asOf.plusDays(day).toString(),
                "deadline", deadline == null ? null : asOf.plusDays(deadline).toString(),
                "timing", keep || day == null ? "KEEP" : day == 0 ? "NOW" : "WAIT", "quoteRef", i.get("quote_ref"),
                "conditions", i.get("conditions"), "effects", effects, "certainty", conditionalReduction && "LIVING_RESERVE".equals(purpose) ? "CONDITIONAL"
                        : savingKeep || estimatedDebt || needsRecheck ? "ESTIMATED" : "CONFIRMED");
    }
}
