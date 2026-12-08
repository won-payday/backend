package com.won.payday.ai.service;

import static org.junit.jupiter.api.Assertions.*;
import static com.won.payday.ai.service.V5ReservationProjection.row;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 문장 계약용 합성 카드이며 금융 계산/시연 기대값은 아니다. */
class AnalysisOpinionProjectionTest {
    private static Map<String,Object> line(String id,String category,String timing,String certainty,long amount) {
        return row("lineId",id,"category",category,"timing",timing,"certainty",certainty,"amountKrw",amount,"effects",List.of());
    }

    @Test
    @DisplayName("공통 필수 배정을 제외하고 선택 항목의 금액과 조건만 논점으로 제공한다")
    void excludesMandatoryAndRanksByRole() {
        var card = row("candidateId","c","totalNewAllocationKrw",1_300_000L,"lines",List.of(
                line("living","LIVING","KEEP","CONFIRMED",600_000),
                line("required","REQUIRED_DEBT","KEEP","CONFIRMED",100_000),
                line("scheduled","SAVING","KEEP","ESTIMATED",100_000),
                line("scheduled-invest","INVESTMENT","KEEP","CONFIRMED",100_000),
                line("cash","EXTRA_CASH","KEEP","CONFIRMED",100_000),
                line("debt","EXTRA_DEBT","NOW","ESTIMATED",100_000),
                line("saving","SAVING","WAIT","ESTIMATED",100_000),
                line("invest","INVESTMENT","NOW","ESTIMATED",100_000)));
        var pudding=AnalysisOpinionProjection.topics(card,"DOOJI","PUDDING");
        var wibee=AnalysisOpinionProjection.topics(card,"DOOJI","WIBEE");
        var dooji=AnalysisOpinionProjection.topics(card,"WIBEE","DOOJI");
        for(var topics:List.of(pudding,wibee,dooji)) {
            assertEquals(4,topics.size());
            assertTrue(topics.stream().noneMatch(t->t.summary().contains("약정 상환")||t.summary().contains("자동납입")
                    ||t.summary().contains("정기이체")||t.summary().contains("생활비")));
        }
        assertTrue(pudding.getFirst().summary().contains("증권계좌 입금"));
        assertTrue(pudding.getFirst().summary().contains("실제 매수 아님"));
        assertTrue(wibee.getFirst().summary().contains("추가 대출 상환"));
        assertTrue(wibee.getFirst().summary().contains("상환 조건"));
        assertTrue(dooji.getFirst().summary().contains("추가 여유금"));
        assertTrue(dooji.getFirst().summary().contains("미배정"));
        assertTrue(pudding.stream().allMatch(t->t.id().startsWith("opinion-v3-")));
    }

    @Test
    @DisplayName("선택 없음은 중립적 사실이고 두지 절감 전제는 보존한다")
    void noChoiceAndConditionalLiving() {
        var card=row("candidateId","c","totalNewAllocationKrw",1_000L,"lines",
                List.of(line("living","LIVING","KEEP","CONFIRMED",1_000)));
        for(String role:List.of("PUDDING","WIBEE","DOOJI")) {
            var neutral=AnalysisOpinionProjection.topics(card,"PUDDING".equals(role)?"DOOJI":"PUDDING",role);
            assertEquals(1,neutral.size());
            assertEquals("opinion-v3-no-choice",neutral.getFirst().id());
            assertEquals("배정 합계 1,000원(별도 선택 배정 없음)",neutral.getFirst().summary());
        }
        var conditional=row("candidateId","c","totalNewAllocationKrw",1_000L,"lines",
                List.of(line("conditional","LIVING","KEEP","CONDITIONAL",1_000)));
        var t=AnalysisOpinionProjection.topics(conditional,"DOOJI","PUDDING").getFirst();
        assertTrue(t.summary().contains("절감 전제 생활비"));
        assertTrue(t.summary().contains("절감 미달 시 여유금 부족 가능"));
    }

    @Test
    @DisplayName("최대 금액 논점으로도 120자 이하의 모델 작성 반박과 답변을 구성할 수 있다")
    void allRoleAnglesFitAndAvoidPromises() {
        // 19자리 금액의 문장 길이 경계는 유지하되, 검산 합계가 long을 넘는 가짜 후보는 만들지 않는다.
        long each=Long.MAX_VALUE/5;
        var card=row("candidateId","c","totalNewAllocationKrw",Math.multiplyExact(each,5),"lines",List.of(
                line("cash","EXTRA_CASH","KEEP","CONFIRMED",each),
                line("debt","EXTRA_DEBT","NOW","ESTIMATED",each),
                line("saving","SAVING","WAIT","ESTIMATED",each),
                line("invest","INVESTMENT","NOW","ESTIMATED",each),
                line("living","LIVING","KEEP","CONDITIONAL",each)));
        for(String opponent:List.of("PUDDING","WIBEE","DOOJI")) for(String owner:List.of("PUDDING","WIBEE","DOOJI")) {
            if(owner.equals(opponent)) continue;
            var topics=AnalysisOpinionProjection.topics(card,owner,opponent);
            assertEquals(5,topics.size());
            for(var t:topics) {
                assertTrue(AnalysisMeetingSpeech.matches("challenge","다만 "+t.summary()+"도 확인했어?",t.summary()));
                assertTrue(AnalysisMeetingSpeech.matches("reply","그래, "+t.summary()+"도 함께 고려한 선택이야.",t.summary()));
            }
        }
    }

    @Test
    @DisplayName("검산된 금융 효과는 비교 종료일·세전 조건을 유지하고 미확인 값은 논점이 아니다")
    void verifiedEffectsAreSeparateTopics() {
        var debt=line("debt","EXTRA_DEBT","WAIT","ESTIMATED",500_000);
        debt.put("effects",List.of(row("metric","WAIT_COST_ADVANTAGE","amountKrw",4169L,
                "comparisonEndDate","2026-12-25","taxBasis","UNKNOWN"),
                row("metric","FEE","amountKrw",null,"comparisonEndDate","2026-12-25")));
        var saving=line("saving","SAVING","NOW","ESTIMATED",100_000);
        saving.put("effects",List.of(row("metric","BONUS_INTEREST","amountKrw",3904L,
                "comparisonEndDate","2027-01-05","taxBasis","PRE_TAX")));
        var card=row("candidateId","c","totalNewAllocationKrw",600_000L,"lines",List.of(debt,saving));
        var topics=AnalysisOpinionProjection.topics(card,"DOOJI","WIBEE");
        assertTrue(topics.stream().anyMatch(t->t.summary().contains("4,169원")&&t.summary().contains("세후 순효과 아님")&&t.summary().contains("2026-12-25")));
        assertTrue(topics.stream().anyMatch(t->t.summary().contains("3,904원")&&t.summary().contains("세전·해당 회차 인정·만기 유지 가정")));
        assertFalse(topics.stream().anyMatch(t->t.summary().contains("수수료")||t.summary().contains("8,073원")));
    }
}
