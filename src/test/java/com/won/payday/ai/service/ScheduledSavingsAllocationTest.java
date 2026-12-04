package com.won.payday.ai.service;

import static com.won.payday.ai.service.V5ReservationProjection.row;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.ai.dto.FinancialSnapshot;
import com.won.payday.ai.dto.FinancialSnapshot.*;
import com.won.payday.global.domain.FinanceEnums.LookupStatus;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ScheduledSavingsAllocationTest {
    private static final OffsetDateTime AT=OffsetDateTime.parse("2026-11-25T12:00:00+09:00");
    private static final LocalDate TODAY=AT.toLocalDate(), NEXT=LocalDate.parse("2026-12-25");
    private static final LocalDate NOMINAL=LocalDate.parse("2026-12-05"), DUE=LocalDate.parse("2026-12-07");

    private record Case(FinancialSnapshot data,V5CashflowProjection.Projection cashflow,V5References refs,
                        PlannedCashflowRow flow,AutoTransferRow transfer) {}

    private Case fixture(long amount) {
        var data=mock(FinancialSnapshot.class);
        when(data.dataAsOf()).thenReturn(AT);
        when(data.lookupStatus(anyString())).thenReturn(LookupStatus.SUCCESS);
        var bank=mock(BankAccountRow.class);
        when(bank.syncId()).thenReturn(3L);
        when(data.bankAccounts()).thenReturn(List.of(bank));
        var saving=mock(SavingsContractRow.class);
        when(saving.id()).thenReturn(20L);
        when(saving.syncId()).thenReturn(3L);
        when(saving.status()).thenReturn("ACTIVE");
        when(saving.productType()).thenReturn("SAVINGS");
        when(saving.paymentAccountId()).thenReturn(10L);
        when(saving.institutionCode()).thenReturn("0010001");
        when(saving.sourceAccountKey()).thenReturn("saving-key");
        when(saving.subscribedAt()).thenReturn(LocalDate.parse("2026-01-05"));
        when(saving.maturityDate()).thenReturn(LocalDate.parse("2027-01-05"));
        when(data.savingsContracts()).thenReturn(List.of(saving));
        when(data.financeSyncs()).thenReturn(List.of(proof(1L,"BANK-001",2),proof(2L,"BANK-002",1),
                proof(3L,"BANK-003",2),proof(4L,"BANK-004",0),proof(14L,"BANK-014",1)));
        var transfer=new AutoTransferRow(30L,10L,14L,null,amount,"MONTHLY","05",
                LocalDate.parse("2026-02-05"),NOMINAL,"ACTIVE","MOCK","0010001","saving-key");
        var flow=new PlannedCashflowRow(40L,10L,null,30L,null,null,20L,"AUTO_TRANSFER","saving-dec",
                NOMINAL,DUE,null,null,amount,"SCHEDULED","ESTIMATED","MOCK",null,null,"OUT");
        when(data.autoTransfers()).thenReturn(List.of(transfer));
        when(data.plannedCashflows()).thenReturn(List.of(flow));
        var refs=new V5References(1,UUID.randomUUID(),1,AT);
        var account=refs.register("bank",10L);
        var target=refs.register("saving",20L);
        refs.register("transfer",30L);
        var flowRef=refs.register("flow",40L);
        var ev=refs.evidence(flowRef,"MOCK_BANK",refs.day(DUE),"estimated","예정 현금흐름");
        var obligation=row("obligation_ref",flowRef,"kind","SAVING_CONTRACT","account_ref",account,
                "target_ref",target,"due_day",refs.day(DUE),"required_krw",amount,"paid_krw",0L,
                "existing_funded_krw",0L,"new_required_krw",amount,"certainty","estimated","evidence_ids",ev);
        var cashflow=mock(V5CashflowProjection.Projection.class);
        when(cashflow.selectedPrincipalOnly()).thenReturn(true);
        when(cashflow.existingFunds()).thenReturn(List.of());
        when(cashflow.optionalSavings()).thenReturn(List.of(obligation));
        return new Case(data,cashflow,refs,flow,transfer);
    }

    private static FinanceSyncRow proof(long id,String endpoint,int count) {
        return new FinanceSyncRow(id,"0010001","BANK","test","MOCK_MYDATA",endpoint,
                "SUCCESS",AT,AT,TODAY.minusMonths(3),TODAY,count,true);
    }

    private List<Map<String,Object>> options(Case c) {
        return V5SavingInvestmentAnalysis.mandatorySavings(c.data(),c.refs(),c.cashflow(),TODAY,NEXT,10L);
    }

    @Test
    @DisplayName("P01/P04 독립 예정 적금액을 필수 KEEP으로 정확히 한 번 배정한다")
    void independentScheduledAmountsAreRequired() throws Exception {
        var schema=new V5JsonSchemaValidator();
        try(var in=getClass().getResourceAsStream("/fixtures/verification/v2.1/selected-principal-expected.json")) {
            var fixture=schema.readObject(new String(Objects.requireNonNull(in).readAllBytes(),StandardCharsets.UTF_8));
            for(var p:AnalysisCandidateVerifier.rows(fixture.get("personas"))) {
                if(!List.of("P01","P04").contains(p.get("id"))) continue;
                long amount=AnalysisCandidateVerifier.amount(p.get("saving"));
                var c=fixture(amount);
                var options=options(c);
                assertNotNull(options);
                assertEquals(1,options.size());
                var option=options.getFirst();
                assertEquals(amount,option.get("new_allocation_krw"));
                assertTrue(AnalysisCandidateVerifier.isScheduledSaving(option));
                assertTrue(AnalysisFinancialInputs.rule(option).required());
                assertEquals(amount,AnalysisFinancialInputs.rule(option).limits().minKrw());
                assertEquals(amount,AnalysisFinancialInputs.rule(option).limits().maxKrw());
                assertEquals("estimated",option.get("certainty"));
                assertEquals(List.of(),option.get("existing_funding"));
            }
        }
    }

    @Test
    @DisplayName("대상 불일치·누락·중복 회차 또는 완료 거래는 필수액 0원으로 숨기지 않는다")
    void missingOrConflictingSourceBlocks() {
        var missing=fixture(1000L);
        when(missing.data().plannedCashflows()).thenReturn(List.of());
        assertNull(options(missing));
        var duplicate=fixture(1000L);
        when(duplicate.data().plannedCashflows()).thenReturn(List.of(duplicate.flow(),duplicate.flow()));
        assertNull(options(duplicate));
        var mismatch=fixture(1000L);
        var t=mismatch.transfer();
        when(mismatch.data().autoTransfers()).thenReturn(List.of(new AutoTransferRow(t.id(),t.sourceAccountId(),t.syncId(),
                null,t.amount(),t.cycleCode(),t.cycleDetailCode(),t.startDate(),t.endDate(),t.status(),t.ruleStatus(),
                "0010001","different-key")));
        assertNull(options(mismatch));
        var paid=fixture(1000L);
        var f=paid.flow();
        when(paid.data().transactionMatches()).thenReturn(List.of(new TransactionMatchRow(90L,80L,null,null,null,null,
                null,null,f.id(),"SCHEDULE_PAYMENT",f.amount(),"CONFIRMED",AT)));
        assertNull(options(paid));
    }
}
