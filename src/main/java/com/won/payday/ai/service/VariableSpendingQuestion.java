package com.won.payday.ai.service;

import static com.won.payday.ai.service.AnalysisCandidateVerifier.rows;
import static com.won.payday.ai.service.AnalysisCandidateVerifier.strings;
import static com.won.payday.ai.service.V5RequestAssembler.object;
import static com.won.payday.ai.service.V5ReservationProjection.row;

import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.ai.contract.V5WireGuard;
import com.won.payday.ai.dto.AnalysisRunDtos.AnswerType;
import com.won.payday.ai.dto.AnalysisRunDtos.Question;
import com.won.payday.ai.dto.AnalysisRunDtos.QuestionOption;
import com.won.payday.global.domain.WonAmount;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/** 공통 소비 계획 질문. 고객만 아는 계획을 확인하며 실제 거래나 약정은 수정하지 않는다. */
final class VariableSpendingQuestion {
    static final String TOPIC="variable_living_total_krw";
    private VariableSpendingQuestion() {}

    static List<Map<String,Object>> choices(LivingCashflowCalculator.Result observed,long recurring,long budget) {
        if(observed.unresolved() || observed.observedBasis()==null || recurring<0) return List.of();
        var basis=observed.observedBasis();
        var low=observed.baseline();
        var high=observed.upper();
        if(basis.averageTotalKrw()<0 || basis.maxTotalKrw()>WonAmount.MAX_KRW
                || basis.averageTotalKrw()>=basis.maxTotalKrw()
                || low.newLivingNeedKrw()==null || high.newLivingNeedKrw()==null
                || low.mandatoryNeedKrw()==null || high.mandatoryNeedKrw()==null
                || low.newLivingNeedKrw()>=high.newLivingNeedKrw()
                || low.mandatoryNeedKrw()>=high.mandatoryNeedKrw()
                || low.mandatoryNeedKrw()-low.newLivingNeedKrw()!=high.mandatoryNeedKrw()-high.newLivingNeedKrw())
            return List.of();
        long lowMandatory=Math.addExact(low.mandatoryNeedKrw(),recurring);
        long highMandatory=Math.addExact(high.mandatoryNeedKrw(),recurring);
        if(lowMandatory>budget || highMandatory>budget || low.evidenceIds().isEmpty() || high.evidenceIds().isEmpty()) return List.of();
        return List.of(choice("OBSERVED_AVERAGE",basis.averageTotalKrw(),low,lowMandatory),
                choice("OBSERVED_MAXIMUM",basis.maxTotalKrw(),high,highMandatory));
    }

    private static Map<String,Object> choice(String basis,long total,LivingCashflowCalculator.Scenario forecast,long mandatory) {
        return row("basis",basis,"total_variable_krw",total,"new_living_need_krw",forecast.newLivingNeedKrw(),
                "mandatory_need_krw",mandatory,"evidence_ids",forecast.evidenceIds().stream().distinct().sorted().toList());
    }

    static boolean mayAsk(List<V5InputProjection.ScopedAnswer> answers) {
        // 이미 확정한 전체 현금 선호를 소비 변경으로 깨뜨리지 않도록 공통 소비 확인을 먼저 한다.
        return answers.stream().noneMatch(a->TOPIC.equals(a.question().get("context"))
                || a.owner()==null && AnalysisQuestionPolicy.TOPIC.equals(a.question().get("context"))
                    && a.answer().get("answer")!=null);
    }

    static boolean answered(AnalysisQuestionState state) {
        return state.answers().stream().anyMatch(a->TOPIC.equals(a.pending().wireQuestion().get("context")));
    }

    static AnalysisQuestionState.Pending accept(V5WireGuard guard,AnalysisWorkflow.Prepared input,
            V5RequestAssembler.Request request,V5ModelGateway.WireResult reply,String syncId) {
        var proposed=object(reply.response().get("payload"));
        if(!"common.analyze".equals(request.key()) || !"global_constraint".equals(proposed.get("scope"))
                || !mayAsk(input.answers()) || !(request.payload().get("cashflow") instanceof Map<?,?> cash)
                || !(cash.get("variable_plan_choices") instanceof List<?> raw) || raw.size()!=2)
            throw invalid();
        var choices=rows(raw);
        var amounts=amounts(choices);
        var supplied=rows(proposed.get("choices")).stream().map(c->integer(c.get("value"))).toList();
        if(supplied.size()!=2 || !Set.copyOf(supplied).equals(Set.copyOf(amounts))) throw invalid();
        var evidence=evidence(choices);
        if(!evidence.containsAll(strings(proposed.get("evidence_ids"))) || !request.evidenceIds().containsAll(evidence))
            throw invalid();
        guard.validateQuestionGate(reply.response(),reply.stage(),request.evidenceIds(),true,true,true,true);
        return build(guard,input,request,syncId,choices);
    }

    /** 새 공통 분석에서는 검산된 선택지가 결과를 바꿀 때만 고객 계획을 먼저 확인한다. */
    static Optional<AnalysisQuestionState.Pending> prioritized(V5WireGuard guard,AnalysisWorkflow.Prepared input,
            V5RequestAssembler.Request request,String syncId) {
        if (!"common.analyze".equals(request.key()) || !mayAsk(input.answers())
                || !(request.payload().get("cashflow") instanceof Map<?,?> cash)
                || !(cash.get("variable_plan_choices") instanceof List<?> raw) || raw.isEmpty())
            return Optional.empty();
        if (raw.size()!=2) throw new IllegalStateException("서버 소비계획 선택지 개수 불일치");
        return Optional.of(build(guard,input,request,syncId,rows(raw)));
    }

    private static AnalysisQuestionState.Pending build(V5WireGuard guard,AnalysisWorkflow.Prepared input,
            V5RequestAssembler.Request request,String syncId,List<Map<String,Object>> choices) {
        var amounts=amounts(choices);
        var evidence=evidence(choices);
        var low=choices.getFirst();
        var high=choices.getLast();
        long lowLiving=integer(low.get("new_living_need_krw")), highLiving=integer(high.get("new_living_need_krw"));
        long lowMandatory=integer(low.get("mandatory_need_krw")), highMandatory=integer(high.get("mandatory_need_krw"));
        if (!"OBSERVED_AVERAGE".equals(low.get("basis")) || !"OBSERVED_MAXIMUM".equals(high.get("basis"))
                || amounts.getFirst()>=amounts.getLast() || lowLiving>=highLiving
                || lowMandatory>=highMandatory || lowMandatory<lowLiving || highMandatory<highLiving
                || lowMandatory-lowLiving!=highMandatory-highLiving || highMandatory>input.budget()
                || strings(low.get("evidence_ids")).isEmpty() || strings(high.get("evidence_ids")).isEmpty()
                || !request.evidenceIds().containsAll(evidence))
            throw new IllegalStateException("서버 소비계획 검산 선택지 불일치");
        String id="q-variable-living-global-"+UUID.randomUUID();
        String prompt=String.format(Locale.KOREA,"최근 세 급여 주기의 계좌·체크카드 변동생활비는 평균 %,d원, 최대 %,d원이었어요. 이번 급여 주기 전체(이미 쓴 금액 포함)는 어느 쪽에 가까울까요? 고정비와 신용카드 청구는 별도예요.",amounts.getFirst(),amounts.getLast());
        var publicChoices=List.of(new QuestionOption(UUID.randomUUID().toString(),label(amounts.getFirst(),"평균 기준"),amounts.getFirst()),
                new QuestionOption(UUID.randomUUID().toString(),label(amounts.getLast(),"많이 쓴 주기 기준"),amounts.getLast()));
        var wire=row("question_id",id,"context",TOPIC,"question",prompt,"scope","global_constraint",
                "choices",publicChoices.stream().map(c->row("label",c.label(),"value",c.amountKrw(),
                        "effect","이번 급여 주기 전체 변동생활비 전망을 다시 계산")).toList(),
                "evidence_ids",List.copyOf(evidence));
        guard.validateResponse("analyze",row("type","QUESTION","payload",wire),null,request.evidenceIds());
        var q=new Question(id,"COMMON","GLOBAL_CONSTRAINT",prompt,List.of("AMOUNT","CONDITION"),publicChoices,
                false,true,true);
        return new AnalysisQuestionState.Pending(q,wire,"common",syncId,input.scope().asOf(),
                input.scope().dataVersion(),null,amounts);
    }

    private static List<Long> amounts(List<Map<String,Object>> choices) {
        return choices.stream().map(c->integer(c.get("total_variable_krw"))).toList();
    }

    private static Set<String> evidence(List<Map<String,Object>> choices) {
        var result=new TreeSet<String>();
        choices.forEach(c->result.addAll(strings(c.get("evidence_ids"))));
        return java.util.Collections.unmodifiableSet(result);
    }

    static void validateDecision(AnalysisQuestionState.Decision decision,V5RequestAssembler.Scope scope,
                                 List<Map<String,Object>> choices,Set<String> availableEvidence) {
        var p=decision.pending();
        if(!p.global() || !"common".equals(p.asker()) || p.factPackVersion()!=null
                || p.revision()>scope.dataVersion() || !p.asOf().isEqual(scope.asOf())
                || choices.size()!=2 || !p.allowedAmounts().equals(amounts(choices))
                || !evidence(choices).equals(Set.copyOf(strings(p.wireQuestion().get("evidence_ids"))))
                || !availableEvidence.containsAll(evidence(choices))
                || decision.type()==AnswerType.DIRECT_AMOUNT
                || decision.type()==AnswerType.SKIP && decision.amount()!=null
                || decision.type()==AnswerType.OPTION && (decision.amount()==null || !p.allowedAmounts().contains(decision.amount())))
            throw new BusinessException(ErrorCode.STALE_VERSION);
        new V5WireGuard(new V5JsonSchemaValidator()).validateAnswerValue(p.wireQuestion(),decision.wireAnswer());
    }

    static Optional<LivingCashflowCalculator.ConfirmedVariablePlan> confirmedPlan(AnalysisQuestionState state,
            V5RequestAssembler.Scope scope,List<Map<String,Object>> choices,V5References refs) {
        var decisions=state.answers().stream().filter(a->TOPIC.equals(a.pending().wireQuestion().get("context"))).toList();
        if(decisions.isEmpty()) return Optional.empty();
        if(decisions.size()!=1) throw new BusinessException(ErrorCode.STALE_VERSION);
        var decision=decisions.getFirst();
        validateDecision(decision,scope,choices,refs.evidenceIds());
        if(decision.amount()==null) return Optional.empty();
        // 고정 서버 전용 가명: DB 원천 키나 고객 식별자를 노출하지 않는다.
        var ref=refs.register("customer-variable-plan",1L);
        var evidence=refs.evidence(ref,"CUSTOMER_CONFIRMED",0,"confirmed","고객 확인 이번 급여 주기 전체 변동생활비 전망");
        return Optional.of(new LivingCashflowCalculator.ConfirmedVariablePlan(decision.amount(),evidence));
    }

    static void verifyRecalculated(LivingCashflowCalculator.ConfirmedVariablePlan plan,
                                   LivingCashflowCalculator.Scenario baseline,long mandatory,List<Map<String,Object>> choices) {
        var chosen=choices.stream().filter(c->integer(c.get("total_variable_krw"))==plan.totalKrw()).toList();
        if(chosen.size()!=1 || baseline.newLivingNeedKrw()==null
                || baseline.newLivingNeedKrw()!=integer(chosen.getFirst().get("new_living_need_krw"))
                || mandatory!=integer(chosen.getFirst().get("mandatory_need_krw"))
                || !baseline.evidenceIds().containsAll(plan.evidenceIds()))
            throw new IllegalStateException("고객 확인 전망 재검산 불일치");
    }

    static String constraintDescription(long value) {
        return String.format(Locale.KOREA,"고객이 확인한 전체 변동생활비 %,d원 기준으로 재계산된 생활비 전망을 적용합니다.",value);
    }

    private static String label(long value,String basis) {
        return String.format(Locale.KOREA,"전체 변동생활비 %,d원 (%s)",value,basis);
    }

    private static long integer(Object value) {
        if(!(value instanceof Number n)) throw invalid();
        try {
            long amount=new BigDecimal(n.toString()).longValueExact();
            if(amount<0 || amount>WonAmount.MAX_KRW) throw invalid();
            return amount;
        } catch(ArithmeticException | NumberFormatException e) { throw invalid(); }
    }

    private static BusinessException invalid() { return new BusinessException(ErrorCode.INVALID_ANSWER); }
}
