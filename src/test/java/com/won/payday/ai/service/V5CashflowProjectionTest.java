package com.won.payday.ai.service;

import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.ai.contract.V5WireGuard;
import com.won.payday.ai.dto.FinancialSnapshot;
import com.won.payday.ai.dto.FinancialSnapshot.BankAccountRow;
import com.won.payday.ai.dto.FinancialSnapshot.BankTransactionRow;
import com.won.payday.ai.dto.FinancialSnapshot.CardBillRow;
import com.won.payday.ai.dto.FinancialSnapshot.ExpenseScheduleRow;
import com.won.payday.ai.dto.FinancialSnapshot.FinanceSyncRow;
import com.won.payday.ai.dto.FinancialSnapshot.FundReservationRow;
import com.won.payday.ai.dto.FinancialSnapshot.PaydaySettingRow;
import com.won.payday.ai.dto.FinancialSnapshot.PlannedCashflowRow;
import com.won.payday.ai.dto.FinancialSnapshot.SavingsContractRow;
import com.won.payday.global.domain.FinanceEnums.ClassificationStatus;
import com.won.payday.global.domain.FinanceEnums.LookupStatus;
import com.won.payday.global.domain.FinanceEnums.TransactionCategory;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Decision;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Ref;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Source;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.ArgumentMatchers.any;
import org.mockito.ArgumentCaptor;

class V5CashflowProjectionTest {
    private static final OffsetDateTime AT = OffsetDateTime.parse("2026-11-25T12:00:00+09:00");
    private static final LocalDate NEXT = LocalDate.parse("2026-12-24");
    private final V5JsonSchemaValidator schema = new V5JsonSchemaValidator();
    private final V5WireGuard guard = new V5WireGuard(schema);
    private final V5InputProjection input = new V5InputProjection(schema, guard);
    private final V5RequestAssembler assembler = new V5RequestAssembler(schema, guard, input,
            new V5ReservationProjection(schema, input));
    private final LivingCashflowCalculator calculator = spy(new LivingCashflowCalculator());
    private final V5CashflowProjection service = new V5CashflowProjection(calculator, assembler);

    private Map<?, ?> resource(String file) throws Exception {
        try (var in = getClass().getResourceAsStream("/fixtures/verification/" + file)) {
            return schema.readObject(new String(Objects.requireNonNull(in).readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private Map<?, ?> fixture(String file, String id, String field) throws Exception {
        return (Map<?, ?>) ((List<?>) resource("v1/" + file).get("cases")).stream()
                .map(v -> (Map<?, ?>) v).filter(v -> id.equals(v.get("id")))
                .findFirst().orElseThrow().get(field);
    }

    private static long amount(Map<?, ?> row, String key) {
        return ((Number) row.get(key)).longValue();
    }

    @Test
    @DisplayName("P01 선택 원금·카드 청구·예정 지급을 중복 없이 검산한다")
    void p01ProjectionUsesIndependentExpectations() throws Exception {
        var result = project(seedCardInclusion(), false);
        var expected = fixture("expected-results.json", "P01-CASH", "expected");
        var savingExpected = fixture("expected-results.json", "S03", "expected");
        assertFalse(result.calculation().unresolved(), () -> String.join("; ", result.calculation().unknownReasons()));
        assertEquals(amount(expected, "livingReserve"),
                ((Number) result.factFields().get("baseline_cash_need_krw")).longValue());
        assertEquals("cashflow-mean-max-v1", result.forecastPolicyRef());
        assertEquals("estimated", result.calculation().baseline().certainty());
        assertTrue(result.existingFunds().isEmpty());
        assertEquals(amount(savingExpected, "newAllocation"),
                ((Number) result.optionalSavings().getFirst().get("new_required_krw")).longValue());
        assertEquals(1L, result.obligations().stream().filter(x -> "CARD".equals(x.get("kind"))).count());
        var card = result.obligations().stream().filter(x -> "CARD".equals(x.get("kind"))).findFirst().orElseThrow();
        var seed = (Map<?, ?>) ((Map<?, ?>) resource("v2.1/seed-read-expected.json").get("cardBillInclusion")).get("P01");
        assertEquals(amount(seed, "unpaidAmount"), ((Number) card.get("new_required_krw")).longValue());
        // 기존 P01의 세 주기 변동 지출은 동일하다. 상단을 과장하거나 데이터를 변경하지 않는다.
        assertEquals(result.calculation().baseline().newLivingNeedKrw(), result.calculation().upper().newLivingNeedKrw());
        assertFalse(result.forecasts().getFirst().toString().contains("P01-"));
    }

    @Test
    @DisplayName("카드 미납 포함 여부가 확인되지 않으면 생활비를 확정하지 않는다")
    void missingCardUnpaidFlagBlocksForecast() throws Exception {
        var result = project(null, false);
        assertTrue(result.calculation().unresolved());
        assertNull(result.factFields().get("baseline_cash_need_krw"));
    }

    @Test
    @DisplayName("납부 완료 상태라도 청구액과 실제 납부액이 다르면 생활비를 확정하지 않는다")
    void inconsistentPaidBillBlocksForecast() throws Exception {
        var result = projectCardPayment("PAID", false, false);
        assertTrue(result.calculation().unresolved());
        assertNull(result.factFields().get("baseline_cash_need_krw"));
    }

    @Test
    @DisplayName("확정 출금이 카드 청구의 기납부액에 반영되지 않으면 보류한다")
    void unreflectedCardPaymentBlocksForecast() throws Exception {
        var result = projectCardPayment("CONFIRMED", false, true);
        assertTrue(result.calculation().unresolved());
        assertNull(result.factFields().get("baseline_cash_need_krw"));
        assertTrue(result.calculation().unknownReasons().contains("카드 실제 납부와 청구서 기납부액 대조 필요"));
    }

    @Test
    @DisplayName("전액 납부가 확인된 카드 청구와 연결 출금은 생활비에서 한 번만 제외한다")
    void settledCardBillIsExcludedOnce() throws Exception {
        var normal = project(seedCardInclusion(), false);
        var paid = projectCardPayment("PAID", true, true);
        var values = fixture("case-inputs.json", "P01-CASH", "inputs");
        assertFalse(paid.calculation().unresolved(), () -> String.join("; ", paid.calculation().unknownReasons()));
        // 기존 독립 검산 입력의 카드 청구액만큼의 변화만 검증한다.
        assertEquals(amount(values, "confirmedCardBill"),
                normal.calculation().baseline().newLivingNeedKrw() - paid.calculation().baseline().newLivingNeedKrw());
        assertTrue(paid.obligations().stream().noneMatch(o -> "CARD".equals(o.get("kind"))));
    }

    private V5CashflowProjection.Projection projectCardPayment(String status, boolean paid, boolean matched) throws Exception {
        return project(seedCardInclusion(), false, false, 1L, List.of(), List.of(), false,
                LocalDate.parse("2026-12-21"), Set.of(), List.of(), status, paid, matched);
    }

    @Test
    @DisplayName("카드 조회 실패는 미보유나 0원 청구로 처리하지 않는다")
    void failedCardLookupBlocksForecast() throws Exception {
        var result = project(true, true);
        assertTrue(result.calculation().unresolved());
        assertNull(result.factFields().get("baseline_cash_need_krw"));
    }

    @Test
    @DisplayName("미확정 예정 지급 매칭을 기납부 0원으로 가정하지 않는다")
    void pendingPaymentMatchBlocksForecast() throws Exception {
        var result = project(true, false, true);
        assertTrue(result.calculation().unresolved());
        assertNull(result.factFields().get("baseline_cash_need_krw"));
    }

    private V5CashflowProjection.Projection project(Boolean includesUnpaid, boolean lookupFailed) throws Exception {
        return project(includesUnpaid, lookupFailed, false);
    }

    @Test
    @DisplayName("시연 카드 청구 보완 후에도 생활비 계좌 미설정은 온보딩에서 확인한다")
    void missingSeedLivingAccountRemainsUnknown() throws Exception {
        var result = project(seedCardInclusion(), false, false, null);
        assertTrue(result.calculation().unresolved());
        assertNull(result.factFields().get("baseline_cash_need_krw"));
        assertTrue(result.calculation().unknownReasons().contains("생활비 계좌 미설정"));
        assertFalse(result.calculation().unknownReasons().contains("카드 청구·미납 포함 여부 또는 결제일 미확인"));
    }

    @Test
    @DisplayName("일별 잔액은 같은 시나리오의 근거를 상속하고 기존 wire 계약을 통과한다")
    void compactDailyEvidenceInheritsScenarioEvidence() throws Exception {
        var result = project(seedCardInclusion(), false);
        var calculations = List.of(result.calculation().baseline(), result.calculation().upper());
        Set<String> allowed = new java.util.HashSet<>();
        for (int i = 0; i < calculations.size(); i++) {
            var calculated = calculations.get(i);
            var forecast = result.forecasts().get(i);
            var parent = (List<?>) forecast.get("evidence_ids");
            assertFalse(parent.isEmpty());
            assertEquals(calculated.evidenceIds(), parent);
            allowed.addAll(calculated.evidenceIds());
            var rows = (List<?>) forecast.get("daily_balances");
            assertEquals(calculated.dailyBalances().size(), rows.size());
            for (int j = 0; j < rows.size(); j++) {
                var row = (Map<?, ?>) rows.get(j);
                assertEquals(List.of(), row.get("evidence_ids"));
                assertEquals(parent, calculated.dailyBalances().get(j).evidenceIds());
                assertEquals(calculated.dailyBalances().get(j).balanceKrw(), row.get("balance_krw"));
                assertEquals(calculated.certainty(), row.get("certainty"));
            }
        }
        // 기존 형식 fixture의 다른 필드는 바꾸지 않고 새 전망의 wire 계약을 검증한다.
        try (var in = getClass().getResourceAsStream(
                "/fixtures/ai/personas-v5/shape/wire-fact-pack-response.json")) {
            var response = schema.readObject(new String(Objects.requireNonNull(in).readAllBytes(), StandardCharsets.UTF_8));
            var fact = schema.readObject(schema.writeJson(response.get("payload")));
            fact.put("forecasts", result.forecasts());
            allowed.add("e1");
            fact.put("evidence_ids", List.copyOf(allowed));
            schema.validate("wire-fact-pack", fact);
            response.put("payload", fact);
            guard.validateFactPack(response, fact, allowed);
        }
    }

    @Test
    @DisplayName("다음 급여 이후의 실제 다음 정기일만 이번 주기 제외 근거가 된다")
    void laterExpenseMustBeNextOccurrence() throws Exception {
        var p01=fixture("case-inputs.json","P01-CASH","inputs");
        long amount=amount(p01,"fixedRent");
        // 독립 시나리오를 수정하지 않는 날짜/연결 경계 테스트.
        var later=new ExpenseScheduleRow(50L,1L,null,amount,"RECURRING",25,null,
                LocalDate.parse("2026-11-26"),null,"BANK","USER_INPUT","CONFIRMED",true);
        var laterFlow=flow(60L,50L,null,null,"EXPENSE","later","2026-12-25","2026-12-25",amount,"ESTIMATED");
        assertTrue(V5CashflowProjection.isKnownLaterExpense(later,laterFlow,AT.toLocalDate(),NEXT,Map.of()));
        var missed=new ExpenseScheduleRow(50L,1L,null,amount,"RECURRING",25,null,
                LocalDate.parse("2026-08-01"),null,"BANK","MOCK","CONFIRMED",true);
        assertFalse(V5CashflowProjection.isKnownLaterExpense(missed,laterFlow,AT.toLocalDate(),NEXT,Map.of()));
        var far=flow(60L,50L,null,null,"EXPENSE","far","2027-01-25","2027-01-25",amount,"ESTIMATED");
        assertFalse(V5CashflowProjection.isKnownLaterExpense(later,far,AT.toLocalDate(),NEXT,Map.of()));
    }

    @Test
    @DisplayName("원천 처리일과 고객 금액의 확실성을 분리하여 급여 주기 경계를 판정한다")
    void confirmedOriginDateAllowsEstimatedOverrideBeyondPayday() throws Exception {
        var p01 = fixture("case-inputs.json", "P01-CASH", "inputs");
        long card = amount(p01, "confirmedCardBill");
        // TODO: 기대값 팀 확인 필요 — 급여일 경계와 고객 수정 금액의 조합은 새 입력이다.
        var expense = new ExpenseScheduleRow(150L, 1L, null, card + 1L, "RECURRING", 20, null,
                AT.toLocalDate(), null, "CARD", "USER_INPUT", "CONFIRMED", true, "CARD", 63L);
        var origin = flow(63L, null, 30L, null, "CARD", "card-due", "2026-12-20", NEXT.toString(), card, "CONFIRMED");
        var override = flow(160L, 150L, null, null, "EXPENSE", "customer-card",
                "2026-12-20", NEXT.toString(), card + 1L, "ESTIMATED");
        assertTrue(V5CashflowProjection.isKnownLaterExpense(expense, override, AT.toLocalDate(), NEXT, Map.of(63L, origin)));
        assertFalse(V5CashflowProjection.isKnownLaterExpense(expense, override, AT.toLocalDate(), NEXT, Map.of()));
        var unconfirmedOrigin = flow(63L, null, 30L, null, "CARD", "card-due", "2026-12-20",
                NEXT.toString(), card, "ESTIMATED");
        assertFalse(V5CashflowProjection.isKnownLaterExpense(expense, override, AT.toLocalDate(), NEXT,
                Map.of(63L, unconfirmedOrigin)));
        var differentDate = flow(160L, 150L, null, null, "EXPENSE", "customer-card",
                "2026-12-20", NEXT.plusDays(1).toString(), card + 1L, "ESTIMATED");
        assertFalse(V5CashflowProjection.isKnownLaterExpense(expense, differentDate, AT.toLocalDate(), NEXT, Map.of(63L, origin)));

        // 실제 projection까지 연결하여 원천과 날짜가 일치할 때만 확인 필요 상태가 해소되는지 검증한다.
        var base = project(seedCardInclusion(), false, false, 1L, List.of(), List.of(), false, NEXT);
        assertFalse(base.calculation().unresolved(), () -> String.join("; ", base.calculation().unknownReasons()));
        var same = project(seedCardInclusion(), false, false, 1L, List.of(expense), List.of(override), false, NEXT);
        assertFalse(same.calculation().unresolved(), () -> String.join("; ", same.calculation().unknownReasons()));
        assertEquals(base.calculation().baseline().mandatoryNeedKrw(), same.calculation().baseline().mandatoryNeedKrw());
        var different = project(seedCardInclusion(), false, false, 1L, List.of(expense), List.of(differentDate), false, NEXT);
        assertTrue(different.calculation().unresolved());
        assertTrue(different.calculation().unknownReasons().contains("활성 지출의 예정 지급 연결 미확인"));
    }

    @Test
    @DisplayName("고객의 모든 지출 목적과 별도 중복 등록은 전망에 반영하고 허위 약정을 만들지 않는다")
    void allManualPurposesAffectForecast() throws Exception {
        var base=project(seedCardInclusion(),false);
        var p01=fixture("case-inputs.json","P01-CASH","inputs");
        long value=amount(p01,"telecom");
        var expenses=new ArrayList<ExpenseScheduleRow>();
        var payments=new ArrayList<PlannedCashflowRow>();
        int i=0;
        for(String purpose:List.of("LIVING","DEBT","SAVING_INVESTMENT","CARD","OTHER","OTHER")) {
            long id=150L+i,flowId=160L+i++;
            expenses.add(new ExpenseScheduleRow(id,1L,null,value,"RECURRING",28,null,AT.toLocalDate(),null,
                    "CARD".equals(purpose)?"CARD":"BANK","USER_INPUT","CONFIRMED",true,purpose,null));
            payments.add(flow(flowId,id,null,null,"EXPENSE","customer-"+id,"2026-11-28","2026-11-28",value,"ESTIMATED"));
        }
        var result=project(seedCardInclusion(),false,false,1L,expenses,payments);
        assertFalse(result.calculation().unresolved(),()->String.join("; ",result.calculation().unknownReasons()));
        // 새 입력의 테스트용 상대 변화이며 기존 독립 검산 정답은 변경하지 않는다.
        // TODO: 기대값 팀 확인 필요 (새 고객 직접 등록 정책)
        assertEquals(base.calculation().baseline().newLivingNeedKrw()+2*value,result.calculation().baseline().newLivingNeedKrw());
        assertEquals(base.calculation().baseline().mandatoryNeedKrw()+6*value,result.calculation().baseline().mandatoryNeedKrw());
        assertEquals(4L,result.obligations().stream().filter(x->"OTHER".equals(x.get("kind"))).count());
        assertEquals(base.optionalSavings().size(),result.optionalSavings().size());
        assertEquals(base.optionalSavings().getFirst().get("new_required_krw"),result.optionalSavings().getFirst().get("new_required_krw"));
    }

    @Test
    @DisplayName("기존 카드 일정의 고객 수정은 원래 청구액을 보존하고 더 큰 금액 차액만 전망에 반영한다")
    void linkedCardEditDoesNotDuplicateOriginalBill() throws Exception {
        var baseline=project(seedCardInclusion(),false);
        var p01=fixture("case-inputs.json","P01-CASH","inputs");
        long card=amount(p01,"confirmedCardBill"),extra=amount(p01,"telecom");
        var original=baseline.obligations().stream().filter(o->"CARD".equals(o.get("kind"))).findFirst().orElseThrow();
        for(long edited:List.of(card-extra,card,card+extra)) {
            var e=new ExpenseScheduleRow(150L,1L,null,edited,"RECURRING",18,null,AT.toLocalDate(),null,"CARD",
                    "USER_INPUT","CONFIRMED",true,"CARD",63L);
            var f=flow(160L,150L,null,null,"EXPENSE","customer-card","2026-12-18","2026-12-18",edited,"ESTIMATED");
            var result=project(seedCardInclusion(),false,false,1L,List.of(e),List.of(f));
            assertFalse(result.calculation().unresolved(),()->String.join("; ",result.calculation().unknownReasons()));
            // TODO: 기대값 팀 확인 필요 (새 고객 수정 정책; 원천 청구액보다 작게 입력해도 의무는 보존)
            assertEquals(baseline.calculation().baseline().newLivingNeedKrw()+Math.max(0L,edited-card),
                    result.calculation().baseline().newLivingNeedKrw());
            assertTrue(result.obligations().stream().anyMatch(o->"CARD".equals(o.get("kind"))
                    && Objects.equals(original.get("required_krw"),o.get("required_krw"))
                    && Objects.equals(original.get("due_day"),o.get("due_day"))
                    && Objects.equals(original.get("certainty"),o.get("certainty"))));
            var captured=ArgumentCaptor.forClass(LivingCashflowCalculator.Input.class);
            verify(calculator,atLeastOnce()).calculate(captured.capture(),any());
            var shifted=captured.getValue().flows().stream().filter(x->x.kind()==LivingCashflowCalculator.Kind.CARD
                    && Objects.equals(x.amountKrw(),card)).findFirst().orElseThrow();
            assertEquals(LocalDate.parse("2026-12-18"),shifted.day());
            assertEquals("estimated",shifted.certainty());
        }
    }

    @Test
    @DisplayName("다음 급여일 이후의 원천 적금을 앞당겨도 기존 잔액을 차감하지 않는다")
    void laterSavingOverridePreservesExistingFunding() throws Exception {
        var saving=fixture("case-inputs.json","S03","inputs");
        var expected=fixture("expected-results.json","S03","expected");
        long total=amount(saving,"scheduledAmount"), newly=amount(expected,"newAllocation");
        var baseline=project(seedCardInclusion(),false,false,1L,List.of(),List.of(),true);
        assertFalse(baseline.calculation().unresolved(),()->String.join("; ",baseline.calculation().unknownReasons()));
        var e=new ExpenseScheduleRow(150L,1L,null,total,"RECURRING",5,null,AT.toLocalDate(),null,
                "BANK","USER_INPUT","CONFIRMED",true,"SAVING_INVESTMENT",64L);
        var f=flow(160L,150L,null,null,"EXPENSE","customer-saving","2026-12-05","2026-12-05",total,"ESTIMATED");
        var result=project(seedCardInclusion(),false,false,1L,List.of(e),List.of(f),true);
        assertFalse(result.calculation().unresolved(),()->String.join("; ",result.calculation().unknownReasons()));
        assertTrue(result.optionalSavings().isEmpty());
        // TODO: 기대값 팀 확인 필요 — 날짜 변경 조합의 독립 정답은 미확정.
        // 기존 S03의 원금 분리 기대값으로 새 원천 날짜 경계를 검증한다.
        var other=result.obligations().stream().filter(x->"OTHER".equals(x.get("kind"))).findFirst().orElseThrow();
        assertEquals(newly,((Number)other.get("new_required_krw")).longValue());
        assertEquals(baseline.calculation().baseline().mandatoryNeedKrw()+newly,
                result.calculation().baseline().mandatoryNeedKrw());
        assertTrue(result.existingFunds().isEmpty());
    }

    @Test
    @DisplayName("별도 필수 투자로 검산한 증권 정기이체만 생활비 전망에서 제외한다")
    void verifiedSecuritiesScheduleIsNotAnUnknownLivingFlow() throws Exception {
        var day = LocalDate.parse("2026-12-05");
        // 독립 금융 기대값이 아니라 분류 경계 검증용 합성 일정이다.
        var transfer = new PlannedCashflowRow(170L, 1L, null, 171L, null, null, null,
                "AUTO_TRANSFER", "verified-securities", day, day, null, null, 1000L,
                "SCHEDULED", "CONFIRMED", "MOCK", null, null, "OUT");
        var baseline = project(seedCardInclusion(), false);
        var unknown = project(seedCardInclusion(), false, false, 1L, List.of(), List.of(transfer));
        assertTrue(unknown.calculation().unresolved());
        var verified = project(seedCardInclusion(), false, false, 1L, List.of(), List.of(transfer),
                false, LocalDate.parse("2026-12-21"), Set.of(170L));
        assertFalse(verified.calculation().unresolved(), () -> String.join("; ", verified.calculation().unknownReasons()));
        assertEquals(baseline.calculation().baseline().newLivingNeedKrw(), verified.calculation().baseline().newLivingNeedKrw());
        assertEquals(baseline.calculation().baseline().mandatoryNeedKrw(), verified.calculation().baseline().mandatoryNeedKrw());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class,
                () -> project(seedCardInclusion(), false, false, 1L, List.of(), List.of(transfer),
                        false, LocalDate.parse("2026-12-21"), Set.of(999L)));
    }

    @Test
    @DisplayName("기존 확보금은 원천에 남아 있어도 선택 급여의 생활비 및 의무를 줄이지 않는다")
    void selectedPrincipalIgnoresPriorReservation() throws Exception {
        var baseline = project(seedCardInclusion(), false);
        var p01 = fixture("case-inputs.json", "P01-CASH", "inputs");
        // 기존 정답을 수정하지 않고 원천 확보금만 추가하는 불변성 테스트.
        long amount = amount(p01, "telecom");
        var reserve = new FundReservationRow(180L, 1L, 61L, "excluded-prior", "LIVING",
                amount, amount, "ACTIVE", "CUSTOMER_CONFIRMED", "{}", AT);
        var result = project(seedCardInclusion(), false, false, 1L, List.of(), List.of(), false,
                LocalDate.parse("2026-12-21"), Set.of(), List.of(reserve));
        assertTrue(result.selectedPrincipalOnly());
        assertFalse(result.calculation().unresolved(), () -> String.join("; ", result.calculation().unknownReasons()));
        assertTrue(result.existingFunds().isEmpty());
        assertEquals(baseline.calculation().baseline().newLivingNeedKrw(), result.calculation().baseline().newLivingNeedKrw());
        assertEquals(baseline.calculation().baseline().mandatoryNeedKrw(), result.calculation().baseline().mandatoryNeedKrw());
        assertEquals(baseline.calculation().baseline().budgetShortfallKrw(), result.calculation().baseline().budgetShortfallKrw());
        assertTrue(result.obligations().stream().allMatch(o -> Objects.equals(0L, o.get("existing_funded_krw"))));
    }

    private Boolean seedCardInclusion() throws Exception {
        var seed = (Map<?, ?>) ((Map<?, ?>) resource("v2.1/seed-read-expected.json").get("cardBillInclusion")).get("P01");
        return (Boolean) seed.get("unpaidInConfirmedAmount");
    }

    private V5CashflowProjection.Projection project(Boolean includesUnpaid, boolean lookupFailed,
                                                    boolean pendingMatch) throws Exception {
        return project(includesUnpaid, lookupFailed, pendingMatch, 1L);
    }

    private V5CashflowProjection.Projection project(Boolean includesUnpaid, boolean lookupFailed,
                                                    boolean pendingMatch, Long livingAccountId) throws Exception {
        return project(includesUnpaid,lookupFailed,pendingMatch,livingAccountId,List.of(),List.of());
    }

    private V5CashflowProjection.Projection project(Boolean includesUnpaid, boolean lookupFailed,
            boolean pendingMatch, Long livingAccountId,List<ExpenseScheduleRow> extraExpenses,
            List<PlannedCashflowRow> extraPayments) throws Exception {
        return project(includesUnpaid,lookupFailed,pendingMatch,livingAccountId,extraExpenses,extraPayments,false);
    }

    private V5CashflowProjection.Projection project(Boolean includesUnpaid, boolean lookupFailed,
            boolean pendingMatch, Long livingAccountId,List<ExpenseScheduleRow> extraExpenses,
            List<PlannedCashflowRow> extraPayments, boolean laterSaving) throws Exception {
        return project(includesUnpaid, lookupFailed, pendingMatch, livingAccountId, extraExpenses, extraPayments,
                laterSaving, LocalDate.parse("2026-12-21"));
    }

    private V5CashflowProjection.Projection project(Boolean includesUnpaid, boolean lookupFailed,
            boolean pendingMatch, Long livingAccountId, List<ExpenseScheduleRow> extraExpenses,
            List<PlannedCashflowRow> extraPayments, boolean laterSaving, LocalDate cardProcessingDate) throws Exception {
        return project(includesUnpaid, lookupFailed, pendingMatch, livingAccountId, extraExpenses,
                extraPayments, laterSaving, cardProcessingDate, Set.of());
    }

    private V5CashflowProjection.Projection project(Boolean includesUnpaid, boolean lookupFailed,
            boolean pendingMatch, Long livingAccountId, List<ExpenseScheduleRow> extraExpenses,
            List<PlannedCashflowRow> extraPayments, boolean laterSaving, LocalDate cardProcessingDate,
            Set<Long> verifiedSecuritiesFlowIds) throws Exception {
        return project(includesUnpaid, lookupFailed, pendingMatch, livingAccountId, extraExpenses,
                extraPayments, laterSaving, cardProcessingDate, verifiedSecuritiesFlowIds, List.of());
    }

    private V5CashflowProjection.Projection project(Boolean includesUnpaid, boolean lookupFailed,
            boolean pendingMatch, Long livingAccountId, List<ExpenseScheduleRow> extraExpenses,
            List<PlannedCashflowRow> extraPayments, boolean laterSaving, LocalDate cardProcessingDate,
            Set<Long> verifiedSecuritiesFlowIds, List<FundReservationRow> reservations) throws Exception {
        return project(includesUnpaid, lookupFailed, pendingMatch, livingAccountId, extraExpenses, extraPayments,
                laterSaving, cardProcessingDate, verifiedSecuritiesFlowIds, reservations, "CONFIRMED", false, false);
    }

    private V5CashflowProjection.Projection project(Boolean includesUnpaid, boolean lookupFailed,
            boolean pendingMatch, Long livingAccountId, List<ExpenseScheduleRow> extraExpenses,
            List<PlannedCashflowRow> extraPayments, boolean laterSaving, LocalDate cardProcessingDate,
            Set<Long> verifiedSecuritiesFlowIds, List<FundReservationRow> reservations,
            String billStatus, boolean billPaid, boolean cardPaymentMatched) throws Exception {
        // 독립 검산 시트의 SHEET_P01을 축소한 테스트 전용 입력이다.
        // 실제 시연 데이터가 아니다. 생활비 계좌 선택과 청구 포함 여부가 확인된 경로를 별도 검증한다.
        // 기본 검산은 시연 원천에 명시한 미납 포함 관계를 사용한다. null은 일반 원천의 실패 경로 검증용이다.
        var seed = resource("v2.1/seed-read-expected.json");
        var inputs = (Map<?, ?>) seed.get("p01ReservationInputs");
        var balance = (Map<?, ?>) seed.get("salaryAccount");

        var p01 = fixture("case-inputs.json", "P01-CASH", "inputs");
        long salaryAmount = amount(inputs, "salaryAmount");
        String occurrence = (String) inputs.get("plannedCashflowOccurrenceKey");
        var data = mock(FinancialSnapshot.class);
        when(data.userId()).thenReturn(1L);
        when(data.dataAsOf()).thenReturn(AT);
        when(data.lookupStatus(anyString())).thenReturn(LookupStatus.SUCCESS);
        if (lookupFailed) when(data.lookupStatus("CARD")).thenReturn(LookupStatus.FAILED);
        when(data.bankAccounts()).thenReturn(List.of(new BankAccountRow(1L, "0010001", "DEMAND_DEPOSIT",
                "ACTIVE", false, amount(balance, "balance"), amount(balance, "withdrawableAmount"), "KRW", AT, 3L)));
        when(data.paydaySettings()).thenReturn(List.of(new PaydaySettingRow(2L, 1L, 25,
                "PREVIOUS_BUSINESS_DAY", livingAccountId, true, AT)));
        when(data.financeSyncs()).thenReturn(List.of(new FinanceSyncRow(3L, "0010001", "BANK", null,
                "MOCK_MYDATA", null, "SUCCESS", AT, AT, null, null, null, true)));
        List<BankTransactionRow> transactions = new ArrayList<>();
        List<Decision> decisions = new ArrayList<>();
        var dates = List.of(LocalDate.parse("2026-08-25"), LocalDate.parse("2026-09-23"),
                LocalDate.parse("2026-10-23"), AT.toLocalDate());
        var variable = (List<?>) p01.get("variableCash");
        for (int i = 0; i < dates.size(); i++) {
            long id = 10L + i;
            transactions.add(new BankTransactionRow(id, 1L, 3L, "CONFIRMED", dates.get(i), null,
                    "IN", salaryAmount, null, "SALARY", "CONFIRMED", false, true, null, null, null));
            decisions.add(new Decision(new Ref(Source.BANK, id), 1L, dates.get(i), TransactionCategory.SALARY,
                    ClassificationStatus.CONFIRMED, false, 0L, salaryAmount, salaryAmount, false, true));
            if (i < 3) {
                long amount = ((Number) variable.get(i)).longValue();
                LocalDate day = dates.get(i).plusDays(1);
                transactions.add(new BankTransactionRow(20L + i, 1L, 3L, "CONFIRMED", day, null,
                        "OUT", amount, null, "VARIABLE_INCLUDED", "CONFIRMED", true, true, null, null, null));
                decisions.add(new Decision(new Ref(Source.BANK, 20L + i), 1L, day,
                        TransactionCategory.VARIABLE_INCLUDED, ClassificationStatus.CONFIRMED,
                        true, amount, -amount, -amount, false, false));
            }
        }
        long cardAmount = amount(p01, "confirmedCardBill");
        if (cardPaymentMatched) {
            LocalDate day = AT.toLocalDate();
            transactions.add(new BankTransactionRow(24L, 1L, 3L, "CONFIRMED", day, null,
                    "OUT", cardAmount, null, "TRANSFER_DUPLICATE", "CONFIRMED", false, false, null, null, null));
            decisions.add(new Decision(new Ref(Source.BANK, 24L), 1L, day, TransactionCategory.TRANSFER_DUPLICATE,
                    ClassificationStatus.CONFIRMED, false, 0L, -cardAmount, -cardAmount, false, false));
        }
        when(data.bankTransactions()).thenReturn(transactions);
        var bill = new CardBillRow(30L, 3L, 1L, "202612", cardProcessingDate,
                null, null, cardAmount, null, cardAmount, 0L, billPaid ? cardAmount : 0L,
                "PAID".equals(billStatus) ? 0L : cardAmount, billStatus, AT, includesUnpaid);
        when(data.cardBills()).thenReturn(List.of(bill));
        var saving = mock(SavingsContractRow.class);
        when(saving.id()).thenReturn(40L);
        when(saving.paymentAccountId()).thenReturn(1L);
        when(data.savingsContracts()).thenReturn(List.of(saving));
        // 기존 P01 원천 세 건은 모두 BANK 출금이며 카드 FK가 없다.
        // Mockito의 Long 기본값 0L은 null이 아니므로 실제 레코드로 표현한다.
        var rent = new ExpenseScheduleRow(50L, 1L, null, amount(p01, "fixedRent"),
                "RECURRING", 26, null, LocalDate.parse("2026-08-01"), null, "BANK", "MOCK",
                "CONFIRMED", true);
        var tel = new ExpenseScheduleRow(51L, 1L, null, amount(p01, "telecom"),
                "RECURRING", 27, null, LocalDate.parse("2026-08-01"), null, "BANK", "MOCK",
                "CONFIRMED", true);
        var variableExpense = new ExpenseScheduleRow(52L, 1L, null,
                ((Number) variable.getFirst()).longValue(), "ONE_TIME", null, LocalDate.parse("2026-12-04"),
                null, null, "BANK", "MOCK", "ESTIMATED", true, "LIVING", null, "변동 생활비 예상");
        var expenseRows=new ArrayList<>(List.of(rent,tel,variableExpense));
        expenseRows.addAll(extraExpenses);
        when(data.expenseSchedules()).thenReturn(expenseRows);
        var planned = new ArrayList<>(List.of(
                flow(60L, 50L, null, null, "EXPENSE", "rent", "2026-11-26", "2026-11-26",
                        amount(p01, "fixedRent"), "CONFIRMED"),
                flow(61L, 51L, null, null, "EXPENSE", "tel", "2026-11-27", "2026-11-27",
                        amount(p01, "telecom"), "CONFIRMED"),
                flow(62L, 52L, null, null, "EXPENSE", "variable", "2026-12-04", "2026-12-04",
                        ((Number) variable.getFirst()).longValue(), "ESTIMATED"),
                flow(63L, null, 30L, null, "CARD", "card-due", "2026-12-20", cardProcessingDate.toString(),
                        cardAmount, "CONFIRMED"),
                flow(64L, null, null, 40L, "AUTO_TRANSFER", occurrence,
                        laterSaving?"2027-01-05":"2026-12-05", laterSaving?"2027-01-05":"2026-12-07",
                        amount(inputs, "plannedSavingsAmount"), "ESTIMATED")));
        planned.addAll(extraPayments);
        when(data.plannedCashflows()).thenReturn(planned);
        var matches = new ArrayList<FinancialSnapshot.TransactionMatchRow>();
        if (pendingMatch) matches.add(
                new FinancialSnapshot.TransactionMatchRow(90L, 20L, null, null, null, null, null, null,
                        60L, "SCHEDULE_PAYMENT", amount(p01, "fixedRent"), "CANDIDATE", AT));
        if (cardPaymentMatched) matches.add(
                new FinancialSnapshot.TransactionMatchRow(91L, 24L, null, null, null, null, null, null,
                        63L, "SCHEDULE_PAYMENT", cardAmount, "CONFIRMED", AT));
        when(data.transactionMatches()).thenReturn(matches);
        when(data.fundReservations()).thenReturn(reservations);
        var run = UUID.randomUUID();
        var refs = new V5References(1, run, 1, AT);
        var verified = new V5CashflowProjection.VerifiedInputs(NEXT, AT.toLocalDate().plusDays(1),
                decisions, Map.of(1L, 0L), AnalysisFinancialInputs.verifiedVariableFlowIds(data, AT.toLocalDate(), NEXT), Set.of(), true, true,
                Optional.empty(), verifiedSecuritiesFlowIds);
        return service.project(new V5RequestAssembler.Scope(1, run, 1, AT), data, 13L,
                salaryAmount, refs, verified);
    }

    private PlannedCashflowRow flow(long id, Long expense, Long bill, Long saving, String kind, String key,
                                   String nominal, String processing, long amount, String certainty) {
        return new PlannedCashflowRow(id, 1L, expense, null, null, bill, saving, kind, key,
                LocalDate.parse(nominal), LocalDate.parse(processing), null, null, amount, "SCHEDULED",
                certainty, "MOCK", null, null, "OUT");
    }
}
