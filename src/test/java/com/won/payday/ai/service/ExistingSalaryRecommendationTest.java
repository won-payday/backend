package com.won.payday.ai.service;

import com.won.payday.expense.repository.PlannedCashflowRepository;
import com.won.payday.expense.service.ScheduledSecuritiesTransfers;
import com.won.payday.member.service.OnboardingService;
import com.won.payday.member.service.SetupReceipts;
import com.won.payday.mydata.service.MockMydataService;
import com.won.payday.mydata.service.VerifiedTransactionReader;
import com.won.payday.payday.dto.SalaryDtos.RecommendationStatus;
import org.junit.jupiter.api.Test;
import java.time.OffsetDateTime;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ExistingSalaryRecommendationTest {
    private final OnboardingService onboarding = mock(OnboardingService.class);
    private final SetupReceipts receipts = mock(SetupReceipts.class);
    private final MockMydataService mydata = mock(MockMydataService.class);
    private final VerifiedTransactionReader verified = mock(VerifiedTransactionReader.class);
    private final FinancialDataQueryService query = mock(FinancialDataQueryService.class);
    private final V5RequestAssembler assembler = mock(V5RequestAssembler.class);
    private final V5CashflowProjection cashflow = mock(V5CashflowProjection.class);
    private final V5DebtProjection debts = mock(V5DebtProjection.class);
    private final PlannedCashflowRepository planned = mock(PlannedCashflowRepository.class);
    private final ScheduledSecuritiesTransfers securities = mock(ScheduledSecuritiesTransfers.class);
    private final ExistingSalaryRecommendation service = new ExistingSalaryRecommendation(onboarding, receipts, mydata,
            verified, query, assembler, cashflow, debts, planned, securities);

    @Test
    void separatesRecommendationBoundaryAndPrincipal() {
        var yes = ExistingSalaryRecommendation.classify(1_500_000L, 1_300_000L);
        assertEquals(1_300_000L, yes.requiredReserveKrw());
        assertEquals(200_000L, yes.allocatableSurplusKrw());
        assertTrue(yes.recommended());
        var below = ExistingSalaryRecommendation.classify(1_500_000L, 1_300_001L);
        assertEquals(199_999L, below.allocatableSurplusKrw());
        assertEquals(RecommendationStatus.BELOW_THRESHOLD, below.status());
        assertFalse(below.recommended());
        var above = ExistingSalaryRecommendation.classify(1_500_000L, 1_299_999L);
        assertEquals(200_001L, above.allocatableSurplusKrw());
        assertTrue(above.recommended());
        var exact = ExistingSalaryRecommendation.classify(1_500_000L, 1_500_000L);
        assertEquals(0L, exact.allocatableSurplusKrw());
        assertEquals(RecommendationStatus.BELOW_THRESHOLD, exact.status());
        assertFalse(exact.recommended());
        var insufficient = ExistingSalaryRecommendation.classify(1_500_000L, 1_500_001L);
        assertEquals(0L, insufficient.allocatableSurplusKrw());
        assertEquals(RecommendationStatus.INSUFFICIENT, insufficient.status());
        assertFalse(insufficient.recommended());
    }

    @Test
    void unknownIsNotZero() {
        var unknown = ExistingSalaryRecommendation.classify(1_500_000L, null);
        assertNull(unknown.requiredReserveKrw());
        assertNull(unknown.allocatableSurplusKrw());
        assertEquals(RecommendationStatus.UNCONFIRMED, unknown.status());
        assertFalse(unknown.recommended());
    }

    @Test
    void belowThresholdSkipsAllFinancialReads() {
        var result = service.evaluate(7L, 34L, 199_999L, OffsetDateTime.parse("2026-11-25T09:00:00+09:00"));
        assertEquals(RecommendationStatus.BELOW_THRESHOLD, result.status());
        assertFalse(result.recommended());
        verifyNoInteractions(receipts, onboarding, mydata, verified, query, assembler, cashflow, debts, planned, securities);
    }

    @Test
    void newSalaryAndUnknownTimestampSkipFinancialReads() {
        var completion = OffsetDateTime.parse("2026-11-24T09:00:00+09:00");
        when(receipts.firstCompletedAt(7L)).thenReturn(completion);
        assertEquals(RecommendationStatus.INELIGIBLE,
                service.evaluate(7L, 34L, 1_500_000L, completion.plusDays(1)).status());
        assertEquals(RecommendationStatus.UNCONFIRMED,
                service.evaluate(7L, 34L, 1_500_000L, null).status());
        verifyNoInteractions(onboarding, mydata, verified, query, assembler, cashflow, debts, planned, securities);
    }
}
