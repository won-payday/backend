package com.won.payday.ai.service;

import static com.won.payday.global.domain.FinanceEnums.*;
import static com.won.payday.mydata.service.MockMydataPolicy.Scope.BANK_AUTO_TRANSFER;
import static com.won.payday.mydata.service.MockMydataPolicy.Scope.SEC_ACCOUNT;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.won.payday.account.domain.SecuritiesAccount;
import com.won.payday.account.repository.SecuritiesAccountRepository;
import com.won.payday.ai.dto.FinancialSnapshot;
import com.won.payday.expense.domain.PlannedCashflow;
import com.won.payday.expense.service.ScheduledSecuritiesTransfers;
import com.won.payday.mydata.service.MockMydataService.VerifiedSync;
import com.won.payday.mydata.service.MockSourceReplay.Proof;
import com.won.payday.transaction.domain.AutoTransfer;
import com.won.payday.transaction.repository.AutoTransferRepository;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ScheduledSecuritiesAllocationTest {
    @Test
    @DisplayName("확인된 증권 정기이체를 기존 이체 보존 항목으로 한 번만 배정한다")
    void verifiedScheduleUsesExactInvestmentAmount() {
        var transfers = mock(AutoTransferRepository.class);
        var accounts = mock(SecuritiesAccountRepository.class);
        var read = new ScheduledSecuritiesTransfers(transfers, accounts);
        var rule = mock(AutoTransfer.class);
        var target = mock(SecuritiesAccount.class);
        var flow = mock(PlannedCashflow.class);
        var time = OffsetDateTime.parse("2026-12-03T10:00:00+09:00");
        var date = time.toLocalDate().plusDays(2);
        var proof = new VerifiedSync(1L, "sync", time, Map.of(
                BANK_AUTO_TRANSFER.key, new Proof(null, "bank", List.of(1L)),
                SEC_ACCOUNT.key, new Proof(null, "securities", List.of(2L))));
        when(transfers.findAllOwnedByUserId(1L)).thenReturn(List.of(rule));
        when(accounts.findAllOwnedByUserId(1L)).thenReturn(List.of(target));
        when(rule.getId()).thenReturn(3L);
        when(rule.getSyncId()).thenReturn(1L);
        when(rule.getSourceAccountId()).thenReturn(4L);
        when(rule.getStatus()).thenReturn(AutoTransferStatus.ACTIVE);
        when(rule.getRuleStatus()).thenReturn(AutoTransferRuleStatus.MOCK);
        when(rule.getScheduledOrgCode()).thenReturn("MOCK:SECURITIES");
        when(rule.getDestinationAccountKey()).thenReturn("verified-destination");
        when(rule.getAmount()).thenReturn(1000L);
        when(target.getSyncId()).thenReturn(2L);
        when(target.getId()).thenReturn(5L);
        when(target.getInstitutionCode()).thenReturn("MOCK:SECURITIES");
        when(target.getSourceAccountKey()).thenReturn("verified-destination");
        when(target.getCurrencyCode()).thenReturn("KRW");
        when(flow.getId()).thenReturn(6L);
        when(flow.getUserId()).thenReturn(1L);
        when(flow.getAutoTransferId()).thenReturn(3L);
        when(flow.getExpenseScheduleId()).thenReturn(null);
        when(flow.getSavingsContractId()).thenReturn(null);
        when(flow.getMatchedTransactionId()).thenReturn(null);
        when(flow.getSourceKind()).thenReturn(CashflowSourceKind.AUTO_TRANSFER);
        when(flow.getPaymentAccountId()).thenReturn(4L);
        when(flow.getDirection()).thenReturn(PlannedCashflowDirection.OUT);
        when(flow.getStatus()).thenReturn(PlannedCashflowStatus.SCHEDULED);
        when(flow.getScheduledDate()).thenReturn(date);
        when(flow.getExpectedProcessingDate()).thenReturn(date);
        when(flow.getCertainty()).thenReturn(Certainty.CONFIRMED);
        when(flow.getAmount()).thenReturn(1000L);

        var matched = read.read(1L, proof, List.of(flow));
        assertEquals(1, matched.size());
        var refs = new V5References(1, UUID.randomUUID(), 1, time);
        refs.register("flow", 6L);
        refs.register("bank", 4L);
        var targetRef = refs.register("securities", 5L);
        var financial = mock(FinancialSnapshot.class);
        var options = AnalysisFinancialInputs.recurringInvestmentOptions(financial, matched, refs, time.toLocalDate(), date.plusDays(1), 4L);
        var option = options.getFirst();
        assertEquals("SECURITIES_DEPOSIT", option.get("purpose"));
        assertEquals(targetRef, option.get("target_ref"));
        assertEquals(1000L, option.get("new_allocation_krw"));
        assertTrue(AnalysisCandidateVerifier.isScheduledSecurities(option));
        assertNull(AnalysisFinancialInputs.recurringInvestmentOptions(financial,
                List.of(matched.getFirst(), matched.getFirst()), refs, time.toLocalDate(), date.plusDays(1), 4L));
        assertTrue(AnalysisFinancialInputs.recurringInvestmentOptions(financial, matched, refs, time.toLocalDate(), date, 4L).isEmpty());
        when(flow.getProcessedAt()).thenReturn(time);
        assertTrue(read.read(1L, proof, List.of(flow)).isEmpty());
        when(flow.getProcessedAt()).thenReturn(null);
        when(target.getSourceAccountKey()).thenReturn("different-destination");
        assertTrue(read.read(1L, proof, List.of(flow)).isEmpty());
    }
}
