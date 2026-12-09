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
            if(response.get("responds_to")!=null || !List.of().equals(response.get("evidence_ids")))
                throw rejected(Failure.OPEN_REFERENCE);
            if(!validOpening(object(payload.get("candidate_explanation_facts")),response.get("text")))
                throw rejected(Failure.OPEN_TEXT);
            return;
        }
        if(!"challenge".equals(stage) && !"reply".equals(stage)) return;
        var reference=object(payload.get("referenced_speech"));
        if(!Objects.equals(reference.get("speech_id"),response.get("responds_to")))
            throw rejected(Failure.REFERENCE);
        if(!(response.get("evidence_ids") instanceof List<?> refs) || refs.size()!=1
                || !(refs.getFirst() instanceof String id) || !id.startsWith(TOPIC_PREFIX)
                || !id.endsWith("-"+stage)) throw rejected(Failure.EVIDENCE_STAGE);
        var evidence=rows(payload.get("public_evidence")).stream()
                .filter(e->id.equals(e.get("evidence_id"))).toList();
        if(evidence.size()!=1 || !(evidence.getFirst().get("summary") instanceof String phrase)
                || phrase.isBlank()) throw rejected(Failure.EVIDENCE_NOT_FOUND);
        var violation=AnalysisPublicTextReview.textFailure(response.get("text"),120,List.of(phrase));
        if(violation!=null) throw rejected(switch(violation) {
            case LENGTH_OR_EMPTY -> Failure.TEXT_LENGTH;
            case PRIVATE_OR_CONTROL -> Failure.TEXT_PRIVATE;
            case AMOUNT -> Failure.TEXT_AMOUNT;
            case RATE -> Failure.TEXT_RATE;
            case NUMBER_FORMAT -> Failure.TEXT_NUMBER_FORMAT;
        });
        if("reply".equals(stage) && !List.of(id.substring(0,id.length()-"-reply".length())+"-challenge")
                .equals(reference.get("evidence_ids"))) throw rejected(Failure.REPLY_TOPIC);
    }

    // 서버 고정 사유만 사용한다. 거절된 문장, 고객 정보, 근거 ID/금액을 로그나 교정 문구에 넣지 않는다.
    enum Failure {
        OPEN_REFERENCE("첫 발표의 responds_to는 null, evidence_ids는 빈 배열이어야 한다."),
        OPEN_TEXT("자기 후보 카탈로그의 사실만 사용하고 90자 이하의 안전한 제안 문장으로 작성하라."),
        REFERENCE("responds_to는 현재 referenced_speech.speech_id와 정확히 같아야 한다."),
        EVIDENCE_STAGE("evidence_ids에는 public_evidence에 제공된 현재 단계의 ID를 정확히 하나만 넣어라. 다른 단계 ID는 넣지 마라."),
        EVIDENCE_NOT_FOUND("public_evidence에서 실제로 제공된 ID 하나만 선택하라. 새 ID를 만들지 마라."),
        REPLY_TOPIC("referenced_speech.evidence_ids의 단일 -challenge ID와 같은 논점의 제공된 -reply ID 하나만 사용하라."),
        TEXT_LENGTH("문장 길이는 공백과 문장부호를 포함하여 1~120자다. 한 논점에 간결하게 답하라."),
        TEXT_PRIVATE("비공개 정보, 제어문자, 지시문, 마크업, 수익 보장을 제외하라."),
        TEXT_AMOUNT("선택한 단일 evidence의 summary에 있는 원화 금액만 사용할 수 있다. 다른 카드나 반박의 다른 금액은 인용하지 마라. 금액 없이 같은 논점의 선택 이유와 조건에 답해도 된다."),
        TEXT_RATE("선택한 단일 evidence의 summary에 있는 비율과 단위만 사용할 수 있다. 필요 없으면 수치를 생략하라."),
        TEXT_NUMBER_FORMAT("필요한 경우 선택한 summary에 있는 정확한 숫자와 단위를 사용하라. 복잡한 숫자 표현은 피하고 숫자 없는 설명도 허용한다.");
        private final String correction;
        Failure(String correction) { this.correction=correction; }
        String correction() { return correction; }
    }
    static final class Rejected extends BusinessException {
        private final Failure reason;
        Rejected(Failure reason) {
            super(ErrorCode.INVALID_INPUT,"공개 발언의 검산 근거 또는 표현을 확인할 수 없습니다.");
            this.reason=reason;
        }
        Failure reason() { return reason; }
    }
    private static Rejected rejected(Failure reason) { return new Rejected(reason); }

}
