package com.won.payday.ai.service;

import static com.won.payday.ai.service.AnalysisCandidateVerifier.rows;
import static com.won.payday.ai.service.AnalysisCandidateVerifier.strings;
import static com.won.payday.ai.service.V5RequestAssembler.object;
import static com.won.payday.ai.service.V5ReservationProjection.row;

import com.won.payday.ai.dto.FinancialSnapshot;
import com.won.payday.ai.contract.V5JsonSchemaValidator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 동일 스냅샷에서 이미 조립한 원천과 서버 계산기만 사용한다. 모델 입력을 DB 조회 조건으로 사용하지 않는다. */
@Component
@RequiredArgsConstructor
class AnalysisCalculationRouter {
    private final V5Continuation continuation;
    private final V5JsonSchemaValidator schema;
    private final V5DebtAnalysis debts;
    private final V5SavingInvestmentAnalysis investments;

    AnalysisWorkflow.CalculationPort bind(V5RequestAssembler.Scope scope, FinancialSnapshot data, V5References refs,
                                          Map<String,Object> context, V5DebtAnalysis.Prepared debt,
                                          V5SavingInvestmentAnalysis.Prepared saving, V5RequestAssembler.Sections combined,
                                          List<AnalysisCandidateVerifier.Rule> rules) {
        var facts=Objects.requireNonNull(combined.serverFactPack(),"서버 확정 공통 자료 필요");
        Set<String> loans=ids(rows(combined.debt().get("contracts")),"loan_ref");
        Set<String> savings=ids(rows(combined.savingInvestment().get("contracts")),"contract_ref");
        var obligations=rows(facts.get("obligations"));
        Set<String> payments=new HashSet<>(ids(obligations,"obligation_ref"));
        payments.addAll(ids(obligations,"target_ref"));
        var forecasts=rows(facts.get("forecasts"));
        Set<String> accounts=new HashSet<>();
        for(var rule:rules) if(rule.limits()!=null && rule.limits().accountRef()!=null)
            accounts.add(rule.limits().accountRef());
        var allowed=new V5Continuation.CalcScope(Map.of(
                "CASHFLOW",Set.of(),"REQUIRED_PAYMENT",Set.copyOf(payments),
                "DEBT_QUOTE",loans,"DEBT_EFFECT",loans,"SAVING_CAPACITY",savings,
                "SAVING_EFFECT",savings,"ASSET_SCORE",Set.of()),
                ids(forecasts,"scenario_id"),((Number)context.get("comparison_end_day")).longValue(),
                ((Number)context.get("next_payday")).longValue()-1,Set.copyOf(accounts));
        var evidence=refs.evidenceIds();
        return new AnalysisWorkflow.CalculationPort() {
            @Override public V5Continuation.CalculationStep calculate(V5RequestAssembler.Request request,
                    V5ModelGateway.WireResult response,List<Map<String,Object>> previous,Set<String> signatures,int remaining) {
                return continuation.handleCalculation(
                request,response,context,allowed,previous,signatures,remaining,() -> {
                    // 역할별 계산이 공유하는 원천 가명표만 직렬화한다. 모델 호출은 병렬 유지.
                    synchronized (refs) {
                        var payload=object(response.response().get("payload"));
                        return switch ((String)payload.get("operation")) {
                            case "CASHFLOW" -> cashflow(context,response.requestId(),forecasts,object(payload.get("inputs")));
                            case "REQUIRED_PAYMENT" -> required(context,response.requestId(),obligations,object(payload.get("inputs")));
                            case "DEBT_QUOTE","DEBT_EFFECT" -> debts.calculate(scope,data,refs,debt,response.requestId(),payload);
                            case "SAVING_CAPACITY","SAVING_EFFECT","ASSET_SCORE" ->
                                investments.calculate(scope,data,refs,saving,combined,response.requestId(),payload);
                            default -> V5Continuation.rejectedCalculation(schema,context,response.requestId(),
                                    "CALC_OPERATION_INVALID","허용된 계산 연산을 사용해 주세요.");
                        };
                    }
                });
            }
            @Override public void attachEffects(Map<String,Object> checked,List<AnalysisCandidateVerifier.Rule> selected) {
                AnalysisFinancialEffects.attach(checked,selected,scope,data,refs,debts,debt,investments,saving,combined,evidence);
            }
        };
    }

    private static Set<String> ids(List<Map<String,Object>> entries,String key) {
        Set<String> ids=new HashSet<>();
        for(var entry:entries) if(entry.get(key) instanceof String id) ids.add(id);
        return Set.copyOf(ids);
    }

    /** CASHFLOW 재호출은 독립 Java 전망을 복사하고 wire 근거 키만 내부 계산 결과 형식으로 변환한다. */
    Map<String,Object> cashflow(Map<String,Object> context,String requestId,List<Map<String,Object>> forecasts,
                                Map<String,Object> inputs) {
        Object requested=inputs.get("scenario_id");
        String id=requested==null?"baseline":(String)requested;
        var match=forecasts.stream().filter(f -> Objects.equals(f.get("scenario_id"),id)).toList();
        if(match.size()!=1) return V5Continuation.rejectedCalculation(schema,context,requestId,
                "CALC_SCENARIO_INVALID","현재 검증된 전망을 사용해 주세요.");
        var forecast=new LinkedHashMap<>(match.getFirst());
        var evidence=strings(forecast.remove("evidence_ids"));
        forecast.put("evidence_refs",evidence);
        forecast.put("daily_balances",rows(forecast.get("daily_balances")).stream().map(day -> {
            var copy=new LinkedHashMap<>(day);
            copy.put("evidence_refs",copy.remove("evidence_ids"));
            return copy;
        }).toList());
        return result(context,requestId,status(forecast.get("certainty"),forecast.get("new_living_need_krw")),
                forecast.get("new_living_need_krw"),forecast,evidence);
    }

    /** 최종 공통 의무에서 유일한 원천을 찾는다. 모호한 대상을 임의 합산하지 않는다. */
    Map<String,Object> required(Map<String,Object> context,String requestId,List<Map<String,Object>> obligations,
                                Map<String,Object> inputs) {
        Object target=inputs.get("target_ref");
        var matches=obligations.stream().filter(o -> Objects.equals(target,o.get("obligation_ref"))
                || Objects.equals(target,o.get("target_ref"))).toList();
        if(matches.size()!=1) return V5Continuation.rejectedCalculation(schema,context,requestId,
                "CALC_OBLIGATION_INVALID","유일한 현재 의무 참조를 사용해 주세요.");
        var o=matches.getFirst();
        return result(context,requestId,status(o.get("certainty"),o.get("new_required_krw")),
                o.get("new_required_krw"),null,strings(o.get("evidence_ids")));
    }

    private static String status(Object certainty,Object amount) {
        if(amount==null || "unknown".equals(certainty)) return "UNKNOWN";
        return "confirmed".equals(certainty)?"VERIFIED":"CONDITIONAL";
    }

    private static Map<String,Object> result(Map<String,Object> context,String requestId,String status,Object amount,
                                             Map<String,Object> forecast,List<String> evidence) {
        return row("request_id",requestId,"calculation_id","calc-"+UUID.randomUUID(),"context",context,"status",status,
                "amount_krw","UNKNOWN".equals(status)?null:amount,"effects",List.of(),"option",null,
                "forecast",forecast,"asset_score",null,"blockers","UNKNOWN".equals(status)
                        ?List.of(row("code","CALC_FACT_UNVERIFIED","message","서버 계산 근거 확인 필요","evidence_refs",evidence))
                        :List.of(),"evidence_refs",evidence);
    }
}
