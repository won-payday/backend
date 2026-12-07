package com.won.payday.ai.service;

import static com.won.payday.ai.service.AnalysisCandidateVerifier.rows;
import static com.won.payday.ai.service.AnalysisCandidateVerifier.strings;
import static com.won.payday.ai.service.V5RequestAssembler.object;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 검산 사실을 사용하는 모델 작성 발언의 공개 경계. 모델 문장을 대체하거나 새 금융 사실을 만들지 않는다. */
final class AnalysisMeetingSpeech {
    private AnalysisMeetingSpeech() {}

    static final String TOPIC_PREFIX="opinion-v3-";
    /** 기계적 길이/위험/명시 금액 경계. 접두사·어미·조사·명사구를 강제하지 않는다. */
    static boolean matches(String stage,Object raw,String phrase) {
        return java.util.Set.of("open","challenge","reply").contains(stage)
                && !phrase.isBlank()
                && AnalysisPublicTextReview.validText(raw,"open".equals(stage)?90:120,List.of(phrase));
    }

    static boolean validOpening(Map<String,Object> catalog,Object text) {
        var facts=AnalysisPublicTextReview.phrases(catalog);
        return facts.stream().anyMatch(phrase->phrase.matches(".*[0-9][0-9,]*원.*"))
                && AnalysisPublicTextReview.validText(text,90,facts);
    }

    /** OPEN은 자기 후보 목록만 사용한다. 의견은 같은 쌍/논점의 해당 단계 ID 하나에 정확히 결합한다. */
    static void validateForRequest(String stage,Map<String,Object> payload,Map<String,Object> response) {
        if("open".equals(stage)) {
            if(payload.get("candidate_explanation_facts")==null) return; // 이전 형식 검사 전용 요청
            if(response.get("responds_to")!=null || !List.of().equals(response.get("evidence_ids"))
                    || !validOpening(object(payload.get("candidate_explanation_facts")),response.get("text")))
                throw rejected();
            return;
        }
        if(!"challenge".equals(stage) && !"reply".equals(stage)) return;
        var reference=object(payload.get("referenced_speech"));
        if(!Objects.equals(reference.get("speech_id"),response.get("responds_to"))
                || !(response.get("evidence_ids") instanceof List<?> refs) || refs.size()!=1
                || !(refs.getFirst() instanceof String id) || !id.startsWith(TOPIC_PREFIX)
                || !id.endsWith("-"+stage)) throw rejected();
        var evidence=rows(payload.get("public_evidence")).stream()
                .filter(e->id.equals(e.get("evidence_id"))).toList();
        if(evidence.size()!=1 || !(evidence.getFirst().get("summary") instanceof String phrase)
                || !matches(stage,response.get("text"),phrase)) throw rejected();
        if("reply".equals(stage) && !List.of(id.substring(0,id.length()-"-reply".length())+"-challenge")
                .equals(reference.get("evidence_ids"))) throw rejected();
    }

    private static BusinessException rejected() {
        return new BusinessException(ErrorCode.INVALID_INPUT,"공개 발언의 검산 근거 또는 표현을 확인할 수 없습니다.");
    }
}
