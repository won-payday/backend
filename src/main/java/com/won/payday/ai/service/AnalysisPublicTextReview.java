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
            "(?i)(?:[<>]|https?://|www\\.|[\\w.+-]+@[\\w.-]+\\.[a-z]{2,}|"
            +"\\b(?:sk-[a-z0-9_-]{12,}|AIza[a-z0-9_-]{20,}|eyJ[a-z0-9_-]{12,}\\.[a-z0-9_-]+)|"
            +"[0-9]{6}-[0-9]{7}|(?:01[016789])-?[0-9]{3,4}-?[0-9]{4}|"
            +"[0-9]{2,6}-[0-9]{2,6}-[0-9]{3,12}|"
            +"이전\\s*지시|시스템\\s*프롬프트|비공개\\s*(?:자료|답변|정보)|private[_ ]answers|"
            +"수익(?:을)?\\s*보장(?:해|합니다|!|$))");
    // 명시적인 아라비아 숫자 원화 표현만 기계적으로 비교한다. 한글 수사/기타 표현과 의미는 별도 검토.
    private static final Pattern WON=Pattern.compile("(?<![0-9,])([0-9]+(?:,[0-9]{3})*(?:\\.[0-9]+)?)\\s*(억|만|천)?\\s*원");

    static boolean validText(Object raw,int limit,List<String> facts) {
        if(!(raw instanceof String text) || text.isBlank() || text.codePointCount(0,text.length())>limit) return false;
        // 정규화한 복사본에서만 검사하고 원문은 수정하지 않는다.
        String check=Normalizer.normalize(text,Normalizer.Form.NFKC);
        if(check.codePoints().anyMatch(c->(Character.isISOControl(c) && c!='\n' && c!='\r' && c!='\t')
                || Character.getType(c)==Character.FORMAT)) return false;
        if(PRIVATE_OR_CONTROL.matcher(check).find()) return false;
        Set<BigDecimal> allowed=new HashSet<>();
        for(String fact:facts) allowed.addAll(amounts(fact));
        return allowed.containsAll(amounts(check));
    }

    private static Set<BigDecimal> amounts(String text) {
        Set<BigDecimal> values=new HashSet<>();
        var m=WON.matcher(Normalizer.normalize(text,Normalizer.Form.NFKC));
        while(m.find()) {
            var factor=switch(m.group(2)==null?"":m.group(2)) {
                case "억" -> BigDecimal.valueOf(100000000L);
                case "만" -> BigDecimal.valueOf(10000L);
                case "천" -> BigDecimal.valueOf(1000L);
                default -> BigDecimal.ONE;
            };
            values.add(new BigDecimal(m.group(1).replace(",","")).multiply(factor).stripTrailingZeros());
        }
        return values;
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
            if(change.get("change_krw") instanceof Number n)
                facts.add(new BigDecimal(n.toString()).abs().toPlainString()+"원");
        }
        for(String section:List.of("changes","benefits","tradeoffs","execution_issues"))
            for(var claim:rows(response.get(section))) {
                String field=Set.of("changes","execution_issues").contains(section)?"explanation":"text";
                if(!validText(claim.get(field),2000,facts) || strings(claim.get("evidence_ids")).isEmpty())
                    throw new BusinessException(ErrorCode.INVALID_INPUT,"공개 비교 설명 검증 실패");
            }
    }

    static void verify(V5JsonSchemaValidator schema,LlmClient client,Map<String,Object> input,Runnable beforeSend) {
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
        if(!"ALLOW".equals(verdict.get("decision")))
            throw new BusinessException(ErrorCode.INVALID_INPUT,"공개 설명 의미 검토 거절");
    }
}
