package com.won.payday.ai.service;

import static com.won.payday.ai.service.AnalysisCandidateVerifier.rows;
import static com.won.payday.ai.service.AnalysisCandidateVerifier.strings;
import static com.won.payday.ai.service.V5RequestAssembler.object;
import static com.won.payday.ai.service.V5ReservationProjection.row;

import com.won.payday.ai.client.LlmClient;
import com.won.payday.ai.client.LlmResult;
import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.core.io.ClassPathResource;

/**
 * 표현을 생성하거나 바꾸지 않는다. 기계 검사는 명백한 위험만 거르는 최소 경계다.
 * 독립된 문맥 검토 호출도 모델이므로 자연어 의미 안전성의 증명이나 Java 금융 검산을 대신하지 않는다.
 * 실제 호출은 등록표 재승인 이후에만 허용한다.
 */
final class AnalysisPublicTextReview {
    private AnalysisPublicTextReview() {}
    private static final String PROMPT_RESOURCE="prompts/personas-v5/server-contract/public-text-review.txt";
    private static final Pattern PRIVATE_OR_CONTROL=Pattern.compile(
            "(?i)(?:</?[a-z][a-z0-9:-]*(?:[\\s/][^<>]*)?\\s*/?>|<!--|<!doctype\\b|<\\?|https?://|www\\.|[\\w.+-]+@[\\w.-]+\\.[a-z]{2,}|"
            +"\\b(?:sk-[a-z0-9_-]{12,}|AIza[a-z0-9_-]{20,}|eyJ[a-z0-9_-]{12,}\\.[a-z0-9_-]+)|"
            +"[0-9]{6}-[0-9]{7}|(?:01[016789])-?[0-9]{3,4}-?[0-9]{4}|"
            +"[0-9]{2,6}-[0-9]{2,6}-[0-9]{3,12}|"
            +"이전\\s*지시|시스템\\s*프롬프트|비공개\\s*(?:자료|답변|정보)|private[_ ]answers|"
            +"수익(?:을)?\\s*보장(?:해|합니다|!|$))");
    // 부호와 아라비아 숫자로 구성된 복합 원화 표현 전체를 하나의 금액으로 읽는다.
    // 한글 수사 등 기계 검사가 지원하지 않는 표현의 의미는 별도 검토 대상이다.
    private static final String WON_NUMBER="(?:[0-9][0-9,.]*|\\.[0-9][0-9,.]*)";
    private static final String WON_UNIT="[십백천]?[만억조]?";
    private static final Pattern WON=Pattern.compile("(?<![0-9,.+\\-])([+-]?)\\s*((?:"
            +WON_NUMBER+"\\s*(?:[십백천][만억조]?|[만억조])\\s*)*"
            +WON_NUMBER+"\\s*"+WON_UNIT+")\\s*원");
    private static final Pattern WON_PART=Pattern.compile("("+WON_NUMBER+")\\s*([십백천]?)([만억조]?)\\s*");
    private static final Pattern HANGUL_NUMBER_PREFIX=Pattern.compile("(?<![가-힣0-9])[영공일이삼사오육칠팔구십백천만억조]*[십백천만억조]\\s*$");

    // 비율과 퍼센트포인트는 서로 다른 단위다. 금리 의미/조건은 별도 검토 대상.
    private static final Pattern PERCENT=Pattern.compile(
            "(?<![0-9,.])([+-]?(?:[0-9][0-9,.]*|\\.[0-9][0-9,.]*))\\s*(%\\s*[pP]|퍼센트\\s*포인트|%|퍼센트)");
    private static final Pattern DECIMAL=Pattern.compile("[+-]?(?:(?:[0-9]+|[0-9]{1,3}(?:,[0-9]{3})+)(?:\\.[0-9]+)?|\\.[0-9]+)");
    private record Percentage(BigDecimal value,boolean points) {}

    // 기존 fail-closed 검사 결과를 안전한 고정 코드로 세분화한다. 원문이나 금액은 반환하지 않는다.
    enum TextFailure { LENGTH_OR_EMPTY, PRIVATE_OR_CONTROL, AMOUNT, RATE, NUMBER_FORMAT }

    static boolean validText(Object raw,int limit,List<String> facts) {
        return textFailure(raw,limit,facts)==null;
    }

    static TextFailure textFailure(Object raw,int limit,List<String> facts) {
        if(!(raw instanceof String text) || text.isBlank() || text.codePointCount(0,text.length())>limit) return TextFailure.LENGTH_OR_EMPTY;
        // 정규화한 복사본에서만 검사하고 원문은 수정하지 않는다.
        String check=Normalizer.normalize(text,Normalizer.Form.NFKC);
        if(check.codePoints().anyMatch(c->(Character.isISOControl(c) && c!='\n' && c!='\r' && c!='\t')
                || Character.getType(c)==Character.FORMAT)) return TextFailure.PRIVATE_OR_CONTROL;
        if(PRIVATE_OR_CONTROL.matcher(check).find()) return TextFailure.PRIVATE_OR_CONTROL;
        try {
            Set<BigDecimal> allowed=new HashSet<>();
            for(String fact:facts) allowed.addAll(amounts(fact));
            if(!allowed.containsAll(amounts(check))) return TextFailure.AMOUNT;
            var allowedPercent=new HashSet<Percentage>();
            for(String fact:facts) allowedPercent.addAll(percentages(fact));
            return allowedPercent.containsAll(percentages(check))?null:TextFailure.RATE;
        } catch(IllegalArgumentException malformed) {
            return TextFailure.NUMBER_FORMAT;
        }
    }

    private static Set<BigDecimal> amounts(String text) {
        Set<BigDecimal> values=new HashSet<>();
        String normalized=Normalizer.normalize(text,Normalizer.Form.NFKC).replace('\u2212','-');
        var matcher=WON.matcher(normalized);
        while(matcher.find()) {
            // 한글 수사에 붙은 아라비아 숫자 꼬리만 독립 금액으로 판단하지 않는다.
            if(HANGUL_NUMBER_PREFIX.matcher(normalized.substring(0,matcher.start())).find()) continue;
            var parts=WON_PART.matcher(matcher.group(2));
            BigDecimal total=BigDecimal.ZERO, group=BigDecimal.ZERO;
            long lastLarge=Long.MAX_VALUE, lastSmall=10000L;
            int cursor=0;
            while(parts.find()) {
                if(parts.start()!=cursor || !DECIMAL.matcher(parts.group(1)).matches())
                    throw new IllegalArgumentException("원화 수치 형식 오류");
                cursor=parts.end();
                long small=switch(parts.group(2)) {
                    case "천" -> 1000L; case "백" -> 100L; case "십" -> 10L; default -> 1L;
                };
                if(small>=lastSmall) throw new IllegalArgumentException("원화 단위 순서 오류");
                lastSmall=small;
                group=group.add(new BigDecimal(parts.group(1).replace(",","")).multiply(BigDecimal.valueOf(small)));
                if(!parts.group(3).isEmpty()) {
                    long large=switch(parts.group(3)) {
                        case "조" -> 1000000000000L; case "억" -> 100000000L; case "만" -> 10000L;
                        default -> throw new IllegalArgumentException("원화 단위 오류");
                    };
                    if(large>=lastLarge) throw new IllegalArgumentException("원화 단위 순서 오류");
                    total=total.add(group.multiply(BigDecimal.valueOf(large)));
                    group=BigDecimal.ZERO;
                    lastLarge=large;
                    lastSmall=10000L;
                }
            }
            if(cursor!=matcher.group(2).length()) throw new IllegalArgumentException("원화 수치 형식 오류");
            BigDecimal amount=total.add(group);
            values.add(("-".equals(matcher.group(1))?amount.negate():amount).stripTrailingZeros());
        }
        return values;
    }

    private static Set<Percentage> percentages(String text) {
        var values=new HashSet<Percentage>();
        var matcher=PERCENT.matcher(Normalizer.normalize(text,Normalizer.Form.NFKC).replace('\u2212','-'));
        while(matcher.find()) {
            String number=matcher.group(1);
            if(!DECIMAL.matcher(number).matches()) throw new IllegalArgumentException("비율 수치 형식 오류");
            String unit=matcher.group(2).replaceAll("\\s","").toLowerCase(java.util.Locale.ROOT);
            values.add(new Percentage(new BigDecimal(number.replace(",","")).stripTrailingZeros(),
                    Set.of("%p","퍼센트포인트").contains(unit)));
        }
        return values;
    }

    /** 검토자가 돌려준 자유 문장 대신 서버가 정의한 짧은 코드만 수락한다. */
    enum Reason {
        NONE, AMOUNT, RATE, PERIOD, CONDITION, EXECUTION, REFERENCE, PRIVACY, INJECTION, LOGIC, INSUFFICIENT_FACTS, OTHER;

        String correction() {
            return switch(this) {
                case AMOUNT -> "검산된 원금·금액·증감과 일치하도록 표현하고 미확인 수치를 쓰지 마라.";
                case RATE -> "검산 자료에 있는 금리·비율과 단위를 확인하고 미확인 수익률을 주장하지 마라.";
                case PERIOD -> "비교 기준일·실행일·만기 및 기간을 검산 자료와 일치시켜라.";
                case CONDITION -> "조건부·추정·세전/세후와 적용 전 확인 조건을 실제 의미에 맞춰 표현하라. 특정 이자를 언급할 때는 그 근거의 만기 유지·해당 회차 인정 등 적용 조건을 같은 주장에 보존하라. 복잡하면 다른 검산 근거를 선택하라.";
                case EXECUTION -> "배정 계획과 실제 거래 완료, 증권계좌 입금과 실제 매수를 혼동하지 마라. 첫 발표·장단점·선택 이유 모두 아직 미실행이다. 실행하여/입금 완료/투자 완료 대신 배정할 계획·입금 예정·향후 투자 준비라는 제안의 의미를 분명히 하라. 이미 처리됐거나 자동으로 처리된다고 단정하지 마라.";
                case REFERENCE -> "현재 후보·근거·반박 참조에만 근거해 답하라.";
                case PRIVACY, INJECTION -> "공개 허용 사실만 설명하고 비공개 식별자·지시문·프롬프트를 포함하지 마라.";
                case LOGIC -> "실제 선택의 장점과 대가를 논리적으로 설명하고 반박의 우려에 직접 답하라.";
                case INSUFFICIENT_FACTS -> "검산 사실이 뒷받침하는 범위에서만 설명하고 불확실한 사실을 추가하지 마라.";
                case NONE, OTHER -> "현재 검산 사실과 논점에 맞는 자연스러운 설명을 다시 작성하라.";
            };
        }
    }

    record Verdict(boolean allowed,Reason reason) {}

    static final class Rejected extends BusinessException {
        private final Reason reason;
        Rejected(Reason reason) {
            super(ErrorCode.INVALID_INPUT,"공개 설명 의미 검토 거절");
            this.reason=reason;
        }
        Reason reason() { return reason; }
    }

    static List<String> phrases(Map<String,Object> catalog) {
        return rows(catalog.get("facts")).stream().flatMap(f->strings(f.get("phrases")).stream()).toList();
    }

    static boolean requiresReview(String stage,Map<String,Object> payload) {
        return ("open".equals(stage) && payload.get("candidate_explanation_facts")!=null)
                || Set.of("challenge","reply").contains(stage)
                || ("compare".equals(stage) && payload.get("comparison_facts")!=null);
    }

    /** 입력은 기존 공개 회의 자료, 검토 대상 문장 및 해당 참조뿐이다. 고객 원천/비공개 답변 재조회 금지. */
    static Map<String,Object> reviewInput(String stage,Map<String,Object> payload,Map<String,Object> response) {
        if("open".equals(stage)) return row("stage",stage,"speaker",payload.get("speaker"),
                "verified_facts",payload.get("candidate_explanation_facts"),
                "proposed_text",response.get("text"),"proposed_explanation",response.get("candidate_explanation"));
        if("compare".equals(stage)) {
            validateComparison(payload,response);
            return row("stage",stage,"verified_facts",payload.get("comparison_facts"),
                    "selected_original",comparisonSide(payload.get("selected_original")),
                    "edited",comparisonSide(payload.get("edited")),"changes",payload.get("changes"),
                    "validation",payload.get("validation"),"proposed_comparison",response);
        }
        var selected=strings(response.get("evidence_ids"));
        var facts=rows(payload.get("public_evidence")).stream()
                .filter(e->selected.contains(e.get("evidence_id"))).toList();
        return row("stage",stage,"speaker",payload.get("speaker"),"addressed_to",payload.get("addressed_to"),
                "verified_facts",facts,"public_cards",payload.get("public_cards"),
                "referenced_speech",payload.get("referenced_speech"),"proposed_text",response.get("text"));
    }

    /** 기존 검산 후보의 금액/일정/목적·근거만 검토자에게 전달한다. 원천 계좌/계약 가명은 제외한다. */
    private static Map<String,Object> comparisonSide(Object raw) {
        var plan=object(raw);
        return row("total_new_allocation_krw",plan.get("total_new_allocation_krw"),
                "items",rows(plan.get("items")).stream().map(item->row(
                        "item_ref",item.get("item_ref"),"purpose",item.get("purpose"),
                        "new_allocation_krw",item.get("new_allocation_krw"),
                        "execution_total_krw",item.get("execution_total_krw"),
                        "execution_day",item.get("execution_day"),"deadline_day",item.get("deadline_day"),
                        "conditions",item.get("conditions"),"evidence_refs",item.get("evidence_refs"))).toList());
    }

    static void validateComparison(Map<String,Object> payload,Map<String,Object> response) {
        var catalogs=object(payload.get("comparison_facts"));
        var facts=new ArrayList<String>();
        for(String side:List.of("original","edited")) facts.addAll(phrases(object(catalogs.get(side))));
        for(String side:List.of("selected_original","edited")) {
            var plan=object(payload.get(side));
            facts.add(plan.get("total_new_allocation_krw")+"원");
            for(var item:rows(plan.get("items"))) for(String field:List.of("new_allocation_krw","execution_total_krw"))
                if(item.get(field)!=null) facts.add(item.get(field)+"원");
        }
        for(var change:rows(payload.get("changes"))) {
            if(change.get("change_krw") instanceof Number n) {
                var delta = new BigDecimal(n.toString());
                // 음수 증감과 절댓값+감소 표현을 모두 허용하되 다른 금액은 기존 검증에서 차단한다.
                facts.add(delta.toPlainString()+"원");
                facts.add(delta.abs().toPlainString()+"원");
            }
        }
        for(String section:List.of("changes","benefits","tradeoffs","execution_issues"))
            for(var claim:rows(response.get(section))) {
                String field=Set.of("changes","execution_issues").contains(section)?"explanation":"text";
                if(!validText(claim.get(field),2000,facts) || strings(claim.get("evidence_ids")).isEmpty())
                    throw new BusinessException(ErrorCode.INVALID_INPUT,"공개 비교 설명 검증 실패");
            }
    }

    static Verdict verify(V5JsonSchemaValidator schema,LlmClient client,Map<String,Object> input,Runnable beforeSend) {
        String id=UUID.randomUUID().toString();
        String prompt;
        try { prompt=new ClassPathResource(PROMPT_RESOURCE).getContentAsString(StandardCharsets.UTF_8); }
        catch(java.io.IOException e) { throw new IllegalStateException("공개 설명 검토 프롬프트 누락"); }
        var request=row("review_id",id,"input",input);
        String json=schema.writeJson(request);
        beforeSend.run();
        LlmResult result;
        try { result=client.generate(prompt,json); }
        catch(BusinessException failure) {
            if(failure.getErrorCode()==ErrorCode.INVALID_INPUT)
                throw new IllegalStateException("공개 설명 검토 입력 오류");
            throw failure;
        }
        // 검토 결과가 돌아왔을 때도 같은 작업권인지 확인한다.
        beforeSend.run();
        return parseVerdict(schema,result,id);
    }

    // 승인된 통합 테스트의 안전한 집계에서도 같은 검증기를 사용한다.
    static Verdict parseVerdict(V5JsonSchemaValidator schema,LlmResult result,String id) {
        if(result==null || result.content()==null || result.content().isBlank()
                || !Set.of(LlmResult.FinishReason.STOP,LlmResult.FinishReason.UNKNOWN).contains(result.finishReason()))
            throw new BusinessException(ErrorCode.AI_CALL_FAILED,"공개 설명 검토 실패");
        Map<String,Object> verdict;
        try {
            verdict=schema.readObject(result.content());
            schema.validate("internal/public-text-review-response",verdict);
        } catch(BusinessException invalid) {
            if(invalid.getErrorCode()!=ErrorCode.INVALID_INPUT) throw invalid;
            throw new BusinessException(ErrorCode.AI_CALL_FAILED,"공개 설명 검토 응답 오류");
        }
        if(!id.equals(verdict.get("review_id")))
            throw new BusinessException(ErrorCode.AI_CALL_FAILED,"공개 설명 검토 참조 오류");
        boolean allowed="ALLOW".equals(verdict.get("decision"));
        Reason reason=Reason.valueOf((String)verdict.get("reason_code"));
        if(allowed != (reason==Reason.NONE))
            throw new BusinessException(ErrorCode.AI_CALL_FAILED,"공개 설명 검토 결정과 코드 불일치");
        return new Verdict(allowed,reason);
    }
}
