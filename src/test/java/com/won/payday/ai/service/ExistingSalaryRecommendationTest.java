package com.won.payday.ai.service;

import com.won.payday.expense.repository.PlannedCashflowRepository;
import com.won.payday.expense.service.ScheduledSecuritiesTransfers;
import com.won.payday.member.service.OnboardingService;
import com.won.payday.mydata.service.MockMydataService;
import com.won.payday.mydata.service.VerifiedTransactionReader;
import com.won.payday.payday.dto.SalaryDtos.RecommendationStatus;
import org.junit.jupiter.api.Test;
import java.time.OffsetDateTime;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ExistingSalaryRecommendationTest {
    private final OnboardingService onboarding = mock(OnboardingService.class, RETURNS_DEEP_STUBS);
    private final MockMydataService mydata = mock(MockMydataService.class);
    private final VerifiedTransactionReader verified = mock(VerifiedTransactionReader.class);
    private final FinancialDataQueryService query = mock(FinancialDataQueryService.class);
    private final V5RequestAssembler assembler = mock(V5RequestAssembler.class);
    private final V5CashflowProjection cashflow = mock(V5CashflowProjection.class);
    private final V5DebtProjection debts = mock(V5DebtProjection.class);
    private final PlannedCashflowRepository planned = mock(PlannedCashflowRepository.class);
    private final ScheduledSecuritiesTransfers securities = mock(ScheduledSecuritiesTransfers.class);
    private final ExistingSalaryRecommendation service = new ExistingSalaryRecommendation(onboarding, mydata,
            verified, query, assembler, cashflow, debts, planned, securities);

    @Test
    void recommendsAnyNonnegativeSurplusWithEligiblePrincipal() {
        var yes = ExistingSalaryRecommendation.classify(1_500_000L, 1_300_000L);
        assertEquals(1_300_000L, yes.requiredReserveKrw());
        assertEquals(200_000L, yes.allocatableSurplusKrw());
        assertTrue(yes.recommended());
        var below = ExistingSalaryRecommendation.classify(1_500_000L, 1_300_001L);
        assertEquals(199_999L, below.allocatableSurplusKrw());
        assertEquals(RecommendationStatus.RECOMMENDED, below.status());
        assertTrue(below.recommended());
        var above = ExistingSalaryRecommendation.classify(1_500_000L, 1_299_999L);
        assertEquals(200_001L, above.allocatableSurplusKrw());
        assertTrue(above.recommended());
        var exact = ExistingSalaryRecommendation.classify(1_500_000L, 1_500_000L);
        assertEquals(0L, exact.allocatableSurplusKrw());
        assertEquals(RecommendationStatus.RECOMMENDED, exact.status());
        assertTrue(exact.recommended());
        assertTrue(ExistingSalaryRecommendation.classify(200_000L, 199_999L).recommended());
        assertTrue(ExistingSalaryRecommendation.classify(200_000L, 0L).recommended());
        assertEquals(RecommendationStatus.BELOW_THRESHOLD,
                ExistingSalaryRecommendation.classify(199_999L, 0L).status());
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
        verifyNoInteractions(onboarding, mydata, verified, query, assembler, cashflow, debts, planned, securities);
    }

    @Test
    void incompleteOnboardingSkipsFinancialReads() {
        assertEquals(RecommendationStatus.UNCONFIRMED,
                service.evaluate(7L, 34L, 1_500_000L, null).status());
        verify(onboarding).entry(7L);
        verifyNoInteractions(mydata, verified, query, assembler, cashflow, debts, planned, securities);
    }

    @Test
    void missingVerifiedSourceRemainsUnknown() {
        when(onboarding.entry(7L).completed()).thenReturn(true);
        when(mydata.findVerifiedSync(7L)).thenReturn(java.util.Optional.empty());
        assertEquals(RecommendationStatus.UNCONFIRMED,
                service.evaluate(7L, 34L, 1_500_000L, null).status());
        verify(mydata).findVerifiedSync(7L);
        verifyNoInteractions(verified, query, assembler, cashflow, debts, planned, securities);
    }
}
