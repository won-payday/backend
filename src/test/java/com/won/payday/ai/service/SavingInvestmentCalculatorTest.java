package com.won.payday.ai.service;

import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.ai.dto.FinancialSnapshot.SecuritiesHoldingRow;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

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
    @Test
    @DisplayName("계약 만기 조건부 이자와 다음 급여일 공통 비교액을 분리한다")
    void maturityEffectsUseActualTermNotCommonPayday() {
        var today=LocalDate.of(2026,12,10);
        var interest=calculator.interest(List.of(new SavingInvestmentCalculator.Deposit("proposed",today,200000L,false)),
                today.plusDays(168),new BigDecimal("0.032"),365,true,null);
        assertNotNull(interest);
        assertEquals(2945L,interest.preTax()); // 날짜별 독립 파생 보고서의 20만원 예시
        var distinct=V5SavingInvestmentAnalysis.maturityEffects(interest,168,29,List.of("ev-test"));
        assertNull(distinct.comparableAmount());
        assertEquals(1,distinct.effects().size());
        var effect=distinct.effects().getFirst();
        assertEquals(2945L,n(effect,"amount_krw"));
        assertEquals(168L,n(effect,"comparison_end_day"));
        assertEquals("PRE_TAX",effect.get("tax_basis"));
        assertEquals("conditional",effect.get("certainty"));
        assertEquals(2945L,V5SavingInvestmentAnalysis.maturityEffects(interest,168,168,List.of("ev-test")).comparableAmount());
    }

    @Test
    @DisplayName("최신 선택 급여의 저축·증권 후보 예산은 모든 필수 배정 이후의 한도만 사용한다")
    void optionalBudgetIncludesAllMandatoryReservations() {
        assertEquals(1150000L,V5SavingInvestmentAnalysis.boundedOptionalBudget(1650000L,1150000L,true));
        assertEquals(0L,V5SavingInvestmentAnalysis.boundedOptionalBudget(1650000L,0L,true));
        assertNull(V5SavingInvestmentAnalysis.boundedOptionalBudget(1650000L,null,true));
        assertNull(V5SavingInvestmentAnalysis.boundedOptionalBudget(1650000L,1650001L,true));
        assertNull(V5SavingInvestmentAnalysis.boundedOptionalBudget(1650000L,-1L,true));
        assertNull(V5SavingInvestmentAnalysis.boundedOptionalBudget(null,1150000L,true));
        assertEquals(1650000L,V5SavingInvestmentAnalysis.boundedOptionalBudget(1650000L,null,false));
    }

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
    @Test @DisplayName("예정 납입이 인정 시작일 전이면 조건부 BONUS_INTEREST 제외")
    void plannedBonusRequiresRecognitionWindow() throws Exception {
        var i=input("S13");
        var deposits=((List<?>)i.get("deposits")).stream().map(v->(Map<?,?>)v)
                .map(v->new SavingInvestmentCalculator.Deposit((String)v.get("date"),LocalDate.parse((String)v.get("date")),
                        n(v,"amount"),!"PLANNED".equals(v.get("status")))).toList();
        var date=deposits.stream().filter(d->!d.completed()).findFirst().orElseThrow().day();
        var maturity=LocalDate.parse((String)i.get("maturityDate"));
        var progress=mock(com.won.payday.ai.dto.FinancialSnapshot.SavingsBenefitProgressRow.class);
        var analysis=new V5SavingInvestmentAnalysis(mock(V5RequestAssembler.class),json,new AssetCompositionCalculator());
        when(progress.recognitionEndDate()).thenReturn(date);
        when(progress.deadline()).thenReturn(date);
        when(progress.recognitionStartDate()).thenReturn(date.plusDays(1));
        assertTrue(analysis.plannedBonusEffects(progress,date,deposits,maturity,decimal(i,"baseRate"),
                decimal(i,"bonusRate"),(int)n(i,"dayCountBasis"),1,List.of()).isEmpty());
        // 시작·종료·마감일 당일은 포함한다. 기존 독립 S13의 조건부 차액은 그대로다.
        when(progress.recognitionStartDate()).thenReturn(date);
        var eligible=analysis.plannedBonusEffects(progress,date,deposits,maturity,decimal(i,"baseRate"),
                decimal(i,"bonusRate"),(int)n(i,"dayCountBasis"),1,List.of());
        assertEquals(1,eligible.size());
        assertEquals("BONUS_INTEREST",eligible.getFirst().get("metric"));
        assertEquals(n(expected("S13"),"bonusDifference"),((Number)eligible.getFirst().get("amount_krw")).longValue());
        when(progress.recognitionStartDate()).thenReturn(null);
        assertEquals(eligible,analysis.plannedBonusEffects(progress,date,deposits,maturity,decimal(i,"baseRate"),
                decimal(i,"bonusRate"),(int)n(i,"dayCountBasis"),1,List.of()));
        when(progress.recognitionEndDate()).thenReturn(date.minusDays(1));
        assertTrue(analysis.plannedBonusEffects(progress,date,deposits,maturity,decimal(i,"baseRate"),
                decimal(i,"bonusRate"),(int)n(i,"dayCountBasis"),1,List.of()).isEmpty());
        when(progress.recognitionEndDate()).thenReturn(null);
        when(progress.deadline()).thenReturn(date.minusDays(1));
        assertTrue(analysis.plannedBonusEffects(progress,date,deposits,maturity,decimal(i,"baseRate"),
                decimal(i,"bonusRate"),(int)n(i,"dayCountBasis"),1,List.of()).isEmpty());
    }

    @Test @DisplayName("I01 급여 미포함 기존 비중 검산; 목표 설정 아님")
    void legacyRatio() throws Exception {
        var i=input("I01");var e=expected("I01");
        var ratio=calculator.hypotheticalRiskRatio(n(i,"stable"),n(i,"risk"),n(i,"newBudget"),n(e,"riskAllocation"),(Boolean)i.get("alreadyIncluded"));
        assertTrue(ratio.subtract(decimal(e,"postRiskRatio")).abs().compareTo(new BigDecimal("1e-12"))<0);
    }
    @Test @DisplayName("I04 미분류·분모 0·실제 이체와 매수 가정 구분")
    void score() throws Exception {
        var scores = new AssetCompositionCalculator();
        var holding = mock(SecuritiesHoldingRow.class);
        when(holding.productType()).thenReturn((String) input("I04").get("productType"));
        when(holding.riskGrade()).thenReturn(null);
        var classification = scores.classify(holding, null, LocalDate.of(2026, 11, 25));
        assertEquals(expected("I04").get("assetClass"), classification.score() == null ? "UNKNOWN" : "CLASSIFIED");
        assertNull(classification.evidenceId());
        // TODO: 기대값 팀 확인 필요 — 분류액 0원/미분류액 보존의 경계 검산.
        var missing = scores.aggregate(List.of(new AssetCompositionCalculator.Position("unknown", 600000L,
                classification.score(), false)), true);
        assertNull(missing.score());
        assertEquals(0L, missing.classified());
        assertEquals(600000L, missing.unclassified());
        assertTrue(missing.distribution().isEmpty());
        // TODO: 기대값 팀 확인 필요 — 현재 점수 경계 테스트용 합성 입력.
        var current=scores.aggregate(List.of(new AssetCompositionCalculator.Position("cash",1000000L,1,false),
                new AssetCompositionCalculator.Position("fund",1000000L,6,false),
                new AssetCompositionCalculator.Position("living",500000L,null,true)),true);
        assertEquals(0,new BigDecimal("3.5").compareTo(current.score()));
        var cashSource=AssetCompositionCalculator.TransferSource.CLASSIFIED_CASH;
        var transfer = scores.hypotheticalTransfer(current, 100000L, null, cashSource);
        assertEquals(current.score(), transfer.score());
        assertEquals(current.distribution(), transfer.distribution());
        assertEquals(current.classified(), transfer.classified());
        assertEquals(current.unclassified(), transfer.unclassified());
        assertEquals(current.excluded(), transfer.excluded());
        assertEquals(current.classified(),scores.hypotheticalTransfer(current,100000L,6,cashSource).classified());
        assertTrue(scores.hypotheticalTransfer(current,100000L,6,cashSource).score().compareTo(current.score())>0);
        // TODO: 기대값 팀 확인 필요 — 제외된 입출금 잔액 → 증권 예수금 이동의 보존 관계만 검산한다.
        var bankSource=AssetCompositionCalculator.TransferSource.EXCLUDED_BANK_CASH;
        var deposit=scores.hypotheticalTransfer(current,100000L,null,bankSource);
        assertEquals(current.classified()+100000L,deposit.classified());
        assertEquals(current.excluded()-100000L,deposit.excluded());
        assertEquals(current.unclassified(),deposit.unclassified());
        assertTrue(deposit.score().compareTo(current.score())<0);
        assertNull(scores.hypotheticalTransfer(current,current.excluded()+1,null,bankSource).score());
        assertNull(scores.hypotheticalTransfer(current,100000L,null,null).score());
        // 입출금 통장만 있어 현재 분류액이 0원이면 현재 점수는 null이지만, 예수금 입금 후에는 1점 자산만 남는다.
        var bankOnly=scores.aggregate(List.of(new AssetCompositionCalculator.Position("bank",500000L,null,true)),true);
        assertNull(bankOnly.score());
        assertEquals(0L,bankOnly.classified());
        var firstDeposit=scores.hypotheticalTransfer(bankOnly,100000L,null,bankSource);
        assertEquals(0,BigDecimal.ONE.compareTo(firstDeposit.score()));
        assertEquals(100000L,firstDeposit.classified());
        assertEquals(400000L,firstDeposit.excluded());
        assertNull(scores.hypotheticalTransfer(new AssetCompositionCalculator.Result(null,null,null,null,List.of()),100000L,null,bankSource).score());
        var incomplete = scores.aggregate(List.of(new AssetCompositionCalculator.Position("stale", null, 1, false)), true);
        assertNull(incomplete.score());
        assertNull(incomplete.classified());
        assertNull(incomplete.unclassified());
        assertNull(incomplete.excluded());
        assertThrows(IllegalStateException.class, () -> scores.aggregate(List.of(
                new AssetCompositionCalculator.Position("duplicate", 100L, 1, false),
                new AssetCompositionCalculator.Position("duplicate", 100L, 1, false)), true));
    }

    @Test @DisplayName("#56 보통주·국고채·회사채 서비스 규칙 점수와 근거 불일치 미분류")
    void ruleBasedGrades() {
        // TODO: 기대값 팀 확인 필요 — 12/02 기획의 등급표(서비스 규칙) 값이며 독립 fixture에는 아직 없다.
        var scores=new AssetCompositionCalculator();
        var day=LocalDate.of(2026,11,25);
        var domestic=scores.classify(holding("STOCK",null),evidence("DOMESTIC_STOCK",null,null,null,"NOT_APPLICABLE",5,"SERVICE_ASSUMPTION"),day);
        assertEquals(5,domestic.score());
        assertEquals(2,domestic.grade());
        assertEquals(AssetCompositionCalculator.GRADE_PAYDAY_RULE,domestic.gradeSource());
        assertEquals(6,scores.classify(holding("STOCK",null),evidence("FOREIGN_STOCK",null,null,null,"NOT_APPLICABLE",6,"SERVICE_ASSUMPTION"),day).score());
        assertEquals(1,scores.classify(holding("BOND",null),evidence("GOVERNMENT_BOND",null,null,null,"NOT_APPLICABLE",1,"OFFICIAL"),day).score());
        assertEquals(2,scores.classify(holding("BOND",null),evidence("DOMESTIC_BOND",null,"AA-","한국기업평가","RATED",2,"OFFICIAL"),day).score());
        assertEquals(3,scores.classify(holding("BOND",null),evidence("DOMESTIC_BOND",null,"A+","한국기업평가","RATED",3,"OFFICIAL"),day).score());
        assertEquals(4,scores.classify(holding("BOND",null),evidence("DOMESTIC_BOND",null,"BBB-","한국기업평가","RATED",4,"OFFICIAL"),day).score());
        assertEquals(5,scores.classify(holding("BOND",null),evidence("DOMESTIC_BOND",null,"BB","한국기업평가","RATED",5,"OFFICIAL"),day).score());
        assertEquals(6,scores.classify(holding("BOND",null),evidence("DOMESTIC_BOND",null,"B+","한국기업평가","RATED",6,"OFFICIAL"),day).score());
        assertEquals(6,scores.classify(holding("BOND",null),evidence("DOMESTIC_BOND",null,null,null,"OFFICIALLY_UNRATED",6,"OFFICIAL"),day).score());
        // 등급표와 다른 내부 점수, 신용평가사 누락, 상품 유형 불일치, 근거 미확인은 미분류로 남긴다.
        assertNull(scores.classify(holding("BOND",null),evidence("DOMESTIC_BOND",null,"AA-","한국기업평가","RATED",3,"OFFICIAL"),day).score());
        assertNull(scores.classify(holding("BOND",null),evidence("DOMESTIC_BOND",null,"AA-",null,"RATED",2,"OFFICIAL"),day).score());
        assertNull(scores.classify(holding("ETF",null),evidence("DOMESTIC_STOCK",null,null,null,"NOT_APPLICABLE",5,"SERVICE_ASSUMPTION"),day).score());
        assertNull(scores.classify(holding("BOND",null),evidence("DOMESTIC_BOND",null,null,null,"NOT_FOUND",6,"OFFICIAL"),day).score());
        var fund=scores.classify(holding("FUND",2),evidence("FUND_ETF",2,null,null,"NOT_APPLICABLE",5,"OFFICIAL"),day);
        assertEquals(5,fund.score());
        assertEquals(AssetCompositionCalculator.GRADE_OFFICIAL,fund.gradeSource());
        assertNull(scores.classify(holding("FUND",3),evidence("FUND_ETF",2,null,null,"NOT_APPLICABLE",5,"OFFICIAL"),day).score());
    }

    private static SecuritiesHoldingRow holding(String type,Integer grade) {
        return new SecuritiesHoldingRow(1L,1L,1L,null,"CODE","상품",type,null,BigDecimal.ONE,null,1000L,
                LocalDate.of(2026,11,25),null,true,"UNKNOWN",null,grade,null,10L,20L,null,null);
    }

    private static com.won.payday.ai.dto.FinancialSnapshot.ProductScoreEvidenceRow evidence(String kind,Integer official,
            String rating,String agency,String status,int score,String basis) {
        return new com.won.payday.ai.dto.FinancialSnapshot.ProductScoreEvidenceRow(20L,10L,AssetCompositionCalculator.POLICY,kind,
                official,rating,agency,status,(short)score,"CLASSIFIED",basis,"https://example.com/evidence",
                LocalDate.of(2026,11,1),"SCORE:TEST");
    }

    @Test @DisplayName("C05 구정책 원본 세 안의 합계는 기존 확보금을 다시 더하지 않는다")
    void legacyAllocationTotals() throws Exception {
        // 구정책 원본 산술 보존 전용. 현재 시연안의 필수 배정 정책을 승인하는 테스트가 아니다.
        var in=input("C05");
        var totals=(List<?>)expected("C05").get("totals");
        var plans=(List<?>)in.get("plans");
        assertEquals(totals.size(),plans.size());
        for(int index=0;index<plans.size();index++){
            var p=(Map<?,?>)plans.get(index);
            Long actual=SavingInvestmentCalculator.sum(n(p,"living"),n(p,"requiredDebt"),n(p,"freeSaving"),
                    n(p,"wonSaving"),n(p,"extraDebit"),n(p,"investOrCash"));
            assertEquals(((Number)totals.get(index)).longValue(),actual.longValue());
            assertEquals(n(in,"salary"),actual.longValue());
            assertEquals(expected("C05").get("existingReservedNotAdded"),
                    actual.longValue()!=n(in,"salary")+n(in,"existingReserved"));
        }
    }

    @Test @DisplayName("C12와 P01-RATIO 구정책 비중은 여유금과 급여를 이중 투자·합산하지 않는다")
    void legacyCashAndAlreadyIncludedSalaryRatios() throws Exception {
        // 역사 검산만 수행. 현재 자산 구성 점수와 가정 매수 정책은 별도 계약이다.
        var in=input("C12");
        var plans=(List<?>)in.get("plans");
        var ratios=(List<?>)expected("C12").get("riskRatios");
        assertEquals(ratios.size(),plans.size());
        for(int index=0;index<plans.size();index++){
            var p=(Map<?,?>)plans.get(index);
            long assigned=n(p,"freeSaving")+n(p,"wonSaving")+n(p,"investOrCash");
            var actual=calculator.hypotheticalRiskRatio(n(in,"stable"),n(in,"risk"),assigned,0L,false);
            assertTrue(actual.subtract(new BigDecimal(ratios.get(index).toString()))
                    .abs().compareTo(new BigDecimal("1e-12"))<0);
        }
        var p01=input("P01-RATIO");
        var e=expected("P01-RATIO");
        long stableWithSalary=n(p01,"existingStable")+n(p01,"salary");
        assertEquals(n(p01,"totalCurrent"),stableWithSalary+n(p01,"existingRisk"));
        var actual=calculator.hypotheticalRiskRatio(stableWithSalary,n(p01,"existingRisk"),
                n(p01,"salary"),0L,(Boolean)p01.get("salaryAlreadyInBalance"));
        assertTrue(actual.subtract(decimal(e,"riskRatio")).abs().compareTo(new BigDecimal("1e-12"))<0);
        var duplicated=calculator.hypotheticalRiskRatio(stableWithSalary,n(p01,"existingRisk"),
                n(p01,"salary"),0L,false);
        assertEquals(e.get("noDoubleSalary"),actual.compareTo(duplicated)!=0);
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
            assertTrue(actual.subtract(new BigDecimal(ratios.get(index).toString())).abs().compareTo(new BigDecimal("1e-12"))<0);
        }
        // I03은 실제 구매 요청 차단 경로의 통합 테스트에서 정책과 대조한다.
    }
}
