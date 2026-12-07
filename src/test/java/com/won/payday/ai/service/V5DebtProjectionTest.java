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

    @Test @DisplayName("D01 최신 상품 약정 대신 고객 적용 약정과 계약 금리를 투영한다")
    void independentAppliedTermsAreNotReplacedByLatest() throws Exception {
        var in=(Map<?,?>)((List<?>)resource("case-inputs.json").get("cases")).stream().map(x->(Map<?,?>)x)
                .filter(x->"D01".equals(x.get("id"))).findFirst().orElseThrow().get("inputs");
        var exp=(Map<?,?>)((List<?>)resource("expected-results.json").get("cases")).stream().map(x->(Map<?,?>)x)
                .filter(x->"D01".equals(x.get("id"))).findFirst().orElseThrow().get("expected");
        var appliedRate=new BigDecimal(in.get("appliedRate").toString());
        var latestRate=new BigDecimal(in.get("latestRate").toString());
        // 원본 논리 약정 ID를 서로 다른 내부 숫자 ID로 연결하는 합성 어댑터.
        var ids=Map.of(in.get("appliedTermsId"),30L,in.get("latestTermsId"),31L);
        long applied=ids.get(exp.get("usedTermsId")), latest=ids.get(in.get("latestTermsId"));
        var data=data(LookupStatus.SUCCESS);
        var loan=mock(LoanRow.class);
        when(loan.id()).thenReturn(10L);
        when(loan.repayAccountId()).thenReturn(null);
        when(loan.appliedTermsId()).thenReturn(ids.get(in.get("appliedTermsId")));
        when(loan.productId()).thenReturn(40L);
        when(loan.status()).thenReturn("ACTIVE");
        when(loan.balanceAsOf()).thenReturn(AT);
        when(loan.remainingPrincipal()).thenReturn(1000000L);
        when(loan.originalLoanAmount()).thenReturn(1000000L);
        when(loan.originalLoanDate()).thenReturn(LocalDate.parse("2025-01-01"));
        when(loan.interestRate()).thenReturn(appliedRate);
        when(loan.overdueAmount()).thenReturn(0L);
        when(loan.partialRepaymentAllowed()).thenReturn(false);
        // D01은 적용 약정/금리 사례이며 면제 규칙 근거는 제공하지 않는다.
        // 운영 DB의 NOT NULL enum 계약에 따라 미확인을 명시한다.
        when(loan.exemptionRuleStatus()).thenReturn("UNKNOWN");
        when(data.loans()).thenReturn(List.of(loan));
        when(data.financeSyncs()).thenReturn(syncRows(1,0));
        when(data.productTerms()).thenReturn(List.of(
                new ProductTermsRow(latest,40L,"T-V2",LocalDate.parse("2026-01-01"),null,null,null,
                        "UNKNOWN",schema.writeJson(row("source","MOCK_CONTRACT","interest_rate",latestRate,"quote_source","MOCK_BANK"))),
                new ProductTermsRow(applied,40L,"T-V1",LocalDate.parse("2024-01-01"),LocalDate.parse("2025-12-31"),null,null,
                        "UNKNOWN",schema.writeJson(row("source","MOCK_CONTRACT","interest_rate",appliedRate,"quote_source","MOCK_BANK")))));
        when(data.financialProducts()).thenReturn(List.of(new FinancialProductRow(40L,"0010001","모의 상품","LOAN","UNKNOWN","UNKNOWN")));
        var cashflow=mock(V5CashflowProjection.Projection.class);
        var calculation=mock(LivingCashflowCalculator.Result.class);
        when(calculation.baseline()).thenReturn(mock(LivingCashflowCalculator.Scenario.class));
        when(calculation.unresolved()).thenReturn(true);
        when(cashflow.calculation()).thenReturn(calculation);
        when(cashflow.factFields()).thenReturn(Map.of("allocation_budget_krw",1000000L));
        var result=service.project(scope,data,refs,NEXT,cashflow);
        var contracts=(List<?>)result.debt().get("contracts");
        assertEquals(1,contracts.size());
        var projected=(Map<?,?>)contracts.getFirst();
        assertEquals(refs.ref("terms",applied),projected.get("terms_ref"));
        assertNotEquals(refs.ref("terms",latest),projected.get("terms_ref"));
        assertEquals(0,new BigDecimal(exp.get("usedRate").toString()).compareTo(
                new BigDecimal(projected.get("contract_rate").toString())));
        assertNull(projected.get("fee_exemption_remaining_krw"));
        // 미확인 출금계좌를 검산 성공으로 바꾸지 않는다.
        assertNull(result.mandatoryNewKrw());
    }

    @Test @DisplayName("P01 원천 견적은 가명으로 투영하고 미확인 의무 및 타 분석 참조는 후보로 만들지 않는다")
    void missingScheduleBlocksOption() throws Exception {
        var scenario=(Map<?,?>)resource("debt-inputs.json").get("P01");
        var q=(Map<?,?>)((List<?>)scenario.get("repaymentQuotes")).getFirst();
        var l=(Map<?,?>)((List<?>)scenario.get("loans")).getFirst();
        var data=data(LookupStatus.SUCCESS);
        var loan=mock(LoanRow.class);
        when(loan.id()).thenReturn(10L);
        when(loan.repayAccountId()).thenReturn(null);
        when(loan.appliedTermsId()).thenReturn(null);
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
        assertThrows(IllegalStateException.class,()->service.quoteCalculation(scope,data,refs,result,context,"req-other",
                "foreign-loan",LocalDate.parse((String)q.get("executionDate")),amount(q,"principalAmount"),
                amount(scenario,"assignedBudget"),amount(scenario,"availableAllocationAmount")));
    }

    @Test @DisplayName("대출 조회 성공이라도 목록 근거가 누락되거나 최신 건수가 불일치하면 미확인")
    void incompleteLookupCannotConfirmNoLoan() {
        var data=data(LookupStatus.SUCCESS);
        when(data.financeSyncs()).thenReturn(List.of(sync(3L,"BANK-009","LOAN",0),sync(4L,"BANK-010","LOAN",0)));
        assertNull(service.project(scope,data,refs,NEXT,null).mandatoryNewKrw());
        assertEquals(LookupStatus.PARTIAL,V5DebtProjection.verifiedLoanLookupStatus(data));
        when(data.financeSyncs()).thenReturn(syncRows(1,0));
        assertNull(service.project(scope,data,refs,NEXT,null).mandatoryNewKrw());
    }

    @Test @DisplayName("정상 조건부 후보·동일 종료일 비용·CALC 및 fact_pack 연결을 검증한다")
    void eligibleQuoteAndFactPack() throws Exception {
        var scenario=(Map<?,?>)resource("debt-inputs.json").get("P01");
        var l=(Map<?,?>)((List<?>)scenario.get("loans")).getFirst();
        var cases=(List<?>)resource("case-inputs.json").get("cases");
        var c05=(Map<?,?>)cases.stream().map(x->(Map<?,?>)x).filter(x->"C05".equals(x.get("id")))
                .findFirst().orElseThrow().get("inputs");
        // C05는 이전 독립 배분 사례의 필수 납부액이다. 현재 P01 DB 회차별 약정과 동일하다고 가정하지 않는다.
        var plan=(Map<?,?>)((List<?>)c05.get("plans")).getFirst();
        long required=amount(plan,"requiredDebt");
        long budget=amount(scenario,"allocationBudget");
        LocalDate today=AT.toLocalDate(), due=LocalDate.parse("2026-12-15");
        LocalDate end=LocalDate.parse((String)scenario.get("comparisonEndDate"));
        LocalDate orig=LocalDate.parse((String)l.get("originalLoanDate"));
        var data=data(LookupStatus.SUCCESS);
        var loan=new LoanRow(10L,21L,3L,30L,orig,amount(l,"originalLoanAmount"),null,"NEW",orig,
                end,amount(l,"remainingPrincipal"),AT,new BigDecimal(l.get("interestRate").toString()),
                "FIXED","INSTALLMENT",15,due,0L,true,1L,amount(l,"maximumPartialRepayment"),
                new BigDecimal(l.get("prepaymentFeeRate").toString()),null,orig,today.plusDays(5),
                amount(l,"exemptionLimitTotal"),amount(l,"exemptionLimitUsed"),amount(l,"exemptionRemainingAmount"),
                LocalDate.parse((String)l.get("nextExemptionDate")),"MOCK","ACTIVE",31L,orig,end,null,null,null,null);
        // TODO: 기대값 팀 확인 필요 — 최소액·만기·금리기간은 정상 경로 검증용 합성 조건이며 시연 약정 수정 아님.
        when(data.loans()).thenReturn(List.of(loan));
        when(data.financeSyncs()).thenReturn(syncRows(1,0));
        var account=(Map<?,?>)((List<?>)scenario.get("accounts")).getFirst();
        when(data.bankAccounts()).thenReturn(List.of(new BankAccountRow(21L,"0010001","DEMAND_DEPOSIT","ACTIVE",
                false,amount(account,"balance"),amount(account,"withdrawableAmount"),"KRW",AT,1L)));
        when(data.paydaySettings()).thenReturn(List.of(new PaydaySettingRow(22L,21L,25,"PREVIOUS_BUSINESS_DAY",21L,true,AT)));
        when(data.productTerms()).thenReturn(List.of(new ProductTermsRow(30L,31L,"mock-review",orig,null,null,null,
                "UNKNOWN","{\"source\":\"MOCK_CONTRACT\",\"interest_rate\":0.045,\"quote_source\":\"MOCK_BANK\"}")));
        when(data.financialProducts()).thenReturn(List.of(new FinancialProductRow(31L,"0010001","모의 상품","LOAN","UNKNOWN","UNKNOWN")));
        when(data.loanSchedules()).thenReturn(List.of(new LoanScheduleRow(40L,10L,1,due,null,null,null,"SCHEDULED","MOCK",AT)));
        when(data.plannedCashflows()).thenReturn(List.of(new PlannedCashflowRow(41L,21L,null,null,40L,null,null,
                "LOAN","TEST-DUE",due,due,null,null,required,"SCHEDULED","ESTIMATED","MOCK",null,null,"OUT")));
        var quotes=new ArrayList<LoanRepaymentQuoteRow>();
        for (Object raw : (List<?>)scenario.get("repaymentQuotes")) {
            var q=(Map<?,?>)raw;
            quotes.add(new LoanRepaymentQuoteRow(50L+quotes.size(),10L,LocalDate.parse((String)q.get("executionDate")),
                    amount(q,"principalAmount"),amount(q,"prepaymentFeeAmount"),amount(q,"accruedInterestAmount"),
                    amount(q,"settlementInterestAmount"),amount(q,"otherSettlementAmount"),amount(q,"totalDebitAmount"),
                    null,null,OffsetDateTime.parse((String)q.get("quoteAsOf")),OffsetDateTime.parse((String)q.get("quoteValidUntil")),
                    (String)q.get("quoteSource"),(String)q.get("verificationStatus")));
        }
        when(data.loanRepaymentQuotes()).thenReturn(quotes);
        assembler.registerSources(scope,data,refs);
        String accountRef=refs.ref("bank",21L), flowRef=refs.ref("flow",41L), loanRef=refs.ref("loan",10L);
        var ev=refs.evidence(flowRef,"MOCK_BANK",refs.day(due),"estimated","예정 현금흐름");
        var obligation=row("obligation_ref",flowRef,"kind","LOAN","account_ref",accountRef,"target_ref",null,
                "due_day",refs.day(due),"required_krw",required,"paid_krw",0L,"existing_funded_krw",0L,
                "new_required_krw",required,"certainty","estimated","evidence_ids",ev);
        var days=today.datesUntil(NEXT).map(day->new LivingCashflowCalculator.DailyBalance(accountRef,day,
                day.isBefore(due)?0L:-required,ev)).toList();
        var baseline=new LivingCashflowCalculator.Scenario("baseline","estimated",0L,0L,required,0L,
                due,null,required,days,ev);
        var cashflow=new V5CashflowProjection.Projection(new LivingCashflowCalculator.Result(baseline,baseline,List.of()),
                row("allocation_budget_krw",budget,"mandatory_need_krw",required),List.of(),List.of(),
                List.of(obligation),List.of(),List.of(),LivingCashflowCalculator.POLICY);
        var context=row("run_id",scope.runId().toString(),"snapshot_id","snapshot-test","revision",1,"data_version",1,
                "contract_version","5.0.0-review","calculation_policy_version",DebtRepaymentCalculator.POLICY,
                "score_policy_version","review","currency","KRW","rate_unit","DECIMAL_RATIO","tax_basis","UNKNOWN",
                "timezone","Asia/Seoul","comparison_end_day",refs.day(end),"next_payday",refs.day(NEXT));
        var analysis=new V5DebtAnalysis(service,schema);
        var mandatoryRefs=refs.fork();
        var mandatoryOnly=service.projectMandatory(scope,data,mandatoryRefs,NEXT,cashflow,AT);
        var prepared=analysis.prepare(scope,data,refs,context,cashflow);
        assertEquals(required,prepared.projection().mandatoryNewKrw());
        assertEquals(required,mandatoryOnly.mandatoryNewKrw());
        assertEquals(prepared.projection().obligations(),mandatoryOnly.obligations());
        assertEquals(prepared.projection().unknowns(),mandatoryOnly.unknowns());
        assertTrue(mandatoryOnly.quotes().isEmpty());
        assertTrue(mandatoryRefs.save().liveQuoteDeadlines().isEmpty());
        assertFalse(prepared.projection().quotes().isEmpty());
        assertEquals(1,prepared.obligations().size());
        assertEquals(loanRef,prepared.obligations().getFirst().get("target_ref"));
        assertEquals("estimated",prepared.obligations().getFirst().get("certainty"));
        assertTrue(prepared.unknowns().isEmpty(),prepared.unknowns().toString());
        var q002=quotes.get(1);
        var option=prepared.options().stream().filter(o->refs.ref("quote",q002.id()).equals(o.get("quote_ref")))
                .findFirst().orElseThrow();
        assertEquals("CONDITIONAL",option.get("validation_status"));
        var range=(Map<?,?>)option.get("amount_range");
        assertEquals(q002.totalDebitAmount(),amount(range,"min_krw"));
        assertEquals(q002.totalDebitAmount(),amount(range,"max_krw"));
        assertEquals(q002.totalDebitAmount(),amount(option,"new_allocation_krw"));
        assertEquals(List.of(),option.get("existing_funding"));
        var expectedCases=(List<?>)resource("expected-results.json").get("cases");
        var l12=(Map<?,?>)expectedCases.stream().map(x->(Map<?,?>)x).filter(x->"L12".equals(x.get("id")))
                .findFirst().orElseThrow().get("expected");
        var calc=analysis.calculate(scope,data,refs,prepared,"req-cost",row("operation","DEBT_EFFECT",
                "inputs",row("target_ref",loanRef,"amount_krw",q002.principalAmount(),
                        "execution_day",refs.day(q002.executionDate()),"comparison_end_day",refs.day(end)),
                "evidence_ids",List.of("ev-"+loanRef)));
        assertEquals(amount(l12,"comparisonCostDifference"),amount(calc,"amount_krw"));
        assertEquals("CONDITIONAL",calc.get("status"));
        var payment=analysis.calculate(scope,data,refs,prepared,"req-required",row("operation","REQUIRED_PAYMENT",
                "inputs",row("target_ref",flowRef),"evidence_ids",ev));
        assertEquals(required,amount(payment,"amount_krw"));
        var foreign=analysis.calculate(scope,data,refs,prepared,"req-foreign",
                row("operation","DEBT_QUOTE","inputs",row("target_ref","other-loan","amount_krw",q002.principalAmount(),
                        "execution_day",refs.day(q002.executionDate())),"evidence_ids",ev));
        assertRejected(foreign,"req-foreign","CALC_TARGET_INVALID");
        var missing=analysis.calculate(scope,data,refs,prepared,"req-missing",
                row("operation","REQUIRED_PAYMENT","inputs",row("target_ref","other-obligation"),"evidence_ids",ev));
        assertRejected(missing,"req-missing","CALC_OBLIGATION_INVALID");
        var late=analysis.calculate(scope,data,refs,prepared,"req-late",row("operation","DEBT_QUOTE",
                "inputs",row("target_ref",loanRef,"amount_krw",q002.principalAmount(),"execution_day",refs.day(NEXT)),"evidence_ids",ev));
        assertRejected(late,"req-late","CALC_EXECUTION_DAY_INVALID");
        var differentEnd=analysis.calculate(scope,data,refs,prepared,"req-end",row("operation","DEBT_EFFECT",
                "inputs",row("target_ref",loanRef,"amount_krw",q002.principalAmount(),
                        "execution_day",refs.day(q002.executionDate()),"comparison_end_day",refs.day(end)+1),"evidence_ids",ev));
        assertRejected(differentEnd,"req-end","CALC_COMPARISON_END_INVALID");
        var unsupported=analysis.calculate(scope,data,refs,prepared,"req-operation",
                row("operation","CASHFLOW","inputs",row("scenario_id",null),"evidence_ids",ev));
        assertRejected(unsupported,"req-operation","CALC_OPERATION_INVALID");
        var invalidAmount=analysis.calculate(scope,data,refs,prepared,"req-amount",row("operation","DEBT_QUOTE",
                "inputs",row("target_ref",loanRef,"amount_krw",0L,"execution_day",0),"evidence_ids",ev));
        assertRejected(invalidAmount,"req-amount","CALC_INPUT_INVALID");
        var excessAmount=analysis.calculate(scope,data,refs,prepared,"req-excess",row("operation","DEBT_QUOTE",
                "inputs",row("target_ref",loanRef,"amount_krw",loan.remainingPrincipal()+1L,"execution_day",0),"evidence_ids",ev));
        assertRejected(excessAmount,"req-excess","CALC_AMOUNT_INVALID");
        var invalidEvidence=analysis.calculate(scope,data,refs,prepared,"req-evidence",row("operation","DEBT_QUOTE",
                "inputs",row("target_ref",loanRef,"amount_krw",q002.principalAmount(),"execution_day",0),"evidence_ids",List.of("foreign-secret")));
        assertRejected(invalidEvidence,"req-evidence","CALC_EVIDENCE_INVALID");
        assertFalse(schema.writeJson(invalidEvidence).contains("foreign-secret"));
        var wrongScope=new V5RequestAssembler.Scope(2L,scope.runId(),1L,AT);
        assertThrows(IllegalStateException.class,()->analysis.calculate(wrongScope,data,refs,prepared,"req-wrong",Map.of()));
        var wrongContext=new LinkedHashMap<>(context);
        wrongContext.put("data_version",2L);
        var invalidPrepared=new V5DebtAnalysis.Prepared(prepared.projection(),wrongContext,prepared.calculations(),
                prepared.options(),prepared.obligations(),prepared.unknowns());
        assertThrows(IllegalStateException.class,()->analysis.calculate(scope,data,refs,invalidPrepared,"req-wrong",Map.of()));
        // 형식 fixture의 금융값을 그대로 사용하지 않고 실제 계산과 같은 공통 의무/예산만 연결한다.
        Map<String,Object> fact;
        try(var in=getClass().getResourceAsStream("/fixtures/ai/personas-v5/shape/wire-fact-pack-response.json")) {
            var wire=schema.readObject(new String(Objects.requireNonNull(in).readAllBytes(),StandardCharsets.UTF_8));
            fact=schema.readObject(schema.writeJson(wire.get("payload")));
        }
        var facts=V5RequestAssembler.object(fact.get("facts"));
        facts.put("allocation_budget_krw",budget);
        facts.put("available_allocation_krw",budget);
        facts.put("mandatory_need_krw",required);
        fact.put("discretionary_krw",budget-required);
        fact.put("obligations",List.of(obligation));
        fact.put("existing_funds",List.of());
        fact.put("options",List.of());
        fact.put("unknowns",List.of());
        fact.put("evidence_ids",ev);
        var sections=new V5RequestAssembler.Sections(List.of(),List.of(),List.of(),List.of(),
                LivingCashflowCalculator.POLICY,Map.of(),Map.of(),budget,fact,List.of());
        var combined=analysis.combine(scope,refs,sections,prepared);
        assertEquals(1,((List<?>)combined.serverFactPack().get("obligations")).size());
        assertEquals(prepared.options().size(),((List<?>)combined.serverFactPack().get("options")).size());
        assertEquals(required,amount(V5RequestAssembler.object(combined.serverFactPack().get("facts")),"mandatory_need_krw"));
        assertEquals(prepared.calculations().size(),combined.calculationResults().size());
        // #141: 같은 원천 asOf에서도 실제 견적 만료 정각부터 사용 불가. 기존 금융 기대값은 그대로 사용한다.
        for (var at : List.of(q002.quoteValidUntil().minusNanos(1000),q002.quoteValidUntil(),
                q002.quoteValidUntil().plusNanos(1000))) {
            var freshRefs=new V5References(1L,scope.runId(),1L,AT);
            freshRefs.restore(refs.save());
            freshRefs.evidence(flowRef,"MOCK_BANK",freshRefs.day(due),"estimated","예정 현금흐름");
            var latest=analysis.prepare(scope,data,freshRefs,context,cashflow,at);
            boolean valid=at.isBefore(q002.quoteValidUntil());
            String quoteRef=freshRefs.ref("quote",q002.id());
            assertEquals(required,latest.projection().mandatoryNewKrw());
            assertEquals(valid,latest.options().stream().anyMatch(o->quoteRef.equals(o.get("quote_ref"))));
            assertEquals(valid,freshRefs.save().liveQuoteDeadlines().containsKey(quoteRef));
            var quoteResult=analysis.calculate(scope,data,freshRefs,latest,"req-freshness",row("operation","DEBT_QUOTE",
                    "inputs",row("target_ref",loanRef,"amount_krw",q002.principalAmount(),
                            "execution_day",freshRefs.day(q002.executionDate())),
                    "evidence_ids",List.of("ev-"+loanRef)));
            if(valid) {
                assertEquals(q002.totalDebitAmount(),amount(quoteResult,"amount_krw"));
                assertNotNull(quoteResult.get("option"));
            } else {
                assertNull(quoteResult.get("amount_krw"));
                assertNull(quoteResult.get("option"));
                var effect=analysis.calculate(scope,data,freshRefs,latest,"req-expired-effect",row("operation","DEBT_EFFECT",
                        "inputs",row("target_ref",loanRef,"amount_krw",q002.principalAmount(),
                                "execution_day",freshRefs.day(q002.executionDate()),"comparison_end_day",freshRefs.day(end)),
                        "evidence_ids",List.of("ev-"+loanRef)));
                assertNull(effect.get("amount_krw"));
            }
        }
        // DB의 quote_as_of는 NOT NULL이다. 합성 입력의 결측 발급시각과 원천 기준 이후 발급 견적은
        // 투영 및 CALC 후보 양쪽에서 제외하고 동일 원천의 유효 견적 증빙을 그대로 유지한다.
        var outside=new ArrayList<>(quotes);
        long outsideId=901L;
        for (var issued : new OffsetDateTime[]{null,AT.plusSeconds(1)}) {
            outside.add(new LoanRepaymentQuoteRow(outsideId++,q002.loanId(),q002.executionDate(),
                    q002.principalAmount(),q002.prepaymentFeeAmount(),q002.accruedInterestAmount(),
                    q002.settlementInterestAmount(),q002.otherSettlementAmount(),q002.totalDebitAmount(),
                    q002.comparisonEndDate(),q002.comparisonInterestAmount(),issued,q002.quoteValidUntil(),
                    q002.quoteSource(),q002.verificationStatus()));
        }
        when(data.loanRepaymentQuotes()).thenReturn(outside);
        var filteredRefs=new V5References(1L,scope.runId(),1L,AT);
        filteredRefs.restore(refs.save());
        filteredRefs.evidence(flowRef,"MOCK_BANK",filteredRefs.day(due),"estimated","예정 현금흐름");
        var filtered=analysis.prepare(scope,data,filteredRefs,context,cashflow,AT.plusSeconds(2));
        assertEquals(prepared.projection().quotes().size(),filtered.projection().quotes().size());
        assertEquals(refs.save().liveQuoteDeadlines(),filteredRefs.save().liveQuoteDeadlines());
        var filteredQuote=analysis.calculate(scope,data,filteredRefs,filtered,"req-filtered",row("operation","DEBT_QUOTE",
                "inputs",row("target_ref",loanRef,"amount_krw",q002.principalAmount(),
                        "execution_day",filteredRefs.day(q002.executionDate())),
                "evidence_ids",List.of("ev-"+loanRef)));
        assertEquals(q002.totalDebitAmount(),amount(filteredQuote,"amount_krw"));
        assertNotNull(filteredQuote.get("option"));
        when(data.loanRepaymentQuotes()).thenReturn(quotes);

        // 출금 계좌 잔액이 부족하면 외부에서 더 큰 숫자를 넘겨도 후보를 확정할 수 없다.
        var badAccount=new BankAccountRow(21L,"0010001","DEMAND_DEPOSIT","ACTIVE",false,1L,1L,"KRW",AT,1L);
        when(data.bankAccounts()).thenReturn(List.of(badAccount));
        var limited=analysis.prepare(scope,data,refs,context,cashflow);
        assertTrue(limited.options().isEmpty());
    }

    @Test @DisplayName("동일 대출 예정 납부에 확인된 DEBT 확보금만 한 번 차감한다")
    void debtReservationPurposeAndSource() {
        var data=data(LookupStatus.SUCCESS);
        var due=AT.toLocalDate().plusDays(5);
        var flow=new PlannedCashflowRow(41L,21L,null,null,40L,null,null,"LOAN","test",due,due,null,null,
                300000L,"SCHEDULED","CONFIRMED","MOCK",null,null,"OUT");
        // TODO: 기대값 팀 확인 필요 — 독립표에 없는 대출 예약 재원 경계 테스트 전용 값.
        var fund=new FundReservationRow(42L,21L,41L,"test-debt","DEBT",100000L,100000L,
                "ACTIVE","CUSTOMER_CONFIRMED","{}",AT);
        when(data.fundReservations()).thenReturn(List.of(fund));
        when(data.plannedCashflows()).thenReturn(List.of(flow));
        assembler.registerSources(scope,data,refs);
        String account=refs.register("bank",21L), flowRef=refs.ref("flow",41L), fundRef=refs.ref("reservation",42L);
        var evidence=refs.evidence(fundRef,"CUSTOMER_CONFIRMED",0,"confirmed","서버 확인 기존 확보금");
        var wire=row("earmark_ref",fundRef,"account_ref",account,"obligation_ref",flowRef,
                "purpose","DEBT","remaining_krw",fund.remainingAmount(),"certainty","confirmed","evidence_ids",evidence);
        var cashflow=mock(V5CashflowProjection.Projection.class);
        when(cashflow.existingFunds()).thenReturn(List.of(wire));
        assertTrue(V5DebtProjection.verifiedDebtFunding(data,cashflow,refs,flow,account,fund.remainingAmount()));
        assertFalse(V5DebtProjection.verifiedDebtFunding(data,cashflow,refs,flow,account,0L));
        when(cashflow.existingFunds()).thenReturn(List.of(wire,wire));
        assertFalse(V5DebtProjection.verifiedDebtFunding(data,cashflow,refs,flow,account,fund.remainingAmount()));
        var wrong=new LinkedHashMap<>(wire);
        wrong.put("purpose","SAVING");
        when(cashflow.existingFunds()).thenReturn(List.of(wrong));
        assertFalse(V5DebtProjection.verifiedDebtFunding(data,cashflow,refs,flow,account,fund.remainingAmount()));
        when(cashflow.existingFunds()).thenReturn(List.of());
        assertFalse(V5DebtProjection.verifiedDebtFunding(data,cashflow,refs,flow,account,0L));
        // 최신 선택 원금에서는 원천 예약이 있어도 의무의 기존 재원은 0원이다.
        when(cashflow.selectedPrincipalOnly()).thenReturn(true);
        assertTrue(V5DebtProjection.verifiedDebtFunding(data,cashflow,refs,flow,account,0L));
        assertFalse(V5DebtProjection.verifiedDebtFunding(data,cashflow,refs,flow,account,fund.remainingAmount()));
        when(cashflow.existingFunds()).thenReturn(List.of(wire));
        assertFalse(V5DebtProjection.verifiedDebtFunding(data,cashflow,refs,flow,account,0L));
    }
    private void assertRejected(Map<String,Object> result,String requestId,String code) {
        schema.validate("internal/calculation-result",result);
        assertEquals("REJECTED",result.get("status"));
        assertEquals(requestId,result.get("request_id"));
        assertNull(result.get("amount_krw"));
        assertNull(result.get("option"));
        assertEquals(List.of(),result.get("effects"));
        assertEquals(List.of(),result.get("evidence_refs"));
        var blocker=(Map<?,?>)((List<?>)result.get("blockers")).getFirst();
        assertEquals(code,blocker.get("code"));
    }
}
