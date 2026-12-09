package com.won.payday.ai.service;

import static com.won.payday.ai.service.V5ReservationProjection.row;
import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 검산된 효과의 공개 투영을 검증한다. 실제 약정 계산은 독립 v1 fixture와 기존 계산 테스트에서 검증한다. */
class AnalysisFinancialEffectsTest {
    private static final LocalDate DAY=LocalDate.parse("2026-11-25");

    private static Map<String,Object> item(String purpose,String target,String option,String quote,long day) {
        return row("item_ref","line-1","purpose",purpose,"target_ref",target,"option_id",option,
                "quote_ref",quote,"execution_day",day);
    }
    private static Map<String,Object> effect(String metric,Long value,BigDecimal score,long end,String tax,List<String> evidence) {
        return row("metric",metric,"amount_krw",value,"score",score,"comparison_end_day",end,
                "tax_basis",tax,"certainty","conditional","evidence_refs",evidence);
    }
    private static Map<String,Object> checked(Map<String,Object> item,List<Map<String,Object>> effects) {
        return row("candidate",row("context",row("comparison_end_day",30L),"items",List.of(item)),
                "financial_projection",List.of(row("item_ref","line-1","effects",effects)));
    }
    private static long expected(String id,String key) {
        try(var stream=AnalysisFinancialEffectsTest.class.getResourceAsStream("/fixtures/verification/v1/expected-results.json")) {
            assertNotNull(stream);
            var root=JsonMapper.builder().build().readTree(stream);
            for(var c:root.get("cases")) if(id.equals(c.get("id").asString()))
                return c.get("expected").get(key).asLong();
            throw new AssertionError("독립 검산 사례 누락: "+id);
        } catch(java.io.IOException e) { throw new AssertionError(e); }
    }

    @Test @DisplayName("L12의 대기 비용 차이는 순수익이 아니며 동일 기간·견적 근거만 공개한다")
    void debtProjectionKeepsPeriodAndEvidence() {
        var item=item("EXTRA_REPAYMENT","loan-test","opt-quote-test","quote-test",6L);
        var effects=List.of(effect("FEE",0L,null,6,"UNKNOWN",List.of("ev-loan-test","ev-quote-test")),
                effect("WAIT_COST_ADVANTAGE",expected("L12","comparisonCostDifference"),null,30,"UNKNOWN",
                        List.of("ev-loan-test","ev-quote-test","ev-quote-today")));
        var publicRows=AnalysisFinancialEffects.publicEffects(checked(item,effects),DAY).get("line-1");
        assertEquals(4169L,publicRows.get(1).get("amountKrw"));
        assertEquals("UNKNOWN",publicRows.get(1).get("taxBasis"));
        assertEquals("2026-12-25",publicRows.get(1).get("comparisonEndDate"));
        assertFalse(publicRows.toString().contains("ev-"));
        var wrongPeriod=effect("WAIT_COST_ADVANTAGE",4169L,null,31,"UNKNOWN",List.of("ev-loan-test","ev-quote-test"));
        assertThrows(IllegalStateException.class,()->AnalysisFinancialEffects.publicEffects(checked(item,List.of(wrongPeriod)),DAY));
        var wrongFee=effect("FEE",0L,null,6,"UNKNOWN",List.of("ev-loan-test","ev-quote-other"));
        assertThrows(IllegalStateException.class,()->AnalysisFinancialEffects.publicEffects(checked(item,List.of(wrongFee)),DAY));
        var wrongQuote=effect("WAIT_COST_ADVANTAGE",4169L,null,30,"UNKNOWN",List.of("ev-loan-test","ev-quote-other"));
        assertThrows(IllegalStateException.class,()->AnalysisFinancialEffects.publicEffects(checked(item,List.of(wrongQuote)),DAY));
    }

    @Test @DisplayName("S13 만기 우대 차액은 별도 기간·조건의 세전 참고값이며 세후 미확인은 채우지 않는다")
    void maturityIsNotCommonPeriod() {
        var item=item("SAVING_DEPOSIT","saving-test","scheduled-saving-flow",null,12L);
        var effects=List.of(effect("BONUS_INTEREST",expected("S13","bonusDifference"),null,41,"PRE_TAX",List.of("ev-saving-test")));
        var publicRows=AnalysisFinancialEffects.publicEffects(checked(item,effects),DAY).get("line-1");
        assertEquals(3904L,publicRows.getFirst().get("amountKrw"));
        assertEquals("2027-01-05",publicRows.getFirst().get("comparisonEndDate"));
        assertEquals("PRE_TAX",publicRows.getFirst().get("taxBasis"));
        assertEquals("CONDITIONAL",publicRows.getFirst().get("certainty"));
        assertNull(AnalysisFinancialEffects.singleDepositScore(Map.of("line-1",publicRows)));
    }

    @Test @DisplayName("JSON 저장·복원 후 동일 점수의 scale 차이는 허용하고 실제 수치/행/조건 변경은 거절한다")
    void sameScoreAfterSessionJsonRoundTrip() {
        var score=new BigDecimal("1.00000000");
        var effect=effect("POST_DEPOSIT_SCORE",null,score,0,"UNKNOWN",List.of("ev-securities-test"));
        var rows=AnalysisFinancialEffects.publicEffects(checked(
                item("SECURITIES_DEPOSIT","securities-test","opt-securities-test",null,0L),
                List.of(effect)),DAY).get("line-1");
        var calculated=row("lines",List.of(row("lineId","line-1","amountKrw",300000L,"effects",rows)),
                "postDepositScore",score);
        // AnalysisRunStore의 기본 비정형 JSON 매퍼로 저장/복원한 실제 타입 경계.
        var storeMapper=JsonMapper.builder().build();
        var stored=storeMapper.readValue(storeMapper.writeValueAsString(calculated),Map.class);
        var schema=new com.won.payday.ai.contract.V5JsonSchemaValidator();
        var restored=schema.readObject(schema.writeJson(stored));
        var rebuilt=schema.readObject(schema.writeJson(calculated));
        assertTrue(AnalysisRevisionWorkflow.sameJsonValues(restored,rebuilt));
        assertTrue(AnalysisRevisionWorkflow.sameJsonValues(new BigDecimal("1.0"),score));
        assertFalse(AnalysisRevisionWorkflow.sameJsonValues(restored,row("lines",calculated.get("lines"),
                "postDepositScore",new BigDecimal("1.00000001"))));
        var changedEffect=new java.util.LinkedHashMap<>(rows.getFirst());
        changedEffect.put("score",new BigDecimal("1.00000001"));
        assertFalse(AnalysisRevisionWorkflow.sameJsonValues(restored,row("lines",List.of(
                row("lineId","line-1","amountKrw",300000L,"effects",List.of(changedEffect))),"postDepositScore",score)));
        assertFalse(AnalysisRevisionWorkflow.sameJsonValues(List.of(1,2),List.of(2,1)));
        assertFalse(AnalysisRevisionWorkflow.sameJsonValues(Map.of("score","1.0"),Map.of("score",score)));
        assertFalse(AnalysisRevisionWorkflow.sameJsonValues(row("score",null),Map.of()));
        assertFalse(AnalysisRevisionWorkflow.sameJsonValues(Map.of("amount",300000),Map.of("amount",300001)));
    }

    @Test @DisplayName("입금 지표는 단일 직접 입금만 허용하고 매수 가정·구 세션·미확인 효과를 반환하지 않는다")
    void onlyDirectDepositScore() {
        var item=item("SECURITIES_DEPOSIT","securities-test","opt-securities-test",null,0L);
        var value=effect("POST_DEPOSIT_SCORE",null,new BigDecimal("3.125"),0,"UNKNOWN",List.of("ev-securities-test"));
        var effects=AnalysisFinancialEffects.publicEffects(checked(item,List.of(value)),DAY);
        assertEquals(new BigDecimal("3.125"),AnalysisFinancialEffects.singleDepositScore(effects));
        assertNull(AnalysisFinancialEffects.singleDepositScore(Map.of()));
        assertTrue(AnalysisFinancialEffects.publicEffects(row("candidate",row()),DAY).isEmpty());
        assertThrows(IllegalStateException.class,()->AnalysisFinancialEffects.publicEffects(
                checked(item,List.of(effect("HYPOTHETICAL_PURCHASE_SCORE",null,new BigDecimal("5"),0,"UNKNOWN",
                        List.of("ev-securities-test")))),DAY));
        assertThrows(IllegalStateException.class,()->AnalysisFinancialEffects.publicEffects(
                checked(item,List.of(effect("POST_DEPOSIT_SCORE",null,new BigDecimal("7"),0,"UNKNOWN",
                        List.of("ev-securities-test")))),DAY));
        assertNull(AnalysisFinancialEffects.singleDepositScore(Map.of("one",effects.get("line-1"),"two",effects.get("line-1"))));
        var second=new java.util.LinkedHashMap<>(item);
        second.put("item_ref","line-2");
        second.put("target_ref","securities-other");
        var two=row("candidate",row("context",row("comparison_end_day",30L),"items",List.of(item,second)),
                "financial_projection",List.of(row("item_ref","line-1","effects",List.of(value)),
                        row("item_ref","line-2","effects",List.of())));
        assertThrows(IllegalStateException.class,()->AnalysisFinancialEffects.publicEffects(two,DAY));
    }
}
