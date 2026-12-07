package com.won.payday.ai.service;

import static com.won.payday.ai.service.V5ReservationProjection.row;
import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AnalysisCandidateExplanationTest {
    private static Map<String,Object> line(String category,long amount,String timing,String certainty,
                                           List<Map<String,Object>> effects) {
        return row("category",category,"amountKrw",amount,"timing",timing,"certainty",certainty,"effects",effects,
                "conditions",List.of("UNVERIFIED_PRIVATE_MARKER"),"targetRef","private-target");
    }
    private static Map<String,Object> effect(String metric,Long amount,String tax) {
        return row("metric",metric,"amountKrw",amount,"taxBasis",tax,"label","UNVERIFIED_PRIVATE_MARKER");
    }

    @Test
    void sameMandatoryPlansHaveSameFactsAndNoInventedBenefits() {
        var lines=List.of(line("LIVING",1000L,"KEEP","CONFIRMED",List.of()),
                line("REQUIRED_DEBT",300L,"KEEP","ESTIMATED",List.of()),
                line("SAVING",200L,"KEEP","ESTIMATED",List.of()),
                line("INVESTMENT",100L,"KEEP","ESTIMATED",List.of()));
        var pudding=AnalysisCandidateExplanation.from("PUDDING",lines,List.of());
        assertEquals(pudding,AnalysisCandidateExplanation.from("WIBEE",lines,List.of()));
        assertEquals(pudding,AnalysisCandidateExplanation.from("DOOJI",lines,List.of()));
        assertTrue(pudding.premises().stream().anyMatch(x->x.contains("적금 자동납입에 200원")));
        assertTrue(pudding.premises().stream().anyMatch(x->x.contains("증권 정기이체에 100원")));
        assertTrue(pudding.premises().stream().anyMatch(x->x.contains("생활비 1,000원")));
        assertTrue(pudding.premises().stream().anyMatch(x->x.contains("약정 상환에 300원")));
        assertTrue(pudding.advantages().isEmpty());
        assertFalse(pudding.toString().contains("UNVERIFIED_PRIVATE_MARKER"));
        assertFalse(pudding.toString().contains("private-target"));
    }

    @Test
    void explainsActualRoleChoicesAndRetainsConditionalPremise() {
        var cash=line("EXTRA_CASH",250000L,"KEEP","CONFIRMED",List.of());
        var debt=line("EXTRA_DEBT",500000L,"WAIT","ESTIMATED",
                List.of(effect("WAIT_COST_ADVANTAGE",4169L,"UNKNOWN")));
        var saving=line("SAVING",100000L,"NOW","ESTIMATED",List.of());
        var invest=line("INVESTMENT",400000L,"NOW","ESTIMATED",
                List.of(row("metric","POST_DEPOSIT_SCORE","amountKrw",null,"score",new BigDecimal("3.125"))));
        var lines=List.of(cash,debt,saving,invest,line("LIVING",150000L,"KEEP","CONDITIONAL",List.of()));
        var conditions=List.of("이번 주기 전체 변동생활비 300,000원 유지라는 조건부 계획입니다.");
        var p=AnalysisCandidateExplanation.from("PUDDING",lines,conditions);
        var w=AnalysisCandidateExplanation.from("WIBEE",lines,conditions);
        var d=AnalysisCandidateExplanation.from("DOOJI",lines,conditions);
        assertEquals(p.advantages(),d.advantages());
        assertEquals(p.drawbacks(),w.drawbacks());
        assertTrue(p.finalReason().contains("250,000원"));
        assertTrue(w.finalReason().contains("모의 비용·이자 조건"));
        assertTrue(d.finalReason().contains("400,000원"));
        assertTrue(d.finalReason().contains("실제 매수는 아닙니다"));
        assertTrue(d.premises().containsAll(conditions));
        assertTrue(d.drawbacks().stream().anyMatch(x->x.contains("절감")));
        assertFalse(d.toString().contains("3.125"));
        assertFalse(d.toString().contains("UNVERIFIED_PRIVATE_MARKER"));
        assertEquals(d,AnalysisCandidateExplanation.from("DOOJI",lines,conditions));
    }

    @Test
    void separatesKnownCostsAndConditionalInterestWithoutInventingNetEffect() {
        var lines=List.of(
                line("EXTRA_DEBT",10000L,"WAIT","ESTIMATED",
                        List.of(effect("FEE",120L,"UNKNOWN"),effect("WAIT_COST_ADVANTAGE",-500L,"UNKNOWN"))),
                line("SAVING",20000L,"KEEP","ESTIMATED",
                        List.of(effect("BONUS_INTEREST",3904L,"PRE_TAX"))),
                line("SAVING",30000L,"NOW","ESTIMATED",
                        List.of(effect("GENERAL_INTEREST",100L,"PRE_TAX"),effect("OTHER",null,"AFTER_TAX"))),
                line("EXTRA_CASH",0L,"KEEP","CONFIRMED",List.of()));
        var w=AnalysisCandidateExplanation.from("WIBEE",lines,List.of());
        assertTrue(w.drawbacks().stream().anyMatch(x->x.contains("수수료")));
        assertTrue(w.drawbacks().stream().anyMatch(x->x.contains("대기 비용이 오늘보다 큽니다")));
        assertTrue(w.advantages().stream().anyMatch(x->x.contains("계약 전체의 조건부 우대이자 차액(세전)")));
        assertTrue(w.advantages().stream().anyMatch(x->x.contains("기본이자(세전)")));
        assertFalse(w.advantages().stream().anyMatch(x->x.contains("세후 기본이자")));
        assertFalse(w.advantages().stream().anyMatch(x->x.contains("추가 여유금")));
        assertTrue(w.premises().stream().anyMatch(x->x.contains("합산하지 않습니다")));
        assertFalse(w.toString().contains("3,904원"));
    }
}
