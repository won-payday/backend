package com.won.payday.ai.service;

import static com.won.payday.ai.service.AnalysisCandidateVerifier.*;
import static com.won.payday.ai.service.V5RequestAssembler.object;
import static com.won.payday.ai.service.V5ReservationProjection.row;

import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.ai.contract.V5WireGuard;
import com.won.payday.ai.dto.AnalysisRunDtos.AnswerType;
import com.won.payday.ai.dto.AnalysisRunDtos.Question;
import com.won.payday.ai.dto.AnalysisRunDtos.QuestionOption;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/** 소비 절감은 두지 전용 가정. 공통 사실과 이미 검증된 다른 후보를 덮어쓰지 않는다. */
final class DoojiReductionQuestion {
    static final String TOPIC="local_variable_living_krw";
    private static final String SCENARIO="dooji_reduction";
    private DoojiReductionQuestion() {}

    record Offer(long maintained,long reduced,AnalysisFinancialInputs.Options options,
                 AnalysisWorkflow.CalculationPort port,List<String> evidence) {
        String prompt() {
            return "이번 급여 주기의 계좌·체크카드 변동생활비(이미 쓴 금액 포함)를 최근 주기에 실제로 썼던 적은 금액까지 줄이는 안을 비교할까요? 고정비·카드 청구·기존 납부는 그대로예요.";
        }
        List<Map<String,Object>> choices() {
            return List.of(row("label",label(reduced),"value",reduced,"effect","두지의 조건부 절감 전망 사용"),
                    row("label",label(maintained),"value",maintained,"effect","공통 생활비 전망 유지"));
        }
        List<Long> values(){return List.of(reduced,maintained);}
        private static String label(long value){return String.format(java.util.Locale.KOREA,"전체 변동생활비 %,d원",value);}
    }

    static Offer offer(V5RequestAssembler.Scope scope,Map<String,Object> context,long budget,
            LivingCashflowCalculator.Reduction reduction,AnalysisFinancialInputs.Options common,
            AnalysisFinancialInputs.Options local,AnalysisWorkflow.CalculationPort port,Set<String> allowed) {
        var guard=new V5WireGuard(new V5JsonSchemaValidator());
        // 계산된 각 전망의 필수금 전액과 나머지 현금을 검증한 후보가 실제로 있어야 한다.
        long normal=amount(common.facts().get("discretionary_krw"));
        long reduced=amount(local.facts().get("discretionary_krw"));
        if(normal<=0 || reduced<=normal || !common.funds().equals(local.funds()))return null;
        var first=AnalysisQuestionPolicy.feasible(guard,scope,context,common.rules(),common.funds(),common.caps(),allowed,budget).get(normal);
        var second=AnalysisQuestionPolicy.feasible(guard,scope,context,local.rules(),local.funds(),local.caps(),allowed,budget).get(reduced);
        if(first==null || second==null)return null;
        var ev=new TreeSet<String>(first);ev.addAll(second);ev.addAll(reduction.scenario().evidenceIds());
        if(ev.isEmpty()||!allowed.containsAll(ev))return null;
        return new Offer(reduction.maintainedTotalKrw(),reduction.reducedTotalKrw(),local,port,List.copyOf(ev));
    }

    private static boolean eligible(String role,List<V5InputProjection.ScopedAnswer> answers) {
        return "dooji".equals(role) && answers.stream().noneMatch(a->role.equals(a.owner())
                || a.owner()==null && a.answer().get("answer")!=null);
    }
    private static V5InputProjection.ScopedAnswer answer(AnalysisWorkflow.Prepared input) {
        return input.answers().stream().filter(a->"dooji".equals(a.owner()) && TOPIC.equals(a.question().get("context")))
                .findFirst().orElse(null);
    }
    static Offer selected(AnalysisWorkflow.Prepared input,String role) {
        if(!"dooji".equals(role)) return null;
        var a=answer(input);
        return input.reduction()!=null && a!=null && a.answer().get("answer")!=null
                && amount(a.answer().get("answer"))==input.reduction().reduced()?input.reduction():null;
    }
    private static Offer visible(AnalysisWorkflow.Prepared input,String role) {
        if(!"dooji".equals(role))return null;
        return eligible(role,input.answers())?input.reduction():selected(input,role);
    }
    static List<Map<String,Object>> calculations(AnalysisWorkflow.Prepared input,String role,List<Map<String,Object>> common) {
        var o=visible(input,role);
        if(o==null)return common;
        return mergeCalculations(common,o.options().sections().calculationResults());
    }

    /**
     * 공통 요청은 JSON 역직렬화를 거쳐 BigInteger, 로컬 선계산은 Long/Integer일 수 있다.
     * 동일 ID의 재사용된 필수 납입 검산은 JSON의 값으로 대조하고, 실제 내용 차이는 계속 차단한다.
     */
    static List<Map<String,Object>> mergeCalculations(List<Map<String,Object>> common,List<Map<String,Object>> local) {
        var schema=new V5JsonSchemaValidator();
        var byId=new LinkedHashMap<Object,Map<String,Object>>();
        var requestIds=new java.util.HashSet<Object>();
        for(var c:common) {
            var normalized=schema.readObject(schema.writeJson(c));
            if(byId.putIfAbsent(normalized.get("calculation_id"),normalized)!=null
                    || !requestIds.add(normalized.get("request_id")))
                throw new IllegalStateException("공통 계산 ID 중복");
        }
        for(var c:local) {
            var normalized=schema.readObject(schema.writeJson(c));
            var prev=byId.get(normalized.get("calculation_id"));
            if(prev!=null) {
                if(!prev.equals(normalized))throw new IllegalStateException("개인 계산 ID 충돌");
                continue;
            }
            if(!requestIds.add(normalized.get("request_id")))
                throw new IllegalStateException("개인 계산 요청 ID 충돌");
            byId.put(normalized.get("calculation_id"),normalized);
        }
        return List.copyOf(byId.values());
    }

    static Map<String,Object> localContext(AnalysisWorkflow.Prepared input,String role,Map<String,Object> context) {
        var base=AnalysisQuestionPolicy.localContext(role,context,input.answers());
        var o=visible(input,role);
        if(o==null)return base;
        boolean chosen=selected(input,role)!=null;
        var constraints=new ArrayList<Map<String,Object>>();
        if(base!=null)constraints.addAll(rows(base.get("constraints")));
        constraints.add(row("constraint_id","dooji-reduction-offer","scope","LOCAL","owner_agent","dooji",
                "scenario_id",SCENARIO,"description",String.format(java.util.Locale.KOREA,
                        chosen?"고객이 두지의 조건부 절감을 선택했습니다. 전체 변동생활비 %,d원(기본 %,d원) 전제의 local_context 옵션만 사용하세요."
                        :"비교용 절감 시나리오입니다. 전체 변동생활비 %,d원 또는 기본 %,d원. 고객 선택 전에는 공통 옵션만 PLAN에 사용할 수 있습니다.",
                        o.reduced(),o.maintained()),"evidence_refs",o.evidence()));
        var forecasts=rows(o.options().facts().get("forecasts")).stream().map(f->{
            var v=internal(f);
            v.put("daily_balances",rows(v.get("daily_balances")).stream().map(DoojiReductionQuestion::internal).toList());
            return v;
        }).toList();
        var options=rows(o.options().facts().get("options")).stream().map(DoojiReductionQuestion::internal).toList();
        return row("owner_agent","dooji","context",context,"constraints",constraints,
                "forecast_scenarios",forecasts,"options",options,"evidence",List.of());
    }
    private static Map<String,Object> internal(Map<String,Object> row) {
        var copy=new LinkedHashMap<>(row);copy.put("evidence_refs",copy.remove("evidence_ids"));return copy;
    }

    static AnalysisQuestionState.Pending accept(V5WireGuard guard,AnalysisWorkflow.Prepared input,
            V5RequestAssembler.Request request,V5ModelGateway.WireResult reply,String syncId) {
        var o=input.reduction();var proposed=object(reply.response().get("payload"));
        if(o==null || !eligible(reply.role(),input.answers()) || !"prepare".equals(reply.stage())
                || !"local_preference".equals(proposed.get("scope"))
                || !o.values().equals(rows(proposed.get("choices")).stream()
                    .map(c->RoleAllocationQuestion.integer(c.get("value"))).sorted().toList())
                || !o.evidence().containsAll(strings(proposed.get("evidence_ids"))))throw invalid();
        guard.validateQuestionGate(reply.response(),reply.stage(),request.evidenceIds(),true,true,true,true);
        String id="q-local-living-dooji-"+UUID.randomUUID();
        var wire=row("question_id",id,"context",TOPIC,"question",o.prompt(),"scope","local_preference",
                "choices",o.choices(),"evidence_ids",o.evidence());
        var q=new Question(id,"DOOJI","LOCAL_PREFERENCE",o.prompt(),List.of("AMOUNT","CONDITION"),
                o.choices().stream().map(c->new QuestionOption(UUID.randomUUID().toString(),(String)c.get("label"),
                        amount(c.get("value")))).toList(),false,true,false);
        guard.validateResponse("prepare",row("type","QUESTION","payload",wire),null,request.evidenceIds());
        return new AnalysisQuestionState.Pending(q,wire,"dooji",syncId,input.scope().asOf(),
                input.scope().dataVersion(),input.scope().dataVersion(),o.values());
    }

    static void validateDecision(V5WireGuard guard,AnalysisQuestionState.Decision decision,V5RequestAssembler.Scope scope,
            Offer o,List<V5InputProjection.ScopedAnswer> previous) {
        var p=decision.pending();
        if(o==null||p.global()||!eligible(p.asker(),previous)||!p.asOf().isEqual(scope.asOf())
                ||p.revision()!=scope.dataVersion()||!Objects.equals(p.factPackVersion(),scope.dataVersion())
                ||!o.values().equals(p.allowedAmounts())||!o.prompt().equals(p.question().text())
                ||!o.prompt().equals(p.wireQuestion().get("question"))
                ||!"local_preference".equals(p.wireQuestion().get("scope"))
                ||!o.evidence().equals(strings(p.wireQuestion().get("evidence_ids")))
                ||decision.type()==AnswerType.DIRECT_AMOUNT
                ||decision.type()==AnswerType.OPTION && (decision.amount()==null||!o.values().contains(decision.amount()))
                ||decision.type()==AnswerType.SKIP && decision.amount()!=null)
            throw new BusinessException(ErrorCode.STALE_VERSION);
        var choices=rows(p.wireQuestion().get("choices"));
        if(choices.size()!=2)throw invalid();
        for(int i=0;i<2;i++) {
            var expected=o.choices().get(i);var actual=choices.get(i);
            if(amount(expected.get("value"))!=RoleAllocationQuestion.integer(actual.get("value"))
                    ||!expected.get("label").equals(actual.get("label"))||!expected.get("effect").equals(actual.get("effect")))
                throw new BusinessException(ErrorCode.STALE_VERSION);
        }
        guard.validateAnswerValue(p.wireQuestion(),decision.wireAnswer());
    }
    static void markConditional(Map<String,Object> checked,Offer offer) {
        var candidate=object(checked.get("candidate"));
        candidate.put("scenario_id",SCENARIO);
        candidate.put("conditions",List.of(String.format(java.util.Locale.KOREA,
                "이번 주기 전체 변동생활비 %,d원 유지라는 조건부 계획입니다. 적용 및 실행 전 재확인합니다.",offer.reduced())));
        checked.put("candidate",candidate);
        V5Continuation.validateServerSchema(new V5JsonSchemaValidator(),"internal/validated-candidate",checked);
    }
    private static BusinessException invalid(){return new BusinessException(ErrorCode.INVALID_ANSWER);}
}
