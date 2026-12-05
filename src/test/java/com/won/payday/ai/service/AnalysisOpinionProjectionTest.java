package com.won.payday.ai.service;

import static org.junit.jupiter.api.Assertions.*;
import static com.won.payday.ai.service.V5ReservationProjection.row;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 문장 계약만 검증하는 합성 공개 카드. 실제 고객·시연 검산값 아님. */
class AnalysisOpinionProjectionTest {
    private static Map<String,Object> line(String id,String category,String timing,String certainty,long amount) {
        return row("lineId",id,"category",category,"timing",timing,"certainty",certainty,"amountKrw",amount);
    }

    @Test
    @DisplayName("필수 생활비·약정·자동 납입을 빼고 역할별 실제 선택 항목만 논점으로 사용한다")
    void excludesMandatoryAndRanksByRole() {
        var card = row("totalNewAllocationKrw",1_300_000L,"lines",List.of(
                line("living","LIVING","KEEP","CONFIRMED",600_000),
                line("required","REQUIRED_DEBT","KEEP","CONFIRMED",100_000),
                line("scheduled","SAVING","KEEP","ESTIMATED",100_000),
                line("scheduled-invest","INVESTMENT","KEEP","CONFIRMED",100_000),
                line("cash","EXTRA_CASH","KEEP","CONFIRMED",100_000),
                line("debt","EXTRA_DEBT","NOW","ESTIMATED",100_000),
                line("saving","SAVING","WAIT","ESTIMATED",100_000),
                line("invest","INVESTMENT","NOW","ESTIMATED",100_000)));
        var pudding = AnalysisOpinionProjection.topics(card,"DOOJI","PUDDING");
        var wibee = AnalysisOpinionProjection.topics(card,"DOOJI","WIBEE");
        var dooji = AnalysisOpinionProjection.topics(card,"WIBEE","DOOJI");
        for(var topics : List.of(pudding,wibee,dooji)) {
            assertEquals(4,topics.size());
            assertTrue(topics.stream().noneMatch(t -> t.summary().contains("약정 상환")
                    || t.summary().contains("자동납입") || t.summary().contains("정기이체")
                    || t.summary().contains("생활비")));
        }
        assertTrue(pudding.getFirst().summary().contains("증권계좌 입금"));
        assertTrue(wibee.getFirst().summary().contains("추가 대출 상환"));
        assertTrue(dooji.getFirst().summary().contains("추가 여유금"));
        var p = pudding.stream().filter(t -> t.summary().contains("증권계좌")).findFirst().orElseThrow();
        var w = wibee.stream().filter(t -> t.summary().contains("증권계좌")).findFirst().orElseThrow();
        assertNotEquals(p.challenge(),w.challenge());
        assertNotEquals(p.reply(),w.reply());
        assertTrue(p.challenge().contains("생활비"));
        assertTrue(p.reply().contains("현금으로 남길 몫"));
        assertTrue(w.challenge().contains("이체 조건"));
        assertTrue(w.reply().contains("이체 조건"));
    }

    @Test
    @DisplayName("선택 항목이 없으면 허위 반박 대신 중립적 사실을 사용하고 절감 전제는 별도 논점이다")
    void noChoiceAndConditionalLiving() {
        var card = row("totalNewAllocationKrw",1_000L,"lines",List.of(
                line("living","LIVING","KEEP","CONFIRMED",1_000)));
        for(String role : List.of("PUDDING","WIBEE","DOOJI")) {
            String owner = "PUDDING".equals(role)?"DOOJI":"PUDDING";
            var neutral = AnalysisOpinionProjection.topics(card,owner,role);
            assertEquals(1,neutral.size());
            assertEquals("opinion-v2-no-choice",neutral.getFirst().id());
            assertTrue(neutral.getFirst().challenge().contains("1,000원"));
            assertTrue(neutral.getFirst().challenge().contains("별도 선택 배정 없음"));
        }
        var conditional = row("totalNewAllocationKrw",1_000L,"lines",List.of(
                line("conditional","LIVING","KEEP","CONDITIONAL",1_000)));
        var t = AnalysisOpinionProjection.topics(conditional,"DOOJI","PUDDING").getFirst();
        assertTrue(t.summary().contains("절감 전제 생활비"));
        assertTrue(t.reply().contains("재검산"));
        var zero = row("totalNewAllocationKrw",1_000L,"lines",List.of(
                line("zero","LIVING","KEEP","CONDITIONAL",0),line("living","LIVING","KEEP","CONFIRMED",1_000)));
        assertEquals("opinion-v2-no-choice",AnalysisOpinionProjection.topics(zero,"DOOJI","PUDDING").getFirst().id());
    }

    @Test
    @DisplayName("모든 역할·항목 조합에서 최대 금액도 120자 이내이며 확인 약속을 하지 않는다")
    void allRoleAnglesFitAndAvoidPromises() {
        var card = row("totalNewAllocationKrw",Long.MAX_VALUE,"lines",List.of(
                line("cash","EXTRA_CASH","KEEP","CONFIRMED",Long.MAX_VALUE),
                line("debt","EXTRA_DEBT","NOW","ESTIMATED",Long.MAX_VALUE),
                line("saving","SAVING","WAIT","ESTIMATED",Long.MAX_VALUE),
                line("invest","INVESTMENT","NOW","ESTIMATED",Long.MAX_VALUE),
                line("living","LIVING","KEEP","CONDITIONAL",Long.MAX_VALUE)));
        for(String opponent : List.of("PUDDING","WIBEE","DOOJI")) {
            for(String owner : List.of("PUDDING","WIBEE","DOOJI")) {
                if(owner.equals(opponent)) continue;
                var topics = AnalysisOpinionProjection.topics(card,owner,opponent);
                assertEquals(5,topics.size());
                for(var t : topics) for(String message : List.of(t.challenge(),t.reply())) {
                    assertTrue(message.codePointCount(0,message.length())<=120);
                    assertFalse(message.contains("확인할게"));
                    assertFalse(message.contains("보장할게"));
                }
            }
        }
    }
}
