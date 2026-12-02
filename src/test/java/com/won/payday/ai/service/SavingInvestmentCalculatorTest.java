package com.won.payday.ai.service;

import com.won.payday.ai.contract.V5JsonSchemaValidator;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SavingInvestmentCalculatorTest {
    private final SavingInvestmentCalculator calculator=new SavingInvestmentCalculator();
    private final V5JsonSchemaValidator json=new V5JsonSchemaValidator();
    private Map<?,?> field(String file,String id,String field) throws Exception {
        try(var in=getClass().getResourceAsStream("/fixtures/verification/v1/"+file)) {
            var cases=(List<?>)json.readObject(new String(Objects.requireNonNull(in).readAllBytes(),StandardCharsets.UTF_8)).get("cases");
            return (Map<?,?>)cases.stream().map(v->(Map<?,?>)v).filter(v->id.equals(v.get("id"))).findFirst().orElseThrow().get(field);
        }
    }
    private Map<?,?> input(String id)throws Exception{return field("case-inputs.json",id,"inputs");}
    private Map<?,?> expected(String id)throws Exception{return field("expected-results.json",id,"expected");}
    private static long n(Map<?,?> m,String k){return ((Number)m.get(k)).longValue();}
    private static BigDecimal decimal(Map<?,?> m,String k){return new BigDecimal(m.get(k).toString());}
    @Test @DisplayName("S01/S07 실제 인정과 예정 인정 분리")
    void recognition() throws Exception {
        var i=input("S01");var e=expected("S01");
        var actual=calculator.recognition((int)n(i,"recognizedCount"),(int)n(i,"completedRecognizedTransfers"),0,
                (int)n(i,"requiredCount"),decimal(i,"bonusRate"),(Boolean)i.get("maturityRequired"));
        assertEquals(n(e,"recognizedCount"),actual.recognizedCount().longValue());
        assertEquals(0,decimal(e,"eligibleBonusRate").compareTo(actual.eligibleRate()));
        assertEquals(e.get("conditionalOnMaturity"),actual.conditionalOnMaturity());
        var plan=input("S07");var ep=expected("S07");
        var pending=calculator.recognition((int)n(plan,"recognizedCount"),0,(int)n(plan,"plannedRecognizedTransfers"),
                (int)n(i,"requiredCount"),decimal(i,"bonusRate"),true);
        assertEquals(n(ep,"recognizedCount"),pending.recognizedCount().longValue());
        assertEquals(n(ep,"projectedCount"),pending.projectedCount().longValue());
        assertEquals(ep.get("conditional"),pending.conditional());
    }
    @Test @DisplayName("S03/S04/S21 기존 확보금 및 월 납입 한도")
    void capacity() throws Exception {
        var i=input("S03");assertEquals(n(expected("S03"),"newAllocation"),calculator.newAllocation(n(i,"scheduledAmount"),0L,n(i,"existingReserved")));
        var limit=input("S04");assertEquals(n(expected("S04"),"maxAdditional"),calculator.additionalCapacity((String)limit.get("accumulationType"),n(limit,"monthlyLimit"),n(limit,"paidThisMonth"),true));
        var s=input("S21");long cap=calculator.additionalCapacity("FLEXIBLE",n(s,"monthlyLimit"),n(s,"paid"),true);
        assertEquals(n(expected("S21"),"maxAdditional"),cap);
        assertEquals(expected("S21").get("requestedFeasible"),n(s,"requested")<=cap);
        assertNull(calculator.newAllocation(n(i,"scheduledAmount"),0L,null));
    }
    @Test @DisplayName("S05/S13 만기 이자 합산 후 절사 및 미확인 세율")
    void interest() throws Exception {
        var i=input("S05");var today=LocalDate.of(2026,1,1);
        var a=calculator.interest(List.of(new SavingInvestmentCalculator.Deposit("a",today,n(i,"principal"),true)),
                today.plusDays(n(i,"days")),decimal(i,"baseRate"),365,false,null);
        assertEquals(n(expected("S05"),"preTaxInterest"),a.preTax());assertNull(a.afterTax());
        i=input("S13");var exp=expected("S13");
        var deposits=((List<?>)i.get("deposits")).stream().map(v->(Map<?,?>)v)
                .map(v->new SavingInvestmentCalculator.Deposit((String)v.get("date"),LocalDate.parse((String)v.get("date")),
                        n(v,"amount"),!"PLANNED".equals(v.get("status")))).toList();
        var maturity=LocalDate.parse((String)i.get("maturityDate"));
        var b=calculator.interest(deposits,maturity,decimal(i,"baseRate"),(int)n(i,"dayCountBasis"),true,null);
        var c=calculator.bonusDifference(deposits,maturity,decimal(i,"baseRate"),decimal(i,"bonusRate"),(int)n(i,"dayCountBasis"),true);
        assertEquals(n(exp,"daySum"),b.daySum());assertEquals(n(exp,"baseInterest"),b.preTax());
        assertEquals(n(exp,"withBonusInterest"),c.withBonusInterest());assertEquals(n(exp,"bonusDifference"),c.bonusDifference());
        assertTrue(calculator.interest(deposits,maturity,decimal(i,"baseRate"),365,false,null).preTax()<b.preTax());
    }
    @Test @DisplayName("I01 급여 미포함 기존 비중 검산; 목표 설정 아님")
    void legacyRatio() throws Exception {
        var i=input("I01");var e=expected("I01");
        var ratio=calculator.hypotheticalRiskRatio(n(i,"stable"),n(i,"risk"),n(i,"newBudget"),n(e,"riskAllocation"),(Boolean)i.get("alreadyIncluded"));
        assertTrue(ratio.subtract(decimal(e,"postRiskRatio")).abs().compareTo(new BigDecimal("0.0001"))<0);
    }
    @Test @DisplayName("I04 미분류·분모 0·실제 이체와 매수 가정 구분")
    void score() throws Exception {
        var scores=new AssetCompositionCalculator();
        var missing=scores.aggregate(List.of(new AssetCompositionCalculator.Position("unknown",600000L,null,false)),true);
        assertEquals("UNKNOWN",expected("I04").get("assetClass"));assertNull(missing.score());assertEquals(0L,missing.classified());
        // TODO: 기대값 팀 확인 필요 — 현재 점수 경계 테스트용 합성 입력.
        var current=scores.aggregate(List.of(new AssetCompositionCalculator.Position("cash",1000000L,1,false),
                new AssetCompositionCalculator.Position("fund",1000000L,6,false),
                new AssetCompositionCalculator.Position("living",500000L,null,true)),true);
        assertEquals(0,new BigDecimal("3.5").compareTo(current.score()));
        assertEquals(current.score(),scores.hypotheticalTransfer(current,100000L,null,true).score());
        assertEquals(current.classified(),scores.hypotheticalTransfer(current,100000L,6,true).classified());
        assertTrue(scores.hypotheticalTransfer(current,100000L,6,true).score().compareTo(current.score())>0);
        assertNull(scores.aggregate(List.of(new AssetCompositionCalculator.Position("stale",null,1,false)),true).score());
    }

    @Test @DisplayName("C11 구 원문 비중 검산은 가정 매수이며 현재 구성 점수가 아니다")
    void originalCandidates() throws Exception {
        var i=input("C11");var e=expected("C11");var ratios=(List<?>)e.get("riskRatios");
        var plans=(List<?>)i.get("plans");
        for(int index=0;index<plans.size();index++){
            var plan=(Map<?,?>)plans.get(index);
            long invest=n(plan,"investOrCash");
            long assigned=n(plan,"freeSaving")+n(plan,"wonSaving")+invest;
            var actual=calculator.hypotheticalRiskRatio(n(i,"stable"),n(i,"risk"),assigned,invest,(Boolean)i.get("baseIncludesSalary"));
            assertTrue(actual.subtract(new BigDecimal(ratios.get(index).toString())).abs().compareTo(new BigDecimal("0.0001"))<0);
        }
        assertEquals(true,e.get("cashNotAlsoAllocated"));
        assertEquals(true,expected("I03").get("noIndividualPurchase"));
    }
}
