package com.won.payday.ai.service;

import static com.won.payday.ai.service.AnalysisCandidateVerifier.*;
import static com.won.payday.ai.service.V5RequestAssembler.object;
import static com.won.payday.ai.service.V5ReservationProjection.row;

import com.won.payday.ai.contract.V5WireGuard;
import com.won.payday.ai.dto.AnalysisRunDtos.AnswerType;
import com.won.payday.ai.dto.AnalysisRunDtos.Question;
import com.won.payday.ai.dto.AnalysisRunDtos.QuestionOption;
import com.won.payday.global.domain.WonAmount;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/**
 * PREPARE의 개인 질문. 이미 검산된 옵션으로 완전한 두 후보를 만들 수 있는 경우만 허용한다.
 * 공통 사실/원금/필수 하한은 바꾸지 않는다. 날짜는 상대일이며 REST 금액 필드로 보내지 않는다.
 */
final class RoleAllocationQuestion {
    static final String INVESTMENT = "additional_investment_krw";
    static final String REPAYMENT_DAY = "extra_repayment_day";
    private RoleAllocationQuestion() {}

    static boolean supported(Object topic) {
        return INVESTMENT.equals(topic) || REPAYMENT_DAY.equals(topic);
    }

    private record Choice(long value, String label, String effect, Set<String> evidence) {
        Map<String,Object> wire() { return row("label",label,"value",value,"effect",effect); }
    }

    private record Pair(Choice first, Choice second, String prompt) {
        List<Choice> choices() { return List.of(first,second); }
        List<Long> values() { return List.of(first.value(),second.value()); }
        List<Map<String,Object>> wireChoices() { return choices().stream().map(Choice::wire).toList(); }
        List<String> evidence() {
            var result=new TreeSet<>(first.evidence());
            result.addAll(second.evidence());
            return List.copyOf(result);
        }
    }

    private record Inputs(V5RequestAssembler.Scope scope, Map<String,Object> context, List<Rule> rules,
                          Map<String,Map<String,Object>> funds, Map<String,Long> caps, Set<String> evidence,
                          long budget, List<Map<String,Object>> quotes, List<Map<String,Object>> calculations,
                          List<V5InputProjection.ScopedAnswer> answers) {}

    static AnalysisQuestionState.Pending accept(V5WireGuard guard,AnalysisWorkflow.Prepared input,
            V5RequestAssembler.Request request,V5ModelGateway.WireResult reply,String syncId) {
        var proposed=object(reply.response().get("payload"));
        String topic=(String)proposed.get("context");
        if(!allowedRole(topic,reply.role()) || !"prepare".equals(reply.stage())
                || !"local_preference".equals(proposed.get("scope"))
                || !mayAsk(reply.role(),input.answers())) throw invalid();
        var values=rows(proposed.get("choices")).stream().map(c->integer(c.get("value"))).sorted().toList();
        if(values.size()!=2 || values.getFirst().equals(values.getLast())) throw invalid();
        var payload=input.analyze().payload();
        var debt=payload.get("debt") instanceof Map<?,?> d?object(d):Map.<String,Object>of();
        var in=new Inputs(input.scope(),object(payload.get("context")),input.rules(),input.existingFunds(),
                input.optionalAccountCaps(),request.evidenceIds(),input.budget(),
                debt.get("quotes") instanceof List<?> q?rows(q):List.of(),
                payload.get("calculation_results") instanceof List<?> c?rows(c):List.of(),input.answers());
        var pair=pair(guard,in,topic,reply.role(),values);
        if(pair==null || !pair.evidence().containsAll(strings(proposed.get("evidence_ids")))) throw invalid();
        guard.validateQuestionGate(reply.response(),reply.stage(),request.evidenceIds(),true,true,true,true);
        String id="q-"+topic+"-"+reply.role()+"-"+UUID.randomUUID();
        var publicChoices=pair.choices().stream().map(c->new QuestionOption(UUID.randomUUID().toString(),
                c.label(),INVESTMENT.equals(topic)?c.value():null)).toList();
        var q=new Question(id,AnalysisWorkflow.role(reply.role()),"LOCAL_PREFERENCE",pair.prompt(),
                INVESTMENT.equals(topic)?List.of("AMOUNT"):List.of("DATE","CONDITION"),
                publicChoices,false,true,false);
        var wire=row("question_id",id,"context",topic,"question",pair.prompt(),"scope","local_preference",
                "choices",pair.wireChoices(),"evidence_ids",pair.evidence());
        guard.validateResponse("prepare",row("type","QUESTION","payload",wire),null,request.evidenceIds());
        return new AnalysisQuestionState.Pending(q,wire,reply.role(),syncId,input.scope().asOf(),
                input.scope().dataVersion(),input.scope().dataVersion(),pair.values());
    }

    private static boolean allowedRole(String topic,String role) {
        return INVESTMENT.equals(topic) && "dooji".equals(role)
                || REPAYMENT_DAY.equals(topic) && "wibee".equals(role);
    }

    private static boolean mayAsk(String role,List<V5InputProjection.ScopedAnswer> answers) {
        // 첫 개인 질문만 지원한다. 서로 다른 선호를 함께 충족하는 재검산 없이 질문을 누적하지 않는다.
        return answers.stream().noneMatch(a->role.equals(a.owner()));
    }

    private static Pair pair(V5WireGuard guard,Inputs in,String topic,String role,List<Long> values) {
        if(values.size()!=2 || values.getFirst()>=values.getLast() || !allowedRole(topic,role)) return null;
        if(INVESTMENT.equals(topic)) {
            var first=investmentChoice(guard,in,role,values.getFirst());
            var second=investmentChoice(guard,in,role,values.getLast());
            if(first==null || second==null) return null;
            return new Pair(first,second,"필수 생활비와 정해진 납부를 모두 챙긴 뒤, 추가로 증권계좌에 얼마를 입금하고 싶나요? 기존 정기이체는 그대로 유지하고 매수는 별도예요.");
        }
        // 오늘과 이후 날짜의 같은 대출·같은 원금의 모의 견적 및 같은 기간 비용 비교만 허용한다.
        if(values.getFirst()!=0L || values.getLast()>=integer(in.context().get("next_payday"))) return null;
        var pairs=new ArrayList<Pair>();
        for(var first:in.rules()) {
            if(!optional(first,"EXTRA_REPAYMENT") || !Objects.equals(first.limits().executionDay(),values.getFirst())) continue;
            for(var second:in.rules()) {
                if(!optional(second,"EXTRA_REPAYMENT") || !Objects.equals(second.limits().executionDay(),values.getLast())
                        || !Objects.equals(first.limits().targetRef(),second.limits().targetRef())
                        || !Objects.equals(first.limits().accountRef(),second.limits().accountRef())) continue;
                var q1=quote(in,first);
                var q2=quote(in,second);
                if(q1==null || q2==null || integer(q1.get("principal_krw"))!=integer(q2.get("principal_krw"))) continue;
                var costEvidence=new TreeSet<String>();
                costEvidence.addAll(strings(q1.get("evidence_refs")));
                costEvidence.addAll(strings(q2.get("evidence_refs")));
                var comparison=in.calculations().stream().filter(c->c.get("amount_krw") instanceof Number n
                        && new BigDecimal(n.toString()).signum()!=0
                        && "CONDITIONAL".equals(c.get("status"))
                        && c.get("effects") instanceof List<?> effects && rows(effects).stream().anyMatch(e->
                            "WAIT_COST_ADVANTAGE".equals(e.get("metric"))
                            && e.get("comparison_end_day") instanceof Number
                            && integer(e.get("comparison_end_day"))==integer(in.context().get("comparison_end_day"))
                            && strings(e.get("evidence_refs")).containsAll(costEvidence)
                            && in.evidence().containsAll(strings(e.get("evidence_refs")))))
                        .toList();
                if(comparison.size()!=1) continue;
                var e1=prove(guard,in,role,first);
                var e2=prove(guard,in,role,second);
                if(e1==null || e2==null) continue;
                var both=new TreeSet<>(costEvidence);
                both.addAll(strings(comparison.getFirst().get("evidence_refs")));
                var ev1=new TreeSet<>(e1);ev1.addAll(both);
                var ev2=new TreeSet<>(e2);ev2.addAll(both);
                if(!in.evidence().containsAll(ev1) || !in.evidence().containsAll(ev2)) continue;
                long principal=integer(q1.get("principal_krw"));
                pairs.add(new Pair(dateChoice(in,first,principal,ev1),dateChoice(in,second,principal,ev2),
                        String.format(Locale.KOREA,"같은 대출 원금 %,d원을 추가로 상환할 때, 어느 날짜를 선택하고 싶나요? 아래 총출금액은 각 날짜의 모의 견적이며 실행 전에 다시 확인해요.",principal)));
            }
        }
        // 모델이 가리킨 날짜만으로 여러 대출/원금 조합이 식별되면 질문을 만들지 않는다.
        return pairs.size()==1?pairs.getFirst():null;
    }

    private static Choice investmentChoice(V5WireGuard guard,Inputs in,String role,long value) {
        var evidence=new TreeSet<String>();
        boolean feasible=false;
        if(value==0) {
            var proof=prove(guard,in,role,null);
            if(proof!=null){feasible=true;evidence.addAll(proof);}
        }
        for(var rule:in.rules()) {
            if(rule.required() || rule.limits()==null || rule.limits().minKrw()!=rule.limits().maxKrw()) continue;
            boolean investment=optional(rule,"SECURITIES_DEPOSIT");
            if(investment?rule.limits().maxKrw()!=value:value!=0
                    || !Set.of("EXTRA_REPAYMENT","SAVING_DEPOSIT").contains(rule.limits().category())) continue;
            var proof=prove(guard,in,role,rule);
            if(proof!=null){feasible=true;evidence.addAll(proof);}
        }
        if(!feasible) return null;
        return new Choice(value,String.format(Locale.KOREA,"추가 투자계좌 입금 %,d원",value),
                "추가 증권계좌 입금 합계를 선택한 금액으로 제한",Set.copyOf(evidence));
    }

    private static boolean optional(Rule rule,String category) {
        return !rule.required() && rule.limits()!=null && category.equals(rule.limits().category())
                && rule.limits().minKrw()==rule.limits().maxKrw()
                && rule.limits().targetRef()!=null && rule.limits().executionDay()!=null
                && rule.option().get("obligation_ref")==null;
    }

    private static Map<String,Object> quote(Inputs in,Rule rule) {
        var matches=in.quotes().stream().filter(q->Objects.equals(q.get("quote_ref"),rule.option().get("quote_ref"))
                && Objects.equals(q.get("loan_ref"),rule.limits().targetRef())
                && q.get("execution_day") instanceof Number
                && integer(q.get("execution_day"))==rule.limits().executionDay()
                && q.get("principal_krw") instanceof Number && integer(q.get("principal_krw"))>0
                && q.get("total_debit_krw") instanceof Number && integer(q.get("total_debit_krw"))==rule.limits().maxKrw()
                && "MOCK_BANK".equals(q.get("source")) && "conditional".equals(q.get("certainty"))
                && in.evidence().containsAll(strings(q.get("evidence_refs")))).toList();
        return matches.size()==1?matches.getFirst():null;
    }

    private static Choice dateChoice(Inputs in,Rule rule,long principal,Set<String> evidence) {
        long day=rule.limits().executionDay();
        var date=in.scope().asOf().atZoneSameInstant(AnalysisWorkflow.SEOUL).toLocalDate().plusDays(day);
        return new Choice(day,String.format(Locale.KOREA,"%s · 총출금 %,d원 (원금 %,d원)",
                date,rule.limits().maxKrw(),principal),"OPTION:"+rule.limits().optionId(),Set.copyOf(evidence));
    }

    /** 필수 전액 + 정확히 검산된 옵션 하나 + 남은 현금으로 기존 후보 검증기를 통과시킨다. */
    private static Set<String> prove(V5WireGuard guard,Inputs in,String role,Rule selected) {
        var hold=in.rules().stream().filter(r->!r.required() && r.limits()!=null
                && "EXTRA_CASH_RESERVE".equals(r.limits().category())).toList();
        var items=new ArrayList<Map<String,Object>>();
        long remaining=in.budget();
        for(var rule:in.rules()) if(rule.required() && rule.limits()!=null) {
            if(rule.limits().minKrw()!=rule.limits().maxKrw()) return null;
            remaining=Math.subtractExact(remaining,rule.limits().minKrw());
            items.add(item(rule,rule.limits().minKrw()));
        }
        if(selected!=null) {
            // 검산 가능한 단일 선택 출금만 시도한다. 한도 미확인/부족은 정상적인 질문 불가 조건이다.
            Long cap=in.caps().get(selected.limits().accountRef());
            if(cap==null || selected.limits().maxKrw()>cap) return null;
            remaining=Math.subtractExact(remaining,selected.limits().maxKrw());
            items.add(item(selected,selected.limits().maxKrw()));
        }
        if(remaining<0) return null;
        if(remaining>0) {
            if(hold.size()!=1) return null;
            var h=hold.getFirst().limits();
            if(remaining<h.minKrw() || remaining>h.maxKrw() || (remaining-h.minKrw())%h.stepKrw()!=0) return null;
            items.add(item(hold.getFirst(),remaining));
        }
        var evidence=new TreeSet<String>();
        items.forEach(i->evidence.addAll(strings(i.get("evidence_ids"))));
        if(evidence.isEmpty() || !in.evidence().containsAll(evidence)) return null;
        var response=row("type","PLAN","payload",row("items",items,"premises",List.of(),"benefit","서버 검산용",
                "tradeoff","서버 검산용","evidence_ids",List.copyOf(evidence)));
        try {
            var checked=new AnalysisCandidateVerifier(guard).verify(in.scope(),role,in.context(),response,in.budget(),
                    in.rules(),in.evidence(),in.funds(),in.caps());
            AnalysisQuestionPolicy.verifyPreference(role,checked,in.answers());
            return Set.copyOf(evidence);
        } catch (BusinessException e) {
            if(e.getErrorCode()!=ErrorCode.INVALID_INPUT && e.getErrorCode()!=ErrorCode.INVALID_ANSWER) throw e;
            // 금융 선택지의 정상적인 검증 거절만 질문 불가로 처리한다.
            // 서버 불변식/스키마 등 IllegalStateException은 상위 작업 실패 경계에 전달한다.
            return null;
        }
    }

    private static Map<String,Object> item(Rule r,long amount) {
        var l=r.limits();
        return row("category",l.category(),"amount_krw",amount,"account_ref",l.accountRef(),
                "execution_day",l.executionDay(),"evidence_ids",l.evidenceIds().stream().sorted().toList());
    }

    static void validateDecision(V5WireGuard guard,AnalysisQuestionState.Decision decision,V5RequestAssembler.Scope scope,
            Map<String,Object> context,List<Rule> rules,Map<String,Map<String,Object>> funds,Map<String,Long> caps,
            Set<String> evidence,long budget,List<Map<String,Object>> quotes,List<Map<String,Object>> calculations,
            List<V5InputProjection.ScopedAnswer> previous) {
        var p=decision.pending();
        String topic=(String)p.wireQuestion().get("context");
        var in=new Inputs(scope,context,rules,funds,caps,evidence,budget,quotes,calculations,previous);
        var pair=pair(guard,in,topic,p.asker(),p.allowedAmounts());
        if(p.global() || !"LOCAL_PREFERENCE".equals(p.question().scope())
                || !"local_preference".equals(p.wireQuestion().get("scope"))
                || !mayAsk(p.asker(),previous) || p.revision()!=scope.dataVersion()
                || !Objects.equals(p.factPackVersion(),scope.dataVersion()) || !p.asOf().isEqual(scope.asOf())
                || p.question().allowDirectAmount() || p.question().requiresGlobalConfirmation()
                || pair==null || !pair.prompt().equals(p.question().text())
                || !pair.prompt().equals(p.wireQuestion().get("question"))
                || !pair.evidence().equals(strings(p.wireQuestion().get("evidence_ids")))
                || !sameChoices(pair,p.wireQuestion())
                || decision.type()==AnswerType.DIRECT_AMOUNT
                || decision.type()==AnswerType.SKIP && decision.amount()!=null
                || decision.type()==AnswerType.OPTION && (decision.amount()==null || !pair.values().contains(decision.amount())))
            throw new BusinessException(ErrorCode.STALE_VERSION);
        guard.validateAnswerValue(p.wireQuestion(),decision.wireAnswer());
    }

    private static boolean sameChoices(Pair pair,Map<String,Object> question) {
        var actual=rows(question.get("choices"));
        if(actual.size()!=2) return false;
        for(int i=0;i<2;i++) {
            var c=pair.choices().get(i);
            var a=actual.get(i);
            if(c.value()!=integer(a.get("value")) || !c.label().equals(a.get("label"))
                    || !c.effect().equals(a.get("effect"))) return false;
        }
        return true;
    }

    static String description(V5InputProjection.ScopedAnswer answer) {
        long selected=integer(answer.answer().get("answer"));
        if(INVESTMENT.equals(answer.question().get("context")))
            return String.format(Locale.KOREA,"기존 정기이체 외 추가 증권계좌 입금 합계 %,d원을 이 역할의 안에만 적용합니다.",selected);
        return "이 역할에만 적용할 추가 상환일: "+chosen(answer).get("label")
                +". 정확한 서버 옵션 ID "+optionId(chosen(answer))+"를 사용합니다.";
    }

    private static Map<String,Object> chosen(V5InputProjection.ScopedAnswer answer) {
        long selected=integer(answer.answer().get("answer"));
        var matches=rows(answer.question().get("choices")).stream().filter(c->integer(c.get("value"))==selected).toList();
        if(matches.size()!=1) throw invalid();
        return matches.getFirst();
    }

    private static String optionId(Map<String,Object> choice) {
        if(!(choice.get("effect") instanceof String s) || !s.startsWith("OPTION:") || s.length()<=7) throw invalid();
        return s.substring(7);
    }

    static void verifyPreference(String role,Map<String,Object> checked,List<V5InputProjection.ScopedAnswer> answers) {
        for(var answer:answers) {
            if(!role.equals(answer.owner()) || answer.answer().get("answer")==null) continue;
            Object topic=answer.question().get("context");
            if(!supported(topic)) continue;
            var items=rows(object(checked.get("candidate")).get("items"));
            long value=integer(answer.answer().get("answer"));
            if(INVESTMENT.equals(topic)) {
                long total=0;
                for(var i:items) if("SECURITIES_DEPOSIT".equals(i.get("purpose")) && !isScheduledSecurities(i))
                    total=Math.addExact(total,integer(i.get("new_allocation_krw")));
                if(total!=value) throw invalid();
            } else {
                var debt=items.stream().filter(i->"EXTRA_REPAYMENT".equals(i.get("purpose"))).toList();
                if(debt.size()!=1 || !optionId(chosen(answer)).equals(debt.getFirst().get("option_id"))
                        || integer(debt.getFirst().get("execution_day"))!=value) throw invalid();
            }
        }
    }

    static long integer(Object value) {
        if(!(value instanceof Number n)) throw invalid();
        try {
            long v=new BigDecimal(n.toString()).longValueExact();
            if(v<0 || v>WonAmount.MAX_KRW) throw invalid();
            return v;
        } catch(ArithmeticException | NumberFormatException e) { throw invalid(); }
    }

    private static BusinessException invalid() { return new BusinessException(ErrorCode.INVALID_ANSWER); }
}
