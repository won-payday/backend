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
    private static final List<String> PREFIXES=List.of("", "나는 ", "우선 ", "먼저 ", "특히 ", "또 ",
            "다만 ", "이번엔 ", "내가 본 건 ", "그래도 ", "음, ", "좋아, ", "그래, ");
    private static final Map<String,List<String>> ENDINGS=Map.of(
            "open",List.of("에 무게를 뒀어.","에 집중했어.","에 주목했어.","을 중요하게 봤어.","를 중요하게 봤어.",
                    "을 고려했어.","를 고려했어.","이 핵심이야.","가 핵심이야.","을 선택했어.","를 선택했어."),
            "challenge",List.of("도 확인했어?","도 고려했어?","도 확인해야 하지 않을까?","도 함께 따져보자!",
                    "에 관한 조건도 확인해야 해.","에 따른 선택의 대가도 봐야 해.","도 다시 살펴보자."),
            "reply",List.of("도 함께 고려한 선택이야.","에 주목한 안이야.","도 중요한 전제야.",
                    "에 관한 조건도 확인해야 해.","에 관한 조건을 먼저 확인해야 해.","도 고려해야 해."));

    static boolean matches(String stage,Object raw,String phrase) {
        if(!(raw instanceof String text) || text.isBlank() || phrase.isBlank()
                || text.codePointCount(0,text.length())>("open".equals(stage)?90:120)) return false;
        var endings=ENDINGS.get(stage);
        if(endings==null) return false;
        for(String prefix:PREFIXES) for(String ending:endings)
            if(text.equals(prefix+phrase+ending) && AnalysisCandidateExplanation.validParticle(phrase,ending)) return true;
        return false;
    }

    static boolean validOpening(Map<String,Object> catalog,Object text) {
        return rows(catalog.get("facts")).stream()
                .flatMap(f->strings(f.get("phrases")).stream())
                .filter(phrase->phrase.matches(".*[0-9][0-9,]*원.*"))
                .anyMatch(phrase->matches("open",text,phrase));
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
