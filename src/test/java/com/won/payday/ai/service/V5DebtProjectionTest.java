package com.won.payday.ai.service;

import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.ai.contract.V5WireGuard;
import com.won.payday.ai.dto.FinancialSnapshot;
import com.won.payday.ai.dto.FinancialSnapshot.*;
import com.won.payday.global.domain.FinanceEnums.LookupStatus;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static com.won.payday.ai.service.V5ReservationProjection.row;

class V5DebtProjectionTest {
    private static final OffsetDateTime AT=OffsetDateTime.parse("2026-11-25T12:00:00+09:00");
    private static final LocalDate NEXT=LocalDate.parse("2026-12-24");
    private final V5JsonSchemaValidator schema=new V5JsonSchemaValidator();
    private final V5WireGuard guard=new V5WireGuard(schema);
    private final V5InputProjection input=new V5InputProjection(schema,guard);
    private final V5RequestAssembler assembler=new V5RequestAssembler(schema,guard,input,new V5ReservationProjection(schema,input));
    private final V5DebtProjection service=new V5DebtProjection(assembler,schema);
    private final V5RequestAssembler.Scope scope=new V5RequestAssembler.Scope(1L,UUID.randomUUID(),1L,AT);
    private final V5References refs=new V5References(1L,scope.runId(),1L,AT);

    private Map<?,?> resource(String file) throws Exception {
        try(var in=getClass().getResourceAsStream("/fixtures/verification/v1/"+file)) {
            return schema.readObject(new String(Objects.requireNonNull(in).readAllBytes(),StandardCharsets.UTF_8));
        }
    }
    private static Long amount(Map<?,?> m,String key) { return m.get(key)==null?null:((Number)m.get(key)).longValue(); }

    private FinancialSnapshot data(LookupStatus status) {
        var data=mock(FinancialSnapshot.class);
        when(data.userId()).thenReturn(1L);
        when(data.dataAsOf()).thenReturn(AT);
        when(data.lookupStatus(anyString())).thenReturn(LookupStatus.SUCCESS);
        when(data.lookupStatus("LOAN")).thenReturn(status);
        when(data.financeSyncs()).thenReturn(syncRows(0,0));
        return data;
    }

    private static List<FinanceSyncRow> syncRows(int loans,int repayments) {
        return List.of(sync(1L,"BANK-003","BANK",1),sync(2L,"BANK-008","LOAN",loans),
                sync(3L,"BANK-009","LOAN",loans),sync(4L,"BANK-010","LOAN",repayments));
    }
    private static FinanceSyncRow sync(long id,String endpoint,String scope,int count) {
        return new FinanceSyncRow(id,"0010001",scope,"mock","MOCK_MYDATA",endpoint,"SUCCESS",
                AT,AT,AT.toLocalDate().minusMonths(3),AT.toLocalDate(),count,true);
    }

    @Test @DisplayName("대출 성공 0건과 실패는 공통 분석에서도 구분한다")
    void lookupProjection() throws Exception {
        var cases=(List<?>)resource("expected-results.json").get("cases");
        var c09=(Map<?,?>)cases.stream().map(x->(Map<?,?>)x).filter(x->"C09".equals(x.get("id"))).findFirst().orElseThrow().get("expected");
        var empty=service.project(scope,data(LookupStatus.SUCCESS),refs,NEXT,null);
        var failed=service.project(scope,data(LookupStatus.FAILED),refs,NEXT,null);
        assertEquals(c09.get("successEmpty"),empty.lookup().name());
        assertEquals(c09.get("failed"),failed.lookup().name());
        assertEquals(0L,empty.mandatoryNewKrw());
        assertNull(failed.mandatoryNewKrw());
        assertFalse(failed.unknowns().isEmpty());
    }

    @Test @DisplayName("P01 원천 견적은 가명으로 투영하고 미확인 의무 및 타 분석 참조는 후보로 만들지 않는다")
    void missingScheduleBlocksOption() throws Exception {
        var scenario=(Map<?,?>)resource("debt-inputs.json").get("P01");
        var q=(Map<?,?>)((List<?>)scenario.get("repaymentQuotes")).getFirst();
        var l=(Map<?,?>)((List<?>)scenario.get("loans")).getFirst();
        var data=data(LookupStatus.SUCCESS);
        var loan=mock(LoanRow.class);
        when(loan.id()).thenReturn(10L);
        when(loan.status()).thenReturn("ACTIVE");
        when(loan.balanceAsOf()).thenReturn(AT);
        when(loan.remainingPrincipal()).thenReturn(amount(l,"remainingPrincipal"));
        when(loan.originalLoanAmount()).thenReturn(amount(l,"originalLoanAmount"));
        when(loan.originalLoanDate()).thenReturn(LocalDate.parse((String)l.get("originalLoanDate")));
        when(loan.interestRate()).thenReturn(new BigDecimal(l.get("interestRate").toString()));
        when(loan.overdueAmount()).thenReturn(amount(l,"overdueAmount"));
        when(loan.partialRepaymentAllowed()).thenReturn(true);
        when(loan.maximumPartialRepayment()).thenReturn(amount(l,"maximumPartialRepayment"));
        when(loan.exemptionRuleStatus()).thenReturn("MOCK");
        when(data.loans()).thenReturn(List.of(loan));
        when(data.financeSyncs()).thenReturn(syncRows(1,0));
        when(data.loanRepaymentQuotes()).thenReturn(List.of(new LoanRepaymentQuoteRow(
                11L,10L,LocalDate.parse((String)q.get("executionDate")),amount(q,"principalAmount"),
                amount(q,"prepaymentFeeAmount"),amount(q,"accruedInterestAmount"),amount(q,"settlementInterestAmount"),
                amount(q,"otherSettlementAmount"),amount(q,"totalDebitAmount"),null,null,
                OffsetDateTime.parse((String)q.get("quoteAsOf")),OffsetDateTime.parse((String)q.get("quoteValidUntil")),
                (String)q.get("quoteSource"),(String)q.get("verificationStatus"))));
        var cashflow=mock(V5CashflowProjection.Projection.class);
        // 미확인 약정/출금계좌/납부 일정은 0원으로 가정하지 않는다.
        var calculation=mock(LivingCashflowCalculator.Result.class);
        var baseline=mock(LivingCashflowCalculator.Scenario.class);
        when(calculation.baseline()).thenReturn(baseline);
        when(calculation.unresolved()).thenReturn(true);
        when(cashflow.calculation()).thenReturn(calculation);
        when(cashflow.factFields()).thenReturn(Map.of("allocation_budget_krw",amount(scenario,"allocationBudget")));
        var result=service.project(scope,data,refs,NEXT,cashflow);
        assertNull(result.mandatoryNewKrw());
        assertNull(result.optionalBudgetCap());
        assertFalse(result.unknowns().isEmpty());
        assertFalse(schema.writeJson(result.debt()).contains("P01-"));
        var context=row("run_id",scope.runId().toString(),"snapshot_id","snapshot-test","revision",1,"data_version",1,
                "contract_version","5.0.0-review","calculation_policy_version",DebtRepaymentCalculator.POLICY,
                "score_policy_version","review","currency","KRW","rate_unit","DECIMAL_RATIO","tax_basis","UNKNOWN",
                "timezone","Asia/Seoul","comparison_end_day",refs.day(LocalDate.parse((String)scenario.get("comparisonEndDate"))),
                "next_payday",refs.day(NEXT));
        var response=service.quoteCalculation(scope,data,refs,result,context,"req-test",
                refs.ref("loan",10L),LocalDate.parse((String)q.get("executionDate")),amount(q,"principalAmount"),
                amount(scenario,"assignedBudget"),amount(scenario,"availableAllocationAmount"));
        assertNull(response.get("option"));
        assertEquals("REJECTED",response.get("status"));
        var cases=(List<?>)resource("expected-results.json").get("cases");
        var expected=(Map<?,?>)cases.stream().map(x->(Map<?,?>)x).filter(x->"L04".equals(x.get("id"))).findFirst().orElseThrow().get("expected");
        assertEquals(amount(expected,"totalDebit"),((Number)response.get("amount_krw")).longValue());
        assertEquals(List.of(),service.factPackOptions(scope,refs,List.of(response)));
        assertThrows(IllegalArgumentException.class,()->service.quoteCalculation(scope,data,refs,result,context,"req-other",
                "foreign-loan",LocalDate.parse((String)q.get("executionDate")),amount(q,"principalAmount"),
                amount(scenario,"assignedBudget"),amount(scenario,"availableAllocationAmount")));
    }
}
