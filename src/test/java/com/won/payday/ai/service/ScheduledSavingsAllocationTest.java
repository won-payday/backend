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

    private Map<?,?> independentCase(String file,String id,String field) throws Exception {
        var schema=new V5JsonSchemaValidator();
        try(var in=getClass().getResourceAsStream("/fixtures/verification/v1/"+file)) {
            var root=schema.readObject(new String(Objects.requireNonNull(in).readAllBytes(),StandardCharsets.UTF_8));
            return (Map<?,?>)((List<?>)root.get("cases")).stream().map(x->(Map<?,?>)x)
                    .filter(x->id.equals(x.get("id"))).findFirst().orElseThrow().get(field);
        }
    }

    private List<Map<String,Object>> scheduledEffects(LocalDate processing, long monthlyLimit,
            Long minimum, boolean complete, java.math.BigDecimal tax) throws Exception {
        var scenario=independentCase("case-inputs.json","S13","inputs");
        var deposits=(List<?>)scenario.get("deposits");
        var planned=(Map<?,?>)deposits.getLast();
        long principal=((Number)planned.get("amount")).longValue();
        var maturity=LocalDate.parse((String)scenario.get("maturityDate"));
        var baseRate=new java.math.BigDecimal(scenario.get("baseRate").toString());
        var bonusRate=new java.math.BigDecimal(scenario.get("bonusRate").toString());
        var c=fixture(principal);
        var data=c.data();
        var refs=c.refs();
        var contract=data.savingsContracts().getFirst();
        var completed=new java.util.ArrayList<SavingsDepositRow>();
        long balance=0L;
        int recognized=0;
        for(var raw:deposits) {
            var d=(Map<?,?>)raw;
            if("PLANNED".equals(d.get("status"))) continue;
            long amount=((Number)d.get("amount")).longValue();
            var date=LocalDate.parse((String)d.get("date"));
            boolean auto="RECOGNIZED".equals(d.get("status"));
            if(auto) recognized++;
            balance+=amount;
            long id=100L+completed.size();
            refs.register("deposit",id);
            completed.add(new SavingsDepositRow(id,20L,4L,null,date,date.atStartOfDay().atOffset(AT.getOffset()),
                    "DEPOSIT",amount,balance,completed.size()+1,auto?"AUTO_TRANSFER":"DIRECT","COMPLETED",null));
        }
        when(contract.productId()).thenReturn(21L);
        when(contract.appliedTermsId()).thenReturn(22L);
        when(contract.accumulationType()).thenReturn("FLEXIBLE");
        when(contract.appliedBaseRate()).thenReturn(baseRate);
        when(contract.balance()).thenReturn(balance);
        when(contract.balanceAsOf()).thenReturn(AT);
        when(contract.monthlyDepositLimit()).thenReturn(monthlyLimit);
        when(contract.plannedMonthlyAmount()).thenReturn(principal);
        when(contract.taxRate()).thenReturn(tax);
        when(data.savingsDeposits()).thenReturn(List.copyOf(completed));
        when(data.financeSyncs()).thenReturn(List.of(proof(1L,"BANK-001",2),proof(2L,"BANK-002",1),
                proof(3L,"BANK-003",2),proof(4L,"BANK-004",completed.size()+(complete?0:1)),
                proof(14L,"BANK-014",1)));
        var schema=new V5JsonSchemaValidator();
        refs.register("product",21L);
        refs.register("terms",22L);
        refs.register("benefit",23L);
        refs.register("benefit-progress",24L);
        // Mockito의 thenReturn 인수 계산 중 다른 mock을 호출하지 않는다.
        LocalDate subscribedAt=contract.subscribedAt();
        when(data.productTerms()).thenReturn(List.of(new ProductTermsRow(22L,21L,"MOCK-CONTRACT-S13",
                subscribedAt,null,null,null,"UNKNOWN",schema.writeJson(row("source","MOCK_CONTRACT",
                        "publicProductKey","FREE","base_rate",baseRate,"monthly_limit",monthlyLimit)))));
        var benefit=mock(SavingsBenefitRow.class);
        when(benefit.id()).thenReturn(23L);
        when(benefit.termsId()).thenReturn(22L);
        when(benefit.conditionCode()).thenReturn("AUTO_TRANSFER_11");
        when(benefit.maturityRequired()).thenReturn(true);
        when(benefit.thresholdCount()).thenReturn(11);
        when(benefit.minimumEligibleAmount()).thenReturn(minimum);
        when(benefit.bonusRate()).thenReturn(bonusRate);
        when(data.savingsBenefits()).thenReturn(List.of(benefit));
        when(data.savingsBenefitProgress()).thenReturn(List.of(new SavingsBenefitProgressRow(24L,20L,23L,
                subscribedAt,maturity.minusDays(1),maturity.minusDays(1),null,null,recognized,
                "CONDITIONAL",AT,"MOCK",22L)));
        // S13 12/07 처리월 및 합성 같은 달 경계. 원본 약정/시연 Seed를 변경하지 않는다.
        when(data.plannedCashflows()).thenReturn(List.of(new PlannedCashflowRow(40L,10L,null,30L,null,null,20L,
                "AUTO_TRANSFER","saving-test",processing.equals(DUE)?NOMINAL:processing,processing,
                null,null,principal,"SCHEDULED","ESTIMATED","MOCK",null,null,"OUT")));
        var scope=new V5RequestAssembler.Scope(1L,refs.serverMapping().runId(),1L,AT);
        var context=row("run_id",scope.runId().toString(),"snapshot_id","synthetic-s13","revision",1,"data_version",1,
                "contract_version","5.0.0-review","calculation_policy_version","test","score_policy_version","test",
                "currency","KRW","rate_unit","DECIMAL_RATIO","tax_basis","UNKNOWN","timezone","Asia/Seoul",
                "comparison_end_day",refs.day(NEXT),"next_payday",refs.day(NEXT));
        var prepared=new V5SavingInvestmentAnalysis.Prepared(scope,context,Map.of(),Map.of(),List.of(),List.of(),
                List.of(),0L,1L,List.of(),List.of());
        var item=row("option_id",AnalysisCandidateVerifier.SCHEDULED_SAVING_PREFIX+refs.ref("flow",40L),
                "purpose","SAVING_DEPOSIT","target_ref",refs.ref("saving",20L),"account_ref",refs.ref("bank",10L),
                "obligation_ref",refs.ref("flow",40L),"new_allocation_krw",principal,"execution_total_krw",principal,
                "execution_day",refs.day(processing),"existing_funding",List.of(),
                "evidence_refs",List.of("ev-"+refs.ref("flow",40L)));
        var service=new V5SavingInvestmentAnalysis(mock(V5RequestAssembler.class),schema,new AssetCompositionCalculator());
        return service.scheduledContributionEffects(scope,data,refs,prepared,item);
    }

    @Test
    @DisplayName("S13 다음 달 KEEP 30만원은 처리월 한도를 사용하고 기본·우대이자를 조건부로 구분한다")
    void nextMonthKeepShowsConditionalInterest() throws Exception {
        var effects=scheduledEffects(DUE,500000L,300000L,true,null);
        assertEquals(List.of("GENERAL_INTEREST","BONUS_INTEREST"),effects.stream().map(e->e.get("metric")).toList());
        // 독립 S13의 300,000 × 2.5% × 29/365 = 595원(원 미만 절사).
        assertEquals(595L,AnalysisCandidateVerifier.amount(effects.getFirst().get("amount_krw")));
        var expected=independentCase("expected-results.json","S13","expected");
        assertEquals(((Number)expected.get("bonusDifference")).longValue(),
                AnalysisCandidateVerifier.amount(effects.getLast().get("amount_krw")));
        assertTrue(effects.stream().allMatch(e->"PRE_TAX".equals(e.get("tax_basis"))
                && "conditional".equals(e.get("certainty")) && ((Number)e.get("comparison_end_day")).intValue()==41));
    }

    @Test
    @DisplayName("최소 인정액 미확인 null과 명시적 0을 구분하고 다른 우대 조건은 유지한다")
    void unknownRecognitionMinimumNeverProducesBonus() throws Exception {
        var unknown=scheduledEffects(DUE,500000L,null,true,null);
        assertEquals(List.of("GENERAL_INTEREST"),unknown.stream().map(e->e.get("metric")).toList());
        assertEquals(595L,AnalysisCandidateVerifier.amount(unknown.getFirst().get("amount_krw")));
        var taxed=scheduledEffects(DUE,500000L,null,true,new java.math.BigDecimal("0.154"));
        assertEquals(List.of("GENERAL_INTEREST","OTHER"),taxed.stream().map(e->e.get("metric")).toList());
        assertEquals(503L,AnalysisCandidateVerifier.amount(taxed.getLast().get("amount_krw")));

        // 0은 실제로 근거가 확인되어 명시된 경우를 가정한 합성 경계이며, 현재 Seed의 null을 변경하지 않는다.
        var noMinimum=scheduledEffects(DUE,500000L,0L,true,null);
        assertEquals(List.of("GENERAL_INTEREST","BONUS_INTEREST"),noMinimum.stream().map(e->e.get("metric")).toList());
        assertEquals(((Number)independentCase("expected-results.json","S13","expected").get("bonusDifference")).longValue(),
                AnalysisCandidateVerifier.amount(noMinimum.getLast().get("amount_krw")));
        assertTrue(scheduledEffects(DUE,500000L,0L,false,null).isEmpty());
        assertFalse(V5SavingInvestmentAnalysis.meetsKnownRecognitionMinimum(null,300000L));
        assertFalse(V5SavingInvestmentAnalysis.meetsKnownRecognitionMinimum(-1L,300000L));
        assertFalse(V5SavingInvestmentAnalysis.meetsKnownRecognitionMinimum(0L,null));
        assertFalse(V5SavingInvestmentAnalysis.meetsKnownRecognitionMinimum(0L,0L));
        assertFalse(V5SavingInvestmentAnalysis.meetsKnownRecognitionMinimum(300001L,300000L));
        assertTrue(V5SavingInvestmentAnalysis.meetsKnownRecognitionMinimum(300000L,300000L));
        assertTrue(V5SavingInvestmentAnalysis.meetsKnownRecognitionMinimum(0L,300000L));
    }

    @Test
    @DisplayName("최소 인정액 미달은 우대만 제외하고 세전 기본이자는 세율 미확인에도 남긴다")
    void minimumAndTaxOnlyLimitTheirOwnEffects() throws Exception {
        var below=scheduledEffects(DUE,500000L,350000L,true,null);
        assertEquals(List.of("GENERAL_INTEREST"),below.stream().map(e->e.get("metric")).toList());
        assertEquals(595L,AnalysisCandidateVerifier.amount(below.getFirst().get("amount_krw")));
        var taxed=scheduledEffects(DUE,500000L,350000L,true,new java.math.BigDecimal("0.154"));
        assertEquals(List.of("GENERAL_INTEREST","OTHER"),taxed.stream().map(e->e.get("metric")).toList());
        assertEquals("AFTER_TAX",taxed.getLast().get("tax_basis"));
        assertEquals(503L,AnalysisCandidateVerifier.amount(taxed.getLast().get("amount_krw")));
    }

    @Test
    @DisplayName("동일 월 완료액·예정액 합산 한도 초과 또는 조회 불완전은 효과를 보류한다")
    void monthlyLimitAndMissingHistoryBlockEffects() throws Exception {
        // 11월 완료 30만원 + 11월 예정 30만원: 50만원 한도를 초과한다.
        assertTrue(scheduledEffects(TODAY.plusDays(1),500000L,300000L,true,null).isEmpty());
        assertFalse(scheduledEffects(TODAY.plusDays(1),600000L,300000L,true,null).isEmpty());
        assertTrue(scheduledEffects(DUE,299999L,300000L,true,null).isEmpty());
        assertTrue(scheduledEffects(DUE,500000L,300000L,false,null).isEmpty());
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
