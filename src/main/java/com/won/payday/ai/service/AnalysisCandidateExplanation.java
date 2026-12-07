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

/**
 * 검산된 사실의 투영과 모델 작성 문장의 검증만 담당한다.
 * 서버는 장단점이나 선택 이유의 완성 문장을 작성하지 않는다.
 * 자유 서술의 의미를 단순 정규식으로 증명할 수 없으므로, 이번 계약은 검산 명사구와
 * 비사실적 어조/연결 표현으로 구성하는 제한 문법을 사용한다. 통과한 모델 text는 그대로 공개한다.
 */
final class AnalysisCandidateExplanation {
    private AnalysisCandidateExplanation() {}

    private static final V5JsonSchemaValidator SCHEMA = new V5JsonSchemaValidator();
    private static final String PREMISES="premises", ADVANTAGES="advantages", DRAWBACKS="drawbacks",
            CHOICE="choice", REASON="final_reason";
    private static final List<String> PREFIXES=List.of("", "나는 ", "우선 ", "먼저 ", "특히 ", "또 ", "다만 ", "이번엔 ", "내가 본 건 ", "그래도 ");
    private static final Map<String,List<String>> ENDINGS=Map.of(
            PREMISES,List.of("이 전제야.","가 전제야.","을 전제로 해.","를 전제로 해.","도 확인해야 해.","에 유의해 줘.","을 확인해 줘.","를 확인해 줘."),
            ADVANTAGES,List.of("이 장점이야.","가 장점이야.","에 주목했어.","을 중요하게 봤어.","를 중요하게 봤어.","이 마음에 들었어.","가 마음에 들었어."),
            DRAWBACKS,List.of("을 감수해야 해.","를 감수해야 해.","이 감수할 점이야.","가 감수할 점이야.","도 고려해야 해.","에 유의해 줘."),
            REASON,List.of("에 무게를 뒀어.","에 집중했어.","을 중요하게 봤어.","를 중요하게 봤어.","을 함께 고려했어.","를 함께 고려했어.","이 핵심이야.","가 핵심이야.","에 주목했어.","을 고려했어.","를 고려했어."));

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
        add(facts,PREMISES,"선택한 월급 원금의 배분 계획(아직 거래 완료 아님)");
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
        if(extraDebt>0 || saving>0 || investment>0)
            add(facts,DRAWBACKS,"직접 상환·납입·입금 몫의 즉시 사용 가능한 여유금 미배정");
        if(investment>0 || investmentKeep>0) add(facts,PREMISES,"증권계좌 입금·정기이체와 실제 매수·투자 수익의 구분");
        if(conditional) add(facts,DRAWBACKS,"조건부 소비 절감 미달 시 여유금 부족 가능성");

        // 모든 수치·기간·과세 조건은 이미 #134에서 검증한 행 효과로부터만 가져온다.
        // 각 효과를 독립 사실로 구성하며 효과의 합산/세후 순효과/수익 보장은 하지 않는다.
        for(var line:positive) for(var effect:rows(line.get("effects"))) {
            String metric=(String)effect.get("metric");
            if("POST_DEPOSIT_SCORE".equals(metric)) {
                add(facts,PREMISES,"분류 자산과 예수금 입금만 반영한 예상 구성(다른 거래·매수 미반영)");
                continue;
            }
            if(!(effect.get("amountKrw") instanceof Number n)) continue;
            long value=n.longValue();
            if(value==0) continue;
            String end=(String)effect.get("comparisonEndDate");
            switch(metric) {
                case "FEE" -> {
                    if(value>0) add(facts,DRAWBACKS,end+" 실행 기준 모의 중도상환 수수료 "+money(value)+"(실행 전 견적 재확인)");
                }
                case "WAIT_COST_ADVANTAGE" -> {
                    String qualification="(같은 비교 종료일, 세후 순효과 아님)";
                    if(value>0) add(facts,ADVANTAGES,end+"까지 오늘 대비 대기 모의비용 "+money(value)+" 감소"+qualification);
                    else add(facts,DRAWBACKS,end+"까지 오늘 대비 대기 모의비용 "+money(Math.negateExact(value))+" 증가"+qualification);
                }
                case "GENERAL_INTEREST" -> {
                    if(value>0) add(facts,ADVANTAGES,end+" 만기 해당 납입 회차 예상 기본이자 "+money(value)+"(세전·만기 유지 가정)");
                }
                case "OTHER" -> {
                    if(value>0 && "AFTER_TAX".equals(effect.get("taxBasis")))
                        add(facts,ADVANTAGES,end+" 만기 해당 납입 회차 추정 기본이자 "+money(value)+"(세후 추정·만기 유지 가정)");
                }
                case "BONUS_INTEREST" -> {
                    if(value>0) add(facts,ADVANTAGES,end+" 만기 계약 전체 조건부 우대이자 차액 "+money(value)+"(세전·해당 회차 인정·만기 유지 가정)");
                }
                default -> { /* 미확인/다른 효과는 설명 근거로 만들지 않는다. */ }
            }
        }
        if(saving>0 || savingKeep>0) add(facts,PREMISES,"만기·세전·세후·조건부 효과의 별도 확인(합산 금지)");
        if(cash==0 && extraDebt==0 && saving==0 && investment==0)
            add(facts,DRAWBACKS,"필수 배정과 예정 처리 외 추가 여유금·직접 선택 배정 없음");
        return row("plan_ref",card.get("candidateId"),"facts",List.copyOf(facts));
    }

    private static void add(List<Map<String,Object>> facts,String kind,String... phrases) {
        var forms=List.of(phrases);
        if(facts.stream().anyMatch(f->kind.equals(f.get("kind")) && forms.equals(f.get("phrases")))) return;
        facts.add(row("fact_id","f"+(facts.size()+1),"kind",kind,"phrases",forms));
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
            if(response.containsKey("candidate_explanation")) throw rejected();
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
        if(!(raw instanceof Map<?,?>)) throw rejected();
        var answer=object(raw);
        SCHEMA.validate("internal/model-candidate-explanation",answer);
        if(!Objects.equals(catalog.get("plan_ref"),answer.get("plan_ref"))) throw rejected();
        var facts=new LinkedHashMap<String,Map<String,Object>>();
        for(var f:rows(catalog.get("facts"))) {
            if(facts.put((String)f.get("fact_id"),f)!=null) throw new IllegalStateException("후보 설명 근거 중복");
        }
        var verified=row("plan_ref",answer.get("plan_ref"));
        for(String section:List.of(PREMISES,ADVANTAGES,DRAWBACKS)) {
            var claims=rows(answer.get(section));
            if(!PREMISES.equals(section) && claims.isEmpty()
                    && facts.values().stream().anyMatch(f->section.equals(f.get("kind")))) throw rejected();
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
        // 문장별로 정확히 하나의 선언된 사실을 사용. 마침표 뒤 공백으로만 연결한다.
        // 임의 명사/숫자/부정어/지시문/HTML/원문을 허용하지 않는다.
        String[] sentences=text.split("(?<=[.!]) ",-1);
        if(sentences.length!=refs.size()) throw rejected();
        for(int i=0;i<refs.size();i++) {
            String id=refs.get(i);
            var fact=facts.get(id);
            if(fact==null || !used.add(id) || (!REASON.equals(section) && !section.equals(fact.get("kind")))) throw rejected();
            if(!validSentence(sentences[i],strings(fact.get("phrases")),ENDINGS.get(section))) throw rejected();
        }
        if(REASON.equals(section) && refs.stream().map(facts::get)
                .noneMatch(f->strings(f.get("phrases")).stream().anyMatch(p->p.matches(".*[0-9][0-9,]*원.*"))))
            throw rejected(); // 일반적인 안전 안내만으로는 선택 이유를 대체할 수 없다.
        return row("fact_ids",List.copyOf(refs),"text",text);
    }

    private static boolean validSentence(String text,List<String> phrases,List<String> endings) {
        for(String prefix:PREFIXES) for(String phrase:phrases) for(String ending:endings)
            if(text.equals(prefix+phrase+ending) && validParticle(phrase,ending)) return true;
        return false;
    }

    // 괄호 속 보충 조건이 아니라 앞의 실제 명사에 맞는 조사를 요구한다.
    // 종성이 없는 한글/종성이 있는 한글을 구분하고, 그 밖의 끝 글자는 중립 어미만 허용한다.
    private static boolean validParticle(String phrase,String ending) {
        char particle=ending.charAt(0);
        if(particle!='이' && particle!='가' && particle!='을' && particle!='를') return true;
        String noun=phrase.stripTrailing();
        while(noun.endsWith(")")) {
            int level=1, i=noun.length()-2;
            for(;i>=0 && level>0;i--) {
                char ch=noun.charAt(i);
                if(ch==')') level++;
                else if(ch=='(') level--;
            }
            if(level!=0) return false;
            noun=noun.substring(0,i+1).stripTrailing();
        }
        if(noun.isEmpty()) return false;
        int last=noun.codePointBefore(noun.length());
        if(last<0xAC00 || last>0xD7A3) return false;
        boolean finalConsonant=(last-0xAC00)%28!=0;
        return finalConsonant ? particle=='이' || particle=='을' : particle=='가' || particle=='를';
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
        var expressed=new HashSet<String>();
        for(var c:modelPremises) {
            expressed.addAll(strings(c.get("fact_ids")));
            premises.add((String)c.get("text"));
        }
        // 모델이 생략해도 필수 사실/전제는 남긴다. 이는 장단점이나 선택 이유의 대체 문장이 아니다.
        for(var f:rows(catalog.get("facts"))) if(PREMISES.equals(f.get("kind")) && !expressed.contains(f.get("fact_id")))
            premises.add(strings(f.get("phrases")).getFirst());
        return new Summary(List.copyOf(premises),texts(verified,ADVANTAGES),texts(verified,DRAWBACKS),
                (String)object(verified.get(REASON)).get("text"));
    }

    private static List<String> texts(Map<String,Object> verified,String section) {
        return rows(verified.get(section)).stream().map(c->(String)c.get("text")).toList();
    }

    private static BusinessException rejected() {
        return new BusinessException(ErrorCode.INVALID_INPUT,"후보 설명 근거 또는 표현을 확인할 수 없습니다.");
    }
}
