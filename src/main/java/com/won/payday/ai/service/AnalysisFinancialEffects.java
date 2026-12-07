package com.won.payday.ai.service;

import static com.won.payday.ai.service.AnalysisCandidateVerifier.*;
import static com.won.payday.ai.service.V5RequestAssembler.object;
import static com.won.payday.ai.service.V5ReservationProjection.row;

import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.ai.dto.FinancialSnapshot;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** 실제 선택된 서버 검산 행의 효과만 연결한다. 모델 설명 및 모델 계산값은 사용하지 않는다. */
final class AnalysisFinancialEffects {
    private static final V5JsonSchemaValidator SCHEMA = new V5JsonSchemaValidator();
    private AnalysisFinancialEffects() {}

    static void attach(Map<String,Object> checked, List<Rule> rules, V5RequestAssembler.Scope scope,
            FinancialSnapshot data, V5References refs, V5DebtAnalysis debts, V5DebtAnalysis.Prepared debt,
            V5SavingInvestmentAnalysis investments, V5SavingInvestmentAnalysis.Prepared saving,
            V5RequestAssembler.Sections sections, Set<String> allowed) {
        synchronized (refs) {
            var candidate = object(checked.get("candidate"));
            if (!"VALID".equals(checked.get("validation_status")) || !equal(candidate.get("context"),debt.context())
                    || !equal(candidate.get("context"),saving.context()))
                throw new IllegalStateException("효과 검산 문맥 불일치");
            var projection = new ArrayList<Map<String,Object>>();
            var seen = new HashSet<String>();
            for (var item : rows(candidate.get("items"))) {
                String id=(String)item.get("item_ref");
                if (!seen.add(id) || rules.stream().filter(r->matches(item,r.option())).count()!=1
                        || !allowed.containsAll(strings(item.get("evidence_refs"))))
                    throw new IllegalStateException("효과 항목 검산 불일치");
                var effects=new ArrayList<Map<String,Object>>();
                String purpose=(String)item.get("purpose");
                if ("EXTRA_REPAYMENT".equals(purpose))
                    debtEffects(effects,scope,data,refs,debts,debt,item,allowed);
                if ("SAVING_DEPOSIT".equals(purpose)) {
                    if (isScheduledSaving(item)) {
                        for (var effect:investments.scheduledContributionEffects(scope,data,refs,saving,item))
                            add(effects,effect,item,allowed);
                    } else calculate(effects,scope,data,refs,investments,saving,sections,item,allowed,false);
                }
                if ("SECURITIES_DEPOSIT".equals(purpose) && !isScheduledSecurities(item)
                        && rows(candidate.get("items")).stream().filter(i->"SECURITIES_DEPOSIT".equals(i.get("purpose"))
                                && !isScheduledSecurities(i)).count()==1)
                    calculate(effects,scope,data,refs,investments,saving,sections,item,allowed,true);
                projection.add(row("item_ref",id,"effects",List.copyOf(effects)));
            }
            // 검산 래퍼에만 저장한다. 모델 입력 candidate나 영구 금융 원천에 추가하지 않는다.
            checked.put("financial_projection",List.copyOf(projection));
            SCHEMA.validate("internal/validated-candidate",checked);
        }
    }

    private static boolean equal(Object a,Object b) {
        return a==null || b==null ? a==b : AnalysisRunStore.sameJson(a,b);
    }
    private static Long number(Object value) { return value==null?null:new BigDecimal(value.toString()).longValueExact(); }
    private static boolean matches(Map<String,Object> item,Map<String,Object> option) {
        for (String key:List.of("option_id","purpose","target_ref","account_ref","obligation_ref","quote_ref",
                "existing_funding","execution_day","deadline_day","execution_total_krw","calculation_refs"))
            if (!equal(item.get(key),option.get(key))) return false;
        return equal(item.get("evidence_refs"),option.get("evidence_ids"))
                && (Set.of("LIVING_RESERVE","EXTRA_CASH_RESERVE").contains(item.get("purpose"))
                || equal(item.get("new_allocation_krw"),option.get("new_allocation_krw")));
    }

    private static void debtEffects(List<Map<String,Object>> out,V5RequestAssembler.Scope scope,FinancialSnapshot data,
            V5References refs,V5DebtAnalysis debts,V5DebtAnalysis.Prepared debt,Map<String,Object> item,Set<String> allowed) {
        var quotes=debt.projection().quotes().stream().filter(q->Objects.equals(q.ref(),item.get("quote_ref"))
                && Objects.equals(q.loanRef(),item.get("target_ref"))
                && Objects.equals(Long.valueOf(refs.day(q.executionDate())),number(item.get("execution_day")))).toList();
        if (quotes.size()!=1) return;
        var q=quotes.getFirst();
        var ev=strings(item.get("evidence_refs"));
        // 현재 분석의 동일 견적/원금/일자/총출금 재검산. #141의 실제 견적 유효시각 검증을 재사용한다.
        var inputs=row("target_ref",q.loanRef(),"amount_krw",q.principal(),"execution_day",item.get("execution_day"));
        var quote=debts.calculate(scope,data,refs,debt,"req-"+UUID.randomUUID(),row("operation","DEBT_QUOTE",
                "inputs",inputs,"evidence_ids",ev));
        if (!"CONDITIONAL".equals(quote.get("status")) || quote.get("option")==null
                || !Objects.equals(q.ref(),object(quote.get("option")).get("quote_ref"))
                || !equal(quote.get("amount_krw"),item.get("execution_total_krw"))
                || !equal(quote.get("amount_krw"),item.get("new_allocation_krw"))
                || !ev.contains("ev-"+q.ref()) || !ev.contains("ev-"+q.loanRef())) return;
        add(out,row("metric","FEE","amount_krw",q.fee(),"score",null,"comparison_end_day",item.get("execution_day"),
                "tax_basis","UNKNOWN","certainty","conditional","evidence_refs",ev),item,allowed);
        if (amount(item.get("execution_day"))>0) {
            inputs.put("comparison_end_day",debt.context().get("comparison_end_day"));
            var cost=debts.calculate(scope,data,refs,debt,"req-"+UUID.randomUUID(),row("operation","DEBT_EFFECT",
                    "inputs",inputs,"evidence_ids",ev));
            // 순금융효과가 아니라 동일 원금의 오늘/대기 모의 비용 차이다.
            collect(out,cost,debt.context(),item,allowed,Set.of("WAIT_COST_ADVANTAGE"));
        }
    }

    private static void calculate(List<Map<String,Object>> out,V5RequestAssembler.Scope scope,FinancialSnapshot data,
            V5References refs,V5SavingInvestmentAnalysis investments,V5SavingInvestmentAnalysis.Prepared saving,
            V5RequestAssembler.Sections sections,Map<String,Object> item,Set<String> allowed,boolean score) {
        var ev=strings(item.get("evidence_refs"));
        var inputs=score?row("items",List.of(row("category",item.get("purpose"),"amount_krw",item.get("new_allocation_krw"),
                "account_ref",item.get("account_ref"),"execution_day",item.get("execution_day"),"evidence_ids",ev)))
                :row("target_ref",item.get("target_ref"),"amount_krw",item.get("new_allocation_krw"),
                "execution_day",item.get("execution_day"),"comparison_end_day",saving.context().get("comparison_end_day"));
        var calc=investments.calculate(scope,data,refs,saving,sections,"req-"+UUID.randomUUID(),
                row("operation",score?"ASSET_SCORE":"SAVING_EFFECT","inputs",inputs,"evidence_ids",ev));
        collect(out,calc,saving.context(),item,allowed,score?Set.of("POST_DEPOSIT_SCORE"):Set.of("GENERAL_INTEREST","OTHER"));
    }

    private static void collect(List<Map<String,Object>> out,Map<String,Object> calc,Map<String,Object> context,
            Map<String,Object> item,Set<String> allowed,Set<String> metrics) {
        if (!equal(context,calc.get("context"))) throw new IllegalStateException("효과 계산 문맥 오류");
        if (!Set.of("VERIFIED","CONDITIONAL").contains(calc.get("status"))) return;
        var evidence=strings(calc.get("evidence_refs"));
        for (var effect:rows(calc.get("effects"))) {
            if (metrics.contains(effect.get("metric")) && evidence.containsAll(strings(effect.get("evidence_refs")))
                    && (!"WAIT_COST_ADVANTAGE".equals(effect.get("metric"))
                            || equal(effect.get("comparison_end_day"),context.get("comparison_end_day"))))
                add(out,effect,item,allowed);
        }
    }

    private static void add(List<Map<String,Object>> out,Map<String,Object> effect,Map<String,Object> item,Set<String> allowed) {
        var ev=strings(effect.get("evidence_refs"));
        if (!ev.isEmpty() && allowed.containsAll(ev) && ev.contains("ev-"+item.get("target_ref"))
                && (!Set.of("FEE","WAIT_COST_ADVANTAGE").contains(effect.get("metric"))
                        || item.get("quote_ref") instanceof String quoteRef && ev.contains("ev-"+quoteRef))
                && Set.of("conditional","estimated").contains(effect.get("certainty")) && label(effect,item)!=null)
            out.add(new LinkedHashMap<>(effect));
    }

    private static String label(Map<String,Object> e,Map<String,Object> item) {
        String metric=(String)e.get("metric"),purpose=(String)item.get("purpose"),tax=(String)e.get("tax_basis");
        Long end=number(e.get("comparison_end_day")), execution=number(item.get("execution_day"));
        if (end==null || execution==null || end<execution || end>36500) return null;
        if ("POST_DEPOSIT_SCORE".equals(metric)) {
            if (!"SECURITIES_DEPOSIT".equals(purpose) || isScheduledSecurities(item) || !"UNKNOWN".equals(tax)
                    || e.get("amount_krw")!=null || !(e.get("score") instanceof Number n) || !end.equals(execution)) return null;
            var score=new BigDecimal(n.toString());
            return score.compareTo(BigDecimal.ONE)>=0 && score.compareTo(BigDecimal.valueOf(6))<=0
                    ? "해당 증권 입금 직후 예상 구성(다른 거래·매수 미반영)" : null;
        }
        if (e.get("score")!=null || e.get("amount_krw")==null) return null;
        long value=number(e.get("amount_krw"));
        if (value < -DebtRepaymentCalculator.MAX_KRW || value > DebtRepaymentCalculator.MAX_KRW
                || value<0 && !"WAIT_COST_ADVANTAGE".equals(metric)) return null;
        return switch (metric) {
            case "FEE" -> "EXTRA_REPAYMENT".equals(purpose) && "UNKNOWN".equals(tax) && end.equals(execution)
                    ? "모의 중도상환 수수료" : null;
            case "WAIT_COST_ADVANTAGE" -> "EXTRA_REPAYMENT".equals(purpose) && "UNKNOWN".equals(tax) && execution>0
                    ? "오늘 대비 대기 비용 차이(양수: 대기 비용 감소)" : null;
            case "GENERAL_INTEREST" -> "SAVING_DEPOSIT".equals(purpose) && "PRE_TAX".equals(tax) && end>execution
                    ? "해당 납입액의 만기 예상 기본이자(세전)" : null;
            case "BONUS_INTEREST" -> isScheduledSaving(item) && "PRE_TAX".equals(tax) && end>execution
                    ? "계약 전체 만기 우대이자 차액(세전, 해당 회차 인정·만기 유지 가정)" : null;
            case "OTHER" -> "SAVING_DEPOSIT".equals(purpose) && "AFTER_TAX".equals(tax) && end>execution
                    ? "해당 납입액의 만기 예상 기본이자(세후 추정)" : null;
            default -> null;
        };
    }

    static Map<String,List<Map<String,Object>>> publicEffects(Map<String,Object> checked,LocalDate day) {
        var byId=new LinkedHashMap<String,List<Map<String,Object>>>();
        if (checked.get("financial_projection")==null) return byId;
        var candidate=object(checked.get("candidate"));
        var items=rows(candidate.get("items"));
        var context=object(candidate.get("context"));
        long directDeposits=items.stream().filter(i->"SECURITIES_DEPOSIT".equals(i.get("purpose"))
                && !isScheduledSecurities(i)).count();
        for (var line:rows(checked.get("financial_projection"))) {
            String id=(String)line.get("item_ref");
            var matches=items.stream().filter(i->id.equals(i.get("item_ref"))).toList();
            if (matches.size()!=1 || byId.containsKey(id)) throw new IllegalStateException("효과 행 참조 불일치");
            var publicRows=new ArrayList<Map<String,Object>>();
            var metrics=new HashSet<String>();
            for (var effect:rows(line.get("effects"))) {
                String label=label(effect,matches.getFirst()),metric=(String)effect.get("metric");
                if (label==null || !metrics.add(metric) || !Set.of("conditional","estimated").contains(effect.get("certainty"))
                        || !strings(effect.get("evidence_refs")).contains("ev-"+matches.getFirst().get("target_ref"))
                        || Set.of("FEE","WAIT_COST_ADVANTAGE").contains(metric)
                                && (!(matches.getFirst().get("quote_ref") instanceof String quoteRef)
                                        || !strings(effect.get("evidence_refs")).contains("ev-"+quoteRef))
                        || "WAIT_COST_ADVANTAGE".equals(metric) && !equal(effect.get("comparison_end_day"),context.get("comparison_end_day"))
                        || "POST_DEPOSIT_SCORE".equals(metric) && directDeposits!=1)
                    throw new IllegalStateException("공개 효과 검증 오류");
                publicRows.add(row("metric",metric,"label",label,"amountKrw",effect.get("amount_krw"),"score",effect.get("score"),
                        "certainty",((String)effect.get("certainty")).toUpperCase(java.util.Locale.ROOT),
                        "comparisonEndDate",day.plusDays(number(effect.get("comparison_end_day"))).toString(),
                        "taxBasis",effect.get("tax_basis"),"evidenceSummary",switch(metric) {
                            case "FEE","WAIT_COST_ADVANTAGE" -> "모의 견적 및 조건 검산. 실제 실행 전 재확인. 세후 순효과 아님.";
                            case "BONUS_INTEREST" -> "기존 납입 이력과 1회 추가 인정 조건 검산. 모의 약정·인정 마감·만기 유지 재확인. 다른 효과와 합산 금지.";
                            case "GENERAL_INTEREST","OTHER" -> "적용 이자 기준 및 해당 납입 회차 검산. 만기 유지 가정, 실제 세금·우대조건 별도.";
                            default -> "조회된 분류 자산 및 입출금 재원 검산. 미분류 제외, 예수금 입금만 가정.";
                        }));
            }
            byId.put(id,List.copyOf(publicRows));
        }
        if (byId.size()!=items.size()) throw new IllegalStateException("효과 행 누락");
        return byId;
    }

    static BigDecimal score(Map<String,Object> card) {
        var value=card.get("postDepositScore");
        return value==null?null:new BigDecimal(value.toString());
    }

    static BigDecimal singleDepositScore(Map<String,List<Map<String,Object>>> effects) {
        var values=effects.values().stream().flatMap(List::stream)
                .filter(e->"POST_DEPOSIT_SCORE".equals(e.get("metric"))).toList();
        return values.size()==1?new BigDecimal(values.getFirst().get("score").toString()):null;
    }
}
