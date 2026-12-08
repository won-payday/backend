package com.won.payday.ai.service;

import static com.won.payday.ai.service.AnalysisCandidateVerifier.amount;
import static com.won.payday.ai.service.AnalysisCandidateVerifier.rows;
import static com.won.payday.ai.service.AnalysisCandidateVerifier.strings;
import static com.won.payday.ai.service.V5RequestAssembler.object;
import static com.won.payday.ai.service.V5ReservationProjection.row;

import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** 검산 사실 투영 및 문장 구조/근거/수치 경계. 자유 자연어의 의미 검토는 Gateway의 별도 검토 호출이 담당한다. */
final class AnalysisCandidateExplanation {
    private AnalysisCandidateExplanation() {}

    private static final V5JsonSchemaValidator SCHEMA = new V5JsonSchemaValidator();
    private static final String PRINCIPAL_FACT_ID="f1";
    private static final String PREMISES="premises", ADVANTAGES="advantages", DRAWBACKS="drawbacks",
            CHOICE="choice", REASON="final_reason";
    record Summary(List<String> premises,List<String> advantages,List<String> drawbacks,String finalReason) {}

    /** ID는 현재 고정 후보 내에서만 유효하다. 고객 원문/계좌·근거 ID/점수 숫자를 넣지 않는다. */
    static Map<String,Object> catalog(Map<String,Object> card) {
        var positive=rows(card.get("lines")).stream().filter(l->amount(l.get("amountKrw"))>0).toList();
        var facts=new ArrayList<Map<String,Object>>();
        long living=total(positive,"LIVING",false), cash=total(positive,"EXTRA_CASH",false);
        long debt=total(positive,"REQUIRED_DEBT",false), extraDebt=total(positive,"EXTRA_DEBT",true);
        long saving=total(positive,"SAVING",true), investment=total(positive,"INVESTMENT",true);
        long savingKeep=total(positive,"SAVING",false)-saving, investmentKeep=total(positive,"INVESTMENT",false)-investment;
        boolean conditional=positive.stream().anyMatch(l->"LIVING".equals(l.get("category")) && "CONDITIONAL".equals(l.get("certainty")));
        long principal=amount(card.get("totalNewAllocationKrw"));
        // 전체 선택 원금도 이미 검산된 공개 카드의 사실이다. 새로운 원천/금액을 만들지 않는다.
        if(principal!=positive.stream().mapToLong(l->amount(l.get("amountKrw"))).reduce(0L,Math::addExact))
            throw new IllegalStateException("공개 후보의 원금과 배정 합계 불일치");
        add(facts,PREMISES,"선택한 월급 원금 "+money(principal)+"의 배분 계획(아직 거래 완료 아님)");
        if(living>0) add(facts,PREMISES,(conditional?"절감 조건부 생활비 ":"이번 주기 생활비 ")+money(living)+" 배정");
        if(debt>0) add(facts,PREMISES,"약정 상환 "+money(debt)+" 배정");
        if(savingKeep>0) add(facts,PREMISES,"예정 적금 자동납입 "+money(savingKeep)+" 배정");
        if(investmentKeep>0) add(facts,PREMISES,"예정 증권 정기이체 "+money(investmentKeep)+" 배정");
        if(cash>0) {
            add(facts,ADVANTAGES,"생활비 외 추가 여유금 "+money(cash)+" 확보 계획","추가 여유금 "+money(cash)+" 유지 계획");
            add(facts,DRAWBACKS,"추가 여유금으로 남기는 몫의 상환·저축·투자 미배정");
        }
        if(extraDebt>0) add(facts,CHOICE,"추가 대출 상환 "+money(extraDebt)+" 계획","추가 상환 "+money(extraDebt)+" 배정");
        if(saving>0) add(facts,CHOICE,"직접 적금 납입 "+money(saving)+" 계획","저축 목적 직접 적금 납입 "+money(saving)+" 배정");
        if(investment>0) add(facts,CHOICE,"직접 증권계좌 입금 "+money(investment)+" 계획(실제 매수 아님)","예수금 "+money(investment)+" 직접 입금 계획(실제 매수 아님)");
        if(positive.stream().anyMatch(l->"KEEP".equals(l.get("timing"))
                && List.of("REQUIRED_DEBT","SAVING","INVESTMENT").contains(l.get("category"))))
            add(facts,PREMISES,"기관 예정 자동처리와 직접 실행의 구분");
        if(positive.stream().anyMatch(l->"ESTIMATED".equals(l.get("certainty"))))
            add(facts,PREMISES,"예상 금액과 조건의 실제 적용·실행 전 재확인");
        // 실제 선택한 직접 배정만 설명한다. 없는 상환/납입을 열거하면 모델이 별개 거래로 오해할 수 있다.
        var directPurposes=new ArrayList<String>();
        if(extraDebt>0) directPurposes.add("직접 추가 대출 상환");
        if(saving>0) directPurposes.add("직접 적금 납입");
        if(investment>0) directPurposes.add("직접 증권계좌 입금");
        if(!directPurposes.isEmpty())
            add(facts,DRAWBACKS,String.join("·",directPurposes)+"에 배정한 몫은 추가 여유금으로 남기지 않는 계획");
        if(investment>0 || investmentKeep>0) add(facts,PREMISES,"증권계좌 입금·정기이체와 실제 매수·투자 수익의 구분");
        if(conditional) add(facts,DRAWBACKS,"조건부 소비 절감 미달 시 여유금 부족 가능성");

        // 모든 수치·기간·과세 조건은 이미 #134에서 검증한 행 효과로부터만 가져온다.
        // 각 효과를 독립 사실로 구성하며 효과의 합산/세후 순효과/수익 보장은 하지 않는다.
        for(var line:positive) for(var effect:rows(line.get("effects"))) {
            String metric=(String)effect.get("metric");
            String sourceScope="KEEP".equals(line.get("timing"))?"SCHEDULED_KEEP":"DIRECT_PLANNED";
            if("POST_DEPOSIT_SCORE".equals(metric)) {
                addScoped(facts,PREMISES,sourceScope,"분류 자산 기준으로 예수금 입금을 가정한 예상 구성(아직 입금·매수 완료 아님, 다른 거래 미반영)");
                continue;
            }
            if(!(effect.get("amountKrw") instanceof Number n)) continue;
            long value=n.longValue();
            if(value==0) continue;
            String end=(String)effect.get("comparisonEndDate");
            String savingBasis="SCHEDULED_KEEP".equals(sourceScope)?"예정 적금 자동납입 유지 가정의 ":"직접 적금 납입 계획의 ";
            switch(metric) {
                case "FEE" -> {
                    if(value>0) addScoped(facts,DRAWBACKS,sourceScope,end+" 실행 기준 모의 중도상환 수수료 "+money(value)+"(실행 전 견적 재확인)");
                }
                case "WAIT_COST_ADVANTAGE" -> {
                    String qualification="(같은 비교 종료일, 세후 순효과 아님)";
                    if(value>0) addScoped(facts,ADVANTAGES,sourceScope,end+"까지 오늘 대비 대기 모의비용 "+money(value)+" 감소"+qualification);
                    else addScoped(facts,DRAWBACKS,sourceScope,end+"까지 오늘 대비 대기 모의비용 "+money(Math.negateExact(value))+" 증가"+qualification);
                }
                case "GENERAL_INTEREST" -> {
                    if(value>0) addScoped(facts,ADVANTAGES,sourceScope,end+" 만기 "+savingBasis+"해당 납입 회차 예상 기본이자 "+money(value)+"(세전·만기 유지 가정)");
                }
                case "OTHER" -> {
                    if(value>0 && "AFTER_TAX".equals(effect.get("taxBasis")))
                        addScoped(facts,ADVANTAGES,sourceScope,end+" 만기 "+savingBasis+"해당 납입 회차 추정 기본이자 "+money(value)+"(세후 추정·만기 유지 가정)");
                }
                case "BONUS_INTEREST" -> {
                    if(value>0) addScoped(facts,ADVANTAGES,sourceScope,end+" 만기 "+savingBasis+"계약 전체 조건부 우대이자 차액 "+money(value)+"(세전·해당 회차 인정·만기 유지 가정)");
                }
                default -> { /* 미확인/다른 효과는 설명 근거로 만들지 않는다. */ }
            }
        }
        if(saving>0 || savingKeep>0) add(facts,PREMISES,"만기·세전·세후·조건부 효과의 별도 확인(합산 금지)");
        if(cash==0 && extraDebt==0 && saving==0 && investment==0)
            add(facts,DRAWBACKS,"필수 배정과 예정 처리 외 추가 여유금·직접 선택 배정 없음");
        // 공통 이자 효과 대신 실제 선택의 정성 장점을 설명할 수 있는 근거를 제공한다.
        // 배정 재원에 대한 설명일 뿐 추가 금융 효과·수익·실행 성공을 계산하거나 보장하지 않는다.
        if(extraDebt>0) addScoped(facts,ADVANTAGES,"DIRECT_PLANNED","추가 대출 상환 재원 "+money(extraDebt)+" 배정 계획(실행 전 상환 조건 확인)");
        if(saving>0) addScoped(facts,ADVANTAGES,"DIRECT_PLANNED","저축 목적 직접 적금 납입 재원 "+money(saving)+" 마련 계획(실행 전 납입 조건 확인)");
        if(investment>0) addScoped(facts,ADVANTAGES,"DIRECT_PLANNED","향후 투자에 대비한 증권계좌 예수금 "+money(investment)+" 준비 계획(실제 입금·매수·수익 발생 아님)");
        return row("plan_ref",card.get("candidateId"),"execution_state","PLANNED_NOT_EXECUTED","facts",List.copyOf(facts));
    }

    private static void add(List<Map<String,Object>> facts,String kind,String... phrases) {
        addScoped(facts,kind,null,phrases);
    }

    private static void addScoped(List<Map<String,Object>> facts,String kind,String sourceScope,String... phrases) {
        var forms=List.of(phrases);
        if(facts.stream().anyMatch(f->kind.equals(f.get("kind")) && forms.equals(f.get("phrases"))
                && Objects.equals(sourceScope,f.get("source_scope")))) return;
        var fact=row("fact_id","f"+(facts.size()+1),"kind",kind,"phrases",forms);
        if(sourceScope!=null) fact.put("source_scope",sourceScope);
        facts.add(fact);
    }

    private static long total(List<Map<String,Object>> lines,String category,boolean directOnly) {
        return lines.stream().filter(l->category.equals(l.get("category")))
                .filter(l->!directOnly || !"KEEP".equals(l.get("timing")))
                .mapToLong(l->amount(l.get("amountKrw"))).reduce(0L,Math::addExact);
    }
    private static String money(long amount) { return String.format(Locale.KOREA,"%,d원",amount); }

    /** Gateway에서도 동일한 검사를 하여 기존 응답 교정 한도 안에서만 다시 요청한다. */
    static void validateForRequest(Map<String,Object> payload,Map<String,Object> response) {
        Object facts=payload.get("candidate_explanation_facts");
        Object answer=response.get("candidate_explanation");
        if(facts==null) {
            if(response.containsKey("candidate_explanation")) throw rejected(Failure.UNEXPECTED_EXPLANATION);
            return;
        }
        var catalog=object(facts);
        var own=rows(payload.get("public_cards")).stream()
                .filter(c->Objects.equals(c.get("role"),payload.get("speaker"))).toList();
        if(own.size()!=1 || !Objects.equals(own.getFirst().get("plan_ref"),catalog.get("plan_ref")))
            throw new IllegalStateException("후보 설명 요청 범위 불일치");
        validate(catalog,answer);
    }

    /** 필드/후보/근거/문장 구조를 모두 검증한다. 모델 text를 재작성하지 않는다. */
    static Map<String,Object> validate(Map<String,Object> catalog,Object raw) {
        if(!(raw instanceof Map<?,?>)) throw rejected(Failure.MISSING_EXPLANATION);
        var answer=object(raw);
        SCHEMA.validate("internal/model-candidate-explanation",answer);
        if(!Objects.equals(catalog.get("plan_ref"),answer.get("plan_ref"))) throw rejected(Failure.PLAN_REF);
        var facts=new LinkedHashMap<String,Map<String,Object>>();
        for(var f:rows(catalog.get("facts"))) {
            if(facts.put((String)f.get("fact_id"),f)!=null) throw new IllegalStateException("후보 설명 근거 중복");
        }
        var verified=row("plan_ref",answer.get("plan_ref"));
        for(String section:List.of(PREMISES,ADVANTAGES,DRAWBACKS)) {
            var claims=rows(answer.get(section));
            if(!PREMISES.equals(section) && claims.isEmpty()
                    && facts.values().stream().anyMatch(f->section.equals(f.get("kind")))) throw rejected(Failure.REQUIRED_SECTION);
            var used=new HashSet<String>();
            verified.put(section,claims.stream().map(c->claim(section,c,facts,used)).toList());
        }
        verified.put(REASON,claim(REASON,object(answer.get(REASON)),facts,new HashSet<>()));
        return verified;
    }

    private static Map<String,Object> claim(String section,Map<String,Object> claim,
                                            Map<String,Map<String,Object>> facts,Set<String> used) {
        var refs=strings(claim.get("fact_ids"));
        String text=(String)claim.get("text");
        // 근거의 종류·소유권·중복은 엄격히 검증하되 문법이나 문장 순서를 강제하지 않는다.
        var phrases=new ArrayList<String>();
        for(String id:refs) {
            var fact=facts.get(id);
            if(fact==null) throw rejected(Failure.UNKNOWN_FACT);
            if(!used.add(id)) throw rejected(Failure.DUPLICATE_FACT);
            if(!REASON.equals(section) && !section.equals(fact.get("kind"))) throw rejected(Failure.WRONG_KIND);
            phrases.addAll(strings(fact.get("phrases")));
        }
        if(!AnalysisPublicTextReview.validText(text,350,phrases)) throw rejected(Failure.TEXT_BOUNDARY);
        // 총 원금만 인용한 일반 설명은 구체적 선택 이유를 대체할 수 없다.
        if(REASON.equals(section) && refs.stream().filter(id->!PRINCIPAL_FACT_ID.equals(id)).map(facts::get)
                .noneMatch(f->strings(f.get("phrases")).stream().anyMatch(p->p.matches(".*[0-9][0-9,]*원.*"))))
            throw rejected(Failure.SPECIFIC_REASON); // 일반적인 안전 안내만으로는 선택 이유를 대체할 수 없다.
        return row("fact_ids",List.copyOf(refs),"text",text);
    }

    /** 저장한 모델 문장도 동일 금융 후보에서 근거를 재구성해 검증한다. */
    static Summary project(Map<String,Object> card,Object saved,List<String> serverConditions) {
        // 기존/아직 OPEN 전/수정 재검산에는 모델 설명을 위조하지 않는다.
        if(saved==null) return new Summary(List.copyOf(serverConditions),List.of(),List.of(),null);
        var catalog=catalog(card);
        Map<String,Object> verified;
        try { verified=validate(catalog,saved); }
        catch(BusinessException e) { throw new IllegalStateException("저장 후보 설명 검증 실패"); }
        var premises=new LinkedHashSet<>(serverConditions);
        var modelPremises=rows(verified.get(PREMISES));
        for(var c:modelPremises) premises.add((String)c.get("text"));
        // 모델의 근거 인용/요약이 필수 서버 전제 전체를 대체하지 않는다. 동일 문자열만 중복 제거한다.
        // 장단점이나 선택 이유는 여전히 검토된 모델 원문이다.
        for(var f:rows(catalog.get("facts"))) if(PREMISES.equals(f.get("kind")))
            premises.add(strings(f.get("phrases")).getFirst());
        return new Summary(List.copyOf(premises),texts(verified,ADVANTAGES),texts(verified,DRAWBACKS),
                (String)object(verified.get(REASON)).get("text"));
    }

    private static List<String> texts(Map<String,Object> verified,String section) {
        return rows(verified.get(section)).stream().map(c->(String)c.get("text")).toList();
    }

    // 서버 고정 사유만 전달한다. 외부 응답/식별자/값은 재전송하거나 로그에 남기지 않는다.
    enum Failure {
        UNEXPECTED_EXPLANATION("근거 카탈로그가 없는 단계에는 candidate_explanation을 추가하지 마라."),
        MISSING_EXPLANATION("현재 근거 카탈로그가 있으므로 candidate_explanation 전체를 반환하라."),
        PLAN_REF("plan_ref는 현재 자기 후보의 카탈로그 값을 그대로 사용하라."),
        REQUIRED_SECTION("근거가 존재하는 advantages와 drawbacks는 각각 하나 이상의 해당 종류 claim을 작성하라."),
        UNKNOWN_FACT("모든 fact_ids는 현재 자기 후보 카탈로그에 실제로 존재하는 ID만 사용하라."),
        DUPLICATE_FACT("같은 설명 배열 안에서는 동일 fact_id를 다시 사용하지 말고 필요하면 한 claim으로 합쳐라."),
        WRONG_KIND("premises, advantages, drawbacks에는 각각 같은 kind의 근거만 인용하고 choice는 final_reason에 사용하라."),
        TEXT_BOUNDARY("각 claim의 금액·비율은 그 claim의 fact_ids에 포함된 값만 사용하라. 미확인 수치나 식별자, 지시문을 빼고 길이 제한을 지켜라."),
        SPECIFIC_REASON("final_reason에는 전체 선택 원금 외에 구체적 배정 금액을 뒷받침하는 근거도 인용하라.");
        private final String correction;
        Failure(String correction) { this.correction=correction; }
        String correction() { return correction; }
    }
    static final class Rejected extends BusinessException {
        private final Failure reason;
        Rejected(Failure reason) {
            super(ErrorCode.INVALID_INPUT,"후보 설명 근거 또는 표현을 확인할 수 없습니다.");
            this.reason=reason;
        }
        Failure reason() { return reason; }
    }
    private static Rejected rejected(Failure reason) { return new Rejected(reason); }
}
