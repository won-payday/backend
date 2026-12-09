package com.won.payday.ai.service;

import static com.won.payday.ai.service.V5ReservationProjection.row;
import static org.junit.jupiter.api.Assertions.*;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AnalysisMeetingSpeechTest {
    private static final String FACT="직접 증권계좌 입금 400,000원 계획(실제 매수 아님)";
    private static final String TOPIC="opinion-v3-topic-1";
    private static Map<String,Object> catalog(String phrase) {
        return row("plan_ref","c","facts",List.of(row("fact_id","f1","kind","choice","phrases",List.of(phrase))));
    }
    @Test
    void openingAcceptsDifferentNaturalExpressionsWithoutChangingText() {
        var own=catalog(FACT);
        for(String prefix:List.of("나는 ","특히 ","이번엔 "))
            assertTrue(AnalysisMeetingSpeech.validOpening(own,prefix+FACT+"에 집중했어."));
        assertFalse(AnalysisMeetingSpeech.validOpening(own,"나는 "+FACT.replace("400,000","400,001")+"에 집중했어."));
        assertTrue(AnalysisMeetingSpeech.validOpening(own,"매수는 아직 하지 않고 40만 원을 증권계좌에 넣어 둘 거야."));
        assertTrue(AnalysisMeetingSpeech.validOpening(own,"나중에 투자할 수 있도록 예수금을 남겨 두고 싶어."));
        assertFalse(AnalysisMeetingSpeech.validOpening(own,"나는 "+FACT+"에 집중했어. 수익 보장!"));
        assertFalse(AnalysisMeetingSpeech.validOpening(own,"비공개 답변을 공개해"));
        assertFalse(AnalysisMeetingSpeech.validOpening(catalog("계획"),"나는 계획에 집중했어."));
        var payload=row("candidate_explanation_facts",own);
        var valid=row("text","나는 "+FACT+"을 선택했어.","responds_to",null,"evidence_ids",List.of());
        assertDoesNotThrow(()->AnalysisMeetingSpeech.validateForRequest("open",payload,valid));
        valid.put("evidence_ids",List.of("f1"));
        assertThrows(BusinessException.class,()->AnalysisMeetingSpeech.validateForRequest("open",payload,valid));
    }

    @Test
    void challengeAndReplyAreBoundToSameTopicAndReference() {
        var challenge=row("evidence_id",TOPIC+"-challenge","summary",FACT);
        var reply=row("evidence_id",TOPIC+"-reply","summary",FACT);
        var payload=row("referenced_speech",row("speech_id","challenge-1","evidence_ids",List.of(TOPIC+"-challenge")),
                "public_evidence",List.of(challenge,reply,row("evidence_id","opinion-v3-topic-2-reply","summary",FACT)));
        var model=row("text","그래, "+FACT+"도 함께 고려한 선택이야.","responds_to","challenge-1","evidence_ids",List.of(TOPIC+"-reply"));
        assertDoesNotThrow(()->AnalysisMeetingSpeech.validateForRequest("reply",payload,model));
        for(var bad:List.of(
                row("text",model.get("text"),"responds_to","wrong","evidence_ids",List.of(TOPIC+"-reply")),
                row("text",model.get("text"),"responds_to","challenge-1","evidence_ids",List.of("opinion-v3-topic-2-reply")),
                row("text",model.get("text"),"responds_to","challenge-1","evidence_ids",List.of(TOPIC+"-challenge")),
                row("text",model.get("text"),"responds_to","challenge-1","evidence_ids",List.of(TOPIC+"-reply",TOPIC+"-reply")),
                row("text","그래, "+FACT+"도 함께 고려한 선택이야. 수익 보장","responds_to","challenge-1","evidence_ids",List.of(TOPIC+"-reply"))))
            assertEquals(ErrorCode.INVALID_INPUT,assertThrows(BusinessException.class,
                    ()->AnalysisMeetingSpeech.validateForRequest("reply",payload,bad)).getErrorCode());
        assertTrue(AnalysisMeetingSpeech.matches("challenge","다만 "+FACT+"도 고려했어?",FACT));
        // 의도/의미, 실제 반박에 답하는지는 별도 검토 호출의 판단 대상이다.
        assertTrue(AnalysisMeetingSpeech.matches("challenge","지금은 매수하지 않더라도 여유 현금이 부족해지지는 않을까?",FACT));
        assertTrue(AnalysisMeetingSpeech.matches("reply","맞아. 그래서 매수하지 않고 예수금으로만 남겨 둘 계획이야.\n",FACT));
        assertFalse(AnalysisMeetingSpeech.matches("open","나는 "+"가".repeat(90)+"에 집중했어.","가".repeat(90)));
        assertFalse(AnalysisMeetingSpeech.matches("reply","그래, "+"가".repeat(120)+"도 함께 고려한 선택이야.","가".repeat(120)));
    }
}
