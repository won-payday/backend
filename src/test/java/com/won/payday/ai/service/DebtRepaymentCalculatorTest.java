package com.won.payday.ai.service;

import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.ai.service.DebtRepaymentCalculator.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DebtRepaymentCalculatorTest {
    private final DebtRepaymentCalculator calculator = new DebtRepaymentCalculator();
    private final V5JsonSchemaValidator json = new V5JsonSchemaValidator();

    private Map<?,?> resource(String file) throws Exception {
        try (var in = getClass().getResourceAsStream("/fixtures/verification/v1/"+file)) {
            return json.readObject(new String(Objects.requireNonNull(in).readAllBytes(),StandardCharsets.UTF_8));
        }
    }
    private Map<?,?> caseField(String file,String id,String field) throws Exception {
        return (Map<?,?>)((List<?>)resource(file).get("cases")).stream().map(x->(Map<?,?>)x)
                .filter(x->id.equals(x.get("id"))).findFirst().orElseThrow().get(field);
    }
    private Map<?,?> input(String id) throws Exception { return caseField("case-inputs.json",id,"inputs"); }
    private Map<?,?> expected(String id) throws Exception { return caseField("expected-results.json",id,"expected"); }
    private Map<?,?> scenario(String id) throws Exception { return (Map<?,?>)resource("debt-inputs.json").get(id); }
    private static Long amount(Map<?,?> x,String k) { return x.get(k)==null?null:((Number)x.get(k)).longValue(); }
    private static LocalDate date(Map<?,?> x,String k) { return x.get(k)==null?null:LocalDate.parse((String)x.get(k)); }
    private static OffsetDateTime time(Map<?,?> x,String k) { return x.get(k)==null?null:OffsetDateTime.parse((String)x.get(k)); }
    private static List<Quote> quotes(Map<?,?> scenario) {
        return ((List<?>)scenario.get("repaymentQuotes")).stream().map(x->(Map<?,?>)x).map(q->new Quote(
                (String)q.get("quoteId"),(String)q.get("loanAccountId"),date(q,"executionDate"),amount(q,"principalAmount"),
                amount(q,"prepaymentFeeAmount"),amount(q,"accruedInterestAmount"),amount(q,"settlementInterestAmount"),
                amount(q,"otherSettlementAmount"),amount(q,"totalDebitAmount"),date(q,"comparisonEndDate"),
                amount(q,"comparisonInterestAmount"),time(q,"quoteAsOf"),time(q,"quoteValidUntil"),
                (String)q.get("quoteSource"),(String)q.get("verificationStatus"))).toList();
    }
    private Assessment assess(String scenarioKey,String quoteId,Long budget) throws Exception {
        var scenario=scenario(scenarioKey); var quotes=quotes(scenario);
        Quote q=quotes.stream().filter(x->quoteId.equals(x.ref())).findFirst().orElseThrow();
        return calculator.assess(quotes,q.loanRef(),q.executionDate(),q.principal(),time(scenario,"dataAsOf"),budget,budget);
    }

    @Test @DisplayName("L04·L09: 실제 총출금과 발생이자 중복 방지")
    void exactDebit() throws Exception {
        for (String id:List.of("L04","L09")) {
            var in=input(id); var exp=expected(id);
            var result=assess(id.equals("L04")?"P01":"L09",(String)in.get("quoteId"),amount(in,"assignedBudget"));
            assertEquals(amount(exp,"totalDebit"),result.totalDebit(),id);
            assertEquals(exp.get("feasible"),result.feasible(),id);
            assertEquals(QuoteStatus.INFEASIBLE,result.status());
        }
        assertEquals(Boolean.TRUE,expected("L09").get("doNotDoubleCountAccruedInterest"));
    }

    @Test @DisplayName("L02·L12: 6일 대기 이자와 비용 차이를 독립 기대값으로 검산")
    void waitingComparison() throws Exception {
        var in=input("L02"); var data=scenario("P01");
        var q=quotes(data);
        var compare=calculator.compare(q,q.getFirst().loanRef(),amount(in,"principal"),date(in,"from"),date(in,"to"),
                date(data,"comparisonEndDate"),new BigDecimal(in.get("interestRate").toString()),time(data,"dataAsOf"));
        assertEquals(amount(expected("L02"),"waitingInterestCost"),compare.waitingInterestCost());
        assertEquals(expected("L02").get("netFinancialEffectNeedsComparison"),compare.netFinancialEffectNeedsComparison());
        assertEquals(amount(expected("L12"),"waitingInterestCost"),compare.waitingInterestCost());
        assertEquals(amount(expected("L12"),"comparisonCostDifference"),compare.comparisonCostDifference());
        assertNull(calculator.compare(q,q.getFirst().loanRef(),amount(in,"principal"),date(in,"from"),date(in,"to"),
                null,new BigDecimal(in.get("interestRate").toString()),time(data,"dataAsOf")).comparisonCostDifference());
    }

    @Test @DisplayName("L06: 일자와 원금 변경 시 동일 조건 재견적")
    void dateAmountChange() throws Exception {
        var in=input("L06"); var data=scenario("P01"); var qs=quotes(data);
        var old=qs.stream().filter(q->q.ref().equals(in.get("oldQuoteId"))).findFirst().orElseThrow();
        var result=calculator.assess(qs,old.loanRef(),date(in,"newDate"),old.principal(),
                time(data,"dataAsOf"),amount(data,"assignedBudget"),amount(data,"availableAllocationAmount"));
        assertEquals(in.get("newQuoteId"),result.quote().ref());
        assertEquals(expected("L06").get("oldQuoteReusable"),old.ref().equals(result.quote().ref()));
        assertEquals(QuoteStatus.CONDITIONAL,result.status());
        assertFalse(result.quoteUsableNow());
        assertEquals(QuoteStatus.MISSING,calculator.assess(List.of(old),old.loanRef(),date(in,"newDate"),old.principal(),
                time(data,"dataAsOf"),amount(data,"assignedBudget"),amount(data,"availableAllocationAmount")).status());
    }

    @Test @DisplayName("C03 수정 원금·날짜는 이전 견적을 재사용할 수 없다")
    void independentEditedPrincipalRequiresNewQuote() throws Exception {
        var in=input("C03"); var exp=expected("C03"); var data=scenario("P01");
        var qs=quotes(data);
        var old=qs.stream().filter(q->q.ref().equals(in.get("oldQuoteId"))).findFirst().orElseThrow();
        assertEquals(amount(in,"oldPrincipal"),old.principal());
        assertEquals(date(in,"oldDate"),old.executionDate());
        var result=calculator.assess(qs,old.loanRef(),date(in,"newDate"),amount(in,"newPrincipal"),
                time(data,"dataAsOf"),amount(data,"assignedBudget"),amount(data,"availableAllocationAmount"));
        assertNotNull(result.quote());
        assertEquals(in.get("newQuoteId"),result.quote().ref());
        assertEquals(exp.get("oldQuoteReusable"),old.ref().equals(result.quote().ref()));
        assertEquals(QuoteStatus.CONDITIONAL,result.status());
        assertFalse(result.quoteUsableNow());
        var oldOnly=calculator.assess(List.of(old),old.loanRef(),date(in,"newDate"),amount(in,"newPrincipal"),
                time(data,"dataAsOf"),amount(data,"assignedBudget"),amount(data,"availableAllocationAmount"));
        assertEquals(QuoteStatus.MISSING,oldOnly.status());
        assertFalse(oldOnly.quoteUsableNow());
        // API 재분석·수정 설명 갱신은 이 단위 테스트에서 검증하지 않는다.
    }

    @Test @DisplayName("L11·L13·L-PARTIAL: 만료·누락·부분 견적은 실행 불가")
    void failClosed() throws Exception {
        var expired=assess("L11",(String)input("L11").get("quoteId"),amount(scenario("L11"),"assignedBudget"));
        assertEquals(expected("L11").get("expired"),expired.status()==QuoteStatus.EXPIRED);
        assertEquals(expected("L11").get("executionAllowed"),expired.quoteUsableNow());
        var missing=scenario("L13"); var in=input("L13");
        var loan=(Map<?,?>)((List<?>)missing.get("loans")).getFirst();
        var result=calculator.assess(quotes(missing),(String)loan.get("loanAccountId"),date(in,"requestedDate"),
                amount(in,"requestedPrincipal"),time(missing,"dataAsOf"),amount(missing,"assignedBudget"),
                amount(missing,"availableAllocationAmount"));
        assertEquals(expected("L13").get("noFabricatedQuote"),result.quote()==null);
        assertEquals(expected("L13").get("executionAllowed"),result.quoteUsableNow());
        var partial=assess("PARTIAL",(String)input("L-PARTIAL").get("quoteId"),amount(scenario("PARTIAL"),"assignedBudget"));
        assertEquals(expected("L-PARTIAL").get("totalDebit"),partial.totalDebit());
        assertEquals(expected("L-PARTIAL").get("executionAllowed"),partial.quoteUsableNow());
    }

    @Test @DisplayName("C09: 대출 미보유와 조회 실패 구분")
    void loanLookup() throws Exception {
        var exp=expected("C09"); var in=input("C09");
        for(String key:List.of("successEmpty","failed")) {
            var data=scenario((String)in.get(key));
            String status=(String)((Map<?,?>)data.get("dataLookupStatus")).get("loan");
            assertEquals(exp.get(key),calculator.lookup(status,((List<?>)data.get("loans")).size()).name());
        }
    }

    @Test @DisplayName("L01: 기존 독립 면제 한도 기대값과 대조")
    void remainingExemption() throws Exception {
        var in=input("L01"); var exp=expected("L01");
        long total=BigDecimal.valueOf(amount(in,"originalPrincipal"))
                .multiply(new BigDecimal(in.get("annualLimitRate").toString())).longValueExact();
        assertEquals(amount(exp,"remainingExemption"),calculator.remainingExemption(total,amount(in,"used")));
    }

    @Test @DisplayName("불명확한 납부·기존재원, 타 대출 및 중복 견적은 보류")
    void invariants() throws Exception {
        // TODO: 기대값 팀 확인 필요 (새 부정 검증: 금액이 불명확한 경우만 검사)
        assertNull(calculator.newRequired(null,0L,0L));
        assertNull(calculator.newRequired(100L,100L,1L));
        assertNull(calculator.remainingExemption(100L,20L,90L));
        var data=scenario("P01"); Quote q=quotes(data).getFirst();
        assertEquals(QuoteStatus.MISSING,calculator.assess(List.of(q),"another-loan",q.executionDate(),q.principal(),
                time(data,"dataAsOf"),DebtRepaymentCalculator.MAX_KRW,DebtRepaymentCalculator.MAX_KRW).status());
        assertEquals(QuoteStatus.AMBIGUOUS,calculator.assess(List.of(q,q),q.loanRef(),q.executionDate(),q.principal(),
                time(data,"dataAsOf"),DebtRepaymentCalculator.MAX_KRW,DebtRepaymentCalculator.MAX_KRW).status());
        assertEquals(QuoteStatus.UNKNOWN_BUDGET,calculator.assess(List.of(q),q.loanRef(),q.executionDate(),q.principal(),
                time(data,"dataAsOf"),null,null).status());
    }
}
