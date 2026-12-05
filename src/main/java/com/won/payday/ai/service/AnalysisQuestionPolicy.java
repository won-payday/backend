package com.won.payday.ai.service;

import static com.won.payday.ai.service.AnalysisCandidateVerifier.amount;
import static com.won.payday.ai.service.AnalysisCandidateVerifier.rows;
import static com.won.payday.ai.service.AnalysisCandidateVerifier.strings;
import static com.won.payday.ai.service.V5RequestAssembler.object;
import static com.won.payday.ai.service.V5ReservationProjection.row;

import com.won.payday.ai.contract.V5WireGuard;
import com.won.payday.ai.dto.AnalysisRunDtos.AnswerType;
import com.won.payday.ai.dto.AnalysisRunDtos.Question;
import com.won.payday.ai.dto.AnalysisRunDtos.QuestionOption;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * 질문의 금융 효과를 모델 자유 문장으로 결정하지 않는다.
 * 검산된 추가 현금·공통 변동생활비 및 역할별 투자액/상환일 선택을 처리한다.
 */
final class AnalysisQuestionPolicy {
    static final String TOPIC = "extra_cash_reserve_krw";
    private AnalysisQuestionPolicy() {}

    static AnalysisQuestionState.Pending accept(V5WireGuard guard, AnalysisWorkflow.Prepared input,
                                                V5RequestAssembler.Request request, V5ModelGateway.WireResult reply,
                                                String syncId) {
        if (request == null || !request.key().equals(reply.role()+"."+reply.stage()))
            throw new IllegalStateException("질문 호출 경계 오류");
        guard.validateResponse(reply.stage(), reply.response(), null, request.evidenceIds());
        var proposed = object(reply.response().get("payload"));
        if(VariableSpendingQuestion.TOPIC.equals(proposed.get("context")))
            return VariableSpendingQuestion.accept(guard,input,request,reply,syncId);
        if(DoojiReductionQuestion.TOPIC.equals(proposed.get("context")))
            return DoojiReductionQuestion.accept(guard,input,request,reply,syncId);
        if(RoleAllocationQuestion.supported(proposed.get("context")))
            return RoleAllocationQuestion.accept(guard,input,request,reply,syncId);
        boolean global = "global_constraint".equals(proposed.get("scope"));
        boolean local = "local_preference".equals(proposed.get("scope")) && AnalysisWorkflow.SEATS.contains(reply.role());
        if (!TOPIC.equals(proposed.get("context")) || !global && !local)
            throw invalid();
        // 서로 다른 금액/날짜 개인 선호를 조합하는 경로는 아직 검산하지 않는다.
        if(local && input.answers().stream().anyMatch(a->reply.role().equals(a.owner())
                && (RoleAllocationQuestion.supported(a.question().get("context"))
                        || DoojiReductionQuestion.TOPIC.equals(a.question().get("context"))))) throw invalid();
        // 같은 주제의 공통 조건이 확정되었거나 같은 범위를 이미 답했으면 반복 질문 금지.
        if (input.answers().stream().anyMatch(a -> TOPIC.equals(a.question().get("context"))
                && (global && a.owner() == null || local && (Objects.equals(a.owner(), reply.role())
                    || a.owner() == null && a.answer().get("answer") != null)))) throw invalid();
        var context = object(input.analyze().payload().get("context"));
        var proofs = feasible(guard,input.scope(),context,input.rules(),input.existingFunds(),
                input.optionalAccountCaps(),request.evidenceIds(),input.budget());
        var choices = rows(proposed.get("choices"));
        if (choices.size() != 2) throw invalid();
        long first = integer(choices.getFirst().get("value"));
        long second = integer(choices.getLast().get("value"));
        if (first == second || !proofs.containsKey(first) || !proofs.containsKey(second)) throw invalid();
        var evidence = new java.util.TreeSet<String>(proofs.get(first));
        evidence.addAll(proofs.get(second));
        if (evidence.isEmpty() || !evidence.containsAll(strings(proposed.get("evidence_ids")))) throw invalid();
        // 선호만 고객이 결정한다. 서로 다른 두 완전한 검산안으로 가능성·실질 차이를 확인했다.
        guard.validateQuestionGate(reply.response(),reply.stage(),request.evidenceIds(),true,true,true,true);
        String id = "q-extra-cash-" + (global?"global":reply.role()) + "-" + UUID.randomUUID();
        String scope = global?"GLOBAL_CONSTRAINT":"LOCAL_PREFERENCE";
        var choiceRows = List.of(choice(first), choice(second));
        var publicChoices = List.of(new QuestionOption(UUID.randomUUID().toString(), label(first), first),
                new QuestionOption(UUID.randomUUID().toString(), label(second), second));
        boolean direct = proofs.size() > 2;
        String prompt = "필수 생활비와 약정 납부 등을 먼저 확보한 뒤 추가 현금으로 남겨 둘 금액을 선택해 주세요.";
        if (direct) prompt += " 직접 입력은 서버가 검산한 금액만 가능합니다.";
        var publicQuestion = new Question(id, AnalysisWorkflow.role(reply.role()),scope,prompt,
                List.of("AMOUNT","CONDITION"),publicChoices,direct,true,global);
        var wire = row("question_id",id,"context",TOPIC,"question",prompt,
                "scope",global?"global_constraint":"local_preference","choices",choiceRows,
                "evidence_ids",List.copyOf(evidence));
        guard.validateResponse(reply.stage(),row("type","QUESTION","payload",wire),null,request.evidenceIds());
        return new AnalysisQuestionState.Pending(publicQuestion,wire,reply.role(),syncId,input.scope().asOf(),
                input.scope().dataVersion(),"common".equals(reply.role())?null:input.scope().dataVersion(),
                List.copyOf(proofs.keySet()));
    }

    private static Map<String,Object> choice(long amount) {
        return row("label",label(amount),"value",amount,"effect","추가 현금 확보액을 선택한 금액으로 제한");
    }
    private static String label(long amount) { return String.format(java.util.Locale.KOREA,"추가 현금 %,d원 확보",amount); }

    /**
     * 필수 배정 + 현금 보유 또는 한 개의 정확히 검산된 선택 옵션 + 나머지 현금으로
     * 원금 전액을 맞춘 실제 후보를 검증한다. 조합을 확인하지 못한 금액은 허용하지 않는다.
     */
    static Map<Long,Set<String>> feasible(V5WireGuard guard, V5RequestAssembler.Scope scope, Map<String,Object> context,
                                         List<AnalysisCandidateVerifier.Rule> rules, Map<String,Map<String,Object>> funds,
                                         Map<String,Long> caps, Set<String> evidence, long budget) {
        var hold = rules.stream().filter(r -> !r.required() && r.limits()!=null
                && "EXTRA_CASH_RESERVE".equals(r.limits().category())).toList();
        if (hold.size()!=1) return Map.of();
        var fixed = new ArrayList<Map<String,Object>>();
        long mandatory = 0;
        for (var rule:rules) if (rule.required() && rule.limits()!=null) {
            var limit=rule.limits();
            if (limit.minKrw()!=limit.maxKrw()) throw new IllegalStateException("필수 배정 범위 오류");
            mandatory=Math.addExact(mandatory,limit.minKrw());
            fixed.add(item(limit,limit.minKrw()));
        }
        long remaining=Math.subtractExact(budget,mandatory);
        if (remaining<=0) return Map.of();
        var proofs=new TreeMap<Long,Set<String>>();
        var h=hold.getFirst().limits();
        prove(guard,scope,context,rules,funds,caps,evidence,budget,fixed,h,remaining,null,proofs);
        for (var rule:rules) {
            var limit=rule.limits();
            if (rule.required() || limit==null || rule==hold.getFirst()
                    || limit.minKrw()!=limit.maxKrw() || limit.maxKrw()>remaining
                    || !Set.of("EXTRA_REPAYMENT","SAVING_DEPOSIT","SECURITIES_DEPOSIT").contains(limit.category()))
                continue;
            prove(guard,scope,context,rules,funds,caps,evidence,budget,fixed,h,
                    Math.subtractExact(remaining,limit.maxKrw()),limit,proofs);
        }
        return proofs;
    }

    private static void prove(V5WireGuard guard,V5RequestAssembler.Scope scope,Map<String,Object> context,
                              List<AnalysisCandidateVerifier.Rule> rules,Map<String,Map<String,Object>> funds,
                              Map<String,Long> caps,Set<String> evidence,long budget,List<Map<String,Object>> fixed,
                              V5WireGuard.AllowedOptionRange hold,long cash,V5WireGuard.AllowedOptionRange optional,
                              Map<Long,Set<String>> proofs) {
        if (cash>0 && (cash<hold.minKrw() || cash>hold.maxKrw() || (cash-hold.minKrw())%hold.stepKrw()!=0)) return;
        var items=new ArrayList<>(fixed);
        if (cash>0) items.add(item(hold,cash));
        if (optional!=null) items.add(item(optional,optional.maxKrw()));
        var used=new java.util.TreeSet<String>();
        items.forEach(i -> used.addAll(strings(i.get("evidence_ids"))));
        if (used.isEmpty()) return;
        var response=row("type","PLAN","payload",row("items",items,"premises",List.of(),
                "benefit","서버 검산용","tradeoff","서버 검산용","evidence_ids",List.copyOf(used)));
        try {
            new AnalysisCandidateVerifier(guard).verify(scope,"pudding",context,response,budget,rules,evidence,funds,caps);
            proofs.putIfAbsent(cash,Set.copyOf(used));
        } catch (BusinessException | IllegalStateException e) {
            // 모호한 옵션 매칭·계좌 한도·재원 오류가 있는 가상 조합은 선택지로 공개하지 않는다.
        }
    }

    private static Map<String,Object> item(V5WireGuard.AllowedOptionRange limit,long amount) {
        return row("category",limit.category(),"amount_krw",amount,"account_ref",limit.accountRef(),
                "execution_day",limit.executionDay(),"evidence_ids",limit.evidenceIds().stream().sorted().toList());
    }

    static List<V5InputProjection.ScopedAnswer> restore(AnalysisQuestionState state,V5RequestAssembler.Scope scope,
            Map<String,Object> context,List<AnalysisCandidateVerifier.Rule> rules,Map<String,Map<String,Object>> funds,
            Map<String,Long> caps,Set<String> evidence,long budget) {
        return restore(state,scope,context,rules,funds,caps,evidence,budget,List.of());
    }

    static List<V5InputProjection.ScopedAnswer> restore(AnalysisQuestionState state,V5RequestAssembler.Scope scope,
            Map<String,Object> context,List<AnalysisCandidateVerifier.Rule> rules,Map<String,Map<String,Object>> funds,
            Map<String,Long> caps,Set<String> evidence,long budget,List<Map<String,Object>> observedChoices) {
        return restore(state,scope,context,rules,funds,caps,evidence,budget,observedChoices,List.of(),List.of());
    }

    static List<V5InputProjection.ScopedAnswer> restore(AnalysisQuestionState state,V5RequestAssembler.Scope scope,
            Map<String,Object> context,List<AnalysisCandidateVerifier.Rule> rules,Map<String,Map<String,Object>> funds,
            Map<String,Long> caps,Set<String> evidence,long budget,List<Map<String,Object>> observedChoices,
            List<Map<String,Object>> quotes,List<Map<String,Object>> calculations) {
        return restore(state,scope,context,rules,funds,caps,evidence,budget,observedChoices,quotes,calculations,null);
    }

    static List<V5InputProjection.ScopedAnswer> restore(AnalysisQuestionState state,V5RequestAssembler.Scope scope,
            Map<String,Object> context,List<AnalysisCandidateVerifier.Rule> rules,Map<String,Map<String,Object>> funds,
            Map<String,Long> caps,Set<String> evidence,long budget,List<Map<String,Object>> observedChoices,
            List<Map<String,Object>> quotes,List<Map<String,Object>> calculations,DoojiReductionQuestion.Offer reduction) {
        if (state.answers().isEmpty()) return List.of();
        var guard = new V5WireGuard(new com.won.payday.ai.contract.V5JsonSchemaValidator());
        var proofs=feasible(guard,scope,context,rules,funds,caps,evidence,budget);
        var answers=new ArrayList<V5InputProjection.ScopedAnswer>();
        for (var decision:state.answers()) {
            var pending=decision.pending();
            if(VariableSpendingQuestion.TOPIC.equals(pending.wireQuestion().get("context"))) {
                VariableSpendingQuestion.validateDecision(decision,scope,observedChoices,evidence);
                answers.add(new V5InputProjection.ScopedAnswer(scope.runId().toString(),scope.dataVersion(),null,
                        pending.wireQuestion(),decision.wireAnswer()));
                continue;
            }
            if(DoojiReductionQuestion.TOPIC.equals(pending.wireQuestion().get("context"))) {
                DoojiReductionQuestion.validateDecision(guard,decision,scope,reduction,answers);
                answers.add(new V5InputProjection.ScopedAnswer(scope.runId().toString(),scope.dataVersion(),"dooji",
                        pending.wireQuestion(),decision.wireAnswer()));
                continue;
            }
            if(RoleAllocationQuestion.supported(pending.wireQuestion().get("context"))) {
                RoleAllocationQuestion.validateDecision(guard,decision,scope,context,rules,funds,caps,evidence,budget,
                        quotes,calculations,answers);
                answers.add(new V5InputProjection.ScopedAnswer(scope.runId().toString(),scope.dataVersion(),
                        pending.asker(),pending.wireQuestion(),decision.wireAnswer()));
                continue;
            }
            if (pending.revision()>scope.dataVersion() || !pending.asOf().isEqual(scope.asOf())
                    || !TOPIC.equals(pending.wireQuestion().get("context"))
                    || !evidence.containsAll(strings(pending.wireQuestion().get("evidence_ids")))
                    || decision.amount()!=null && !proofs.containsKey(decision.amount()))
                throw new BusinessException(ErrorCode.STALE_VERSION);
            Set<Long> direct=decision.type()==AnswerType.DIRECT_AMOUNT && decision.amount()!=null
                    ? Set.of(decision.amount()) : Set.of();
            guard.validateAnswerValue(pending.wireQuestion(),decision.wireAnswer(),direct);
            answers.add(new V5InputProjection.ScopedAnswer(scope.runId().toString(),scope.dataVersion(),
                    pending.global()?null:pending.asker(),pending.wireQuestion(),decision.wireAnswer(),direct));
        }
        return List.copyOf(answers);
    }

    static void applyGlobalConstraints(Map<String,Object> facts,List<V5InputProjection.ScopedAnswer> answers) {
        var constraints=new ArrayList<>(rows(facts.get("global_constraints")));
        for (var answer:answers) if (answer.owner()==null && answer.answer().get("answer")!=null) {
            long value=integer(answer.answer().get("answer"));
            boolean variable=VariableSpendingQuestion.TOPIC.equals(answer.question().get("context"));
            var evidence=new java.util.TreeSet<>(strings(answer.question().get("evidence_ids")));
            if(variable) rows(facts.get("forecasts")).stream().filter(f->"baseline".equals(f.get("scenario_id")))
                    .forEach(f->evidence.addAll(strings(f.get("evidence_ids"))));
            constraints.add(row("constraint_id",answer.question().get("question_id"),"scope","GLOBAL",
                    "owner_agent",null,"scenario_id",null,"description",
                    variable?VariableSpendingQuestion.constraintDescription(value):label(value)+"을 반드시 적용합니다.",
                    "evidence_ids",List.copyOf(evidence)));
        }
        facts.put("global_constraints",List.copyOf(constraints));
    }

    static Map<String,Object> localContext(String role,Map<String,Object> context,List<V5InputProjection.ScopedAnswer> answers) {
        var constraints=new ArrayList<Map<String,Object>>();
        // 절감 질문은 DoojiReductionQuestion이 선택 상태를 검증해 전용 로컬 문맥을 구성한다.
        // 기본 평균 유지/SKIP은 개인 답변 자체만 보존하고 로컬 제약을 만들지 않는다.
        for (var answer:answers) if (role.equals(answer.owner()) && answer.answer().get("answer")!=null
                && !DoojiReductionQuestion.TOPIC.equals(answer.question().get("context"))) {
            constraints.add(row("constraint_id",answer.question().get("question_id"),"scope","LOCAL",
                    "owner_agent",role,"scenario_id",null,"description",
                    RoleAllocationQuestion.supported(answer.question().get("context"))
                            ? RoleAllocationQuestion.description(answer)
                            : label(integer(answer.answer().get("answer")))+"을 이 역할의 안에만 적용합니다.",
                    "evidence_refs",answer.question().get("evidence_ids")));
        }
        if (constraints.isEmpty()) return null;
        return row("owner_agent",role,"context",context,"constraints",constraints,"forecast_scenarios",List.of(),
                "options",List.of(),"evidence",List.of());
    }

    static void verifyPreference(String role,Map<String,Object> checked,List<V5InputProjection.ScopedAnswer> answers) {
        long cash=rows(object(checked.get("candidate")).get("items")).stream()
                .filter(i->"EXTRA_CASH_RESERVE".equals(i.get("purpose")))
                .mapToLong(i->amount(i.get("new_allocation_krw"))).sum();
        for (var answer:answers) if ((answer.owner()==null || role.equals(answer.owner()))
                && answer.answer().get("answer")!=null
                && TOPIC.equals(answer.question().get("context"))
                && cash!=integer(answer.answer().get("answer"))) throw invalid();
        RoleAllocationQuestion.verifyPreference(role,checked,answers);
    }

    private static long integer(Object value) {
        if (!(value instanceof Number n)) throw invalid();
        try { long v=new BigDecimal(n.toString()).longValueExact(); if (v<0) throw invalid(); return v; }
        catch (ArithmeticException | NumberFormatException e) { throw invalid(); }
    }
    private static BusinessException invalid() { return new BusinessException(ErrorCode.INVALID_ANSWER); }
}
