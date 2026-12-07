package com.won.payday.payday.service;

import com.won.payday.global.domain.FinanceEnums.LookupStatus;
import com.won.payday.global.domain.FinanceEnums.PaydayShiftRule;
import com.won.payday.mydata.domain.FinanceSync;
import com.won.payday.mydata.repository.FinanceSyncRepository;
import com.won.payday.mydata.service.MockMydataPolicy.Scope;
import com.won.payday.mydata.service.MockMydataService.VerifiedSync;
import com.won.payday.mydata.service.MockSourceReplay.Proof;
import com.won.payday.mydata.service.VerifiedTransactionReader;
import com.won.payday.payday.domain.PaydaySetting;
import com.won.payday.transaction.repository.BankTransactionRepository;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;
import static com.won.payday.global.domain.FinanceEnums.TransactionCategory.*;
import static com.won.payday.global.domain.FinanceEnums.TransactionDirection.*;
import static com.won.payday.payday.service.SalaryRemainingCalculatorTest.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SalaryRemainingPrincipalReviewTest {
    @Test
    @DisplayName("최근 연속 조회 기간과 동일 검증 버전이 필요하다")
    void completeCurrentCoverageAndSameVerifiedVersionAreRequired() {
        long owner = 7L, bankDetail = 41L;
        var financeSyncs = mock(FinanceSyncRepository.class);
        var transactions = mock(BankTransactionRepository.class);
        var reader = mock(VerifiedTransactionReader.class);
        var service = new SalaryRemainingPrincipalReview(financeSyncs, transactions, reader);
        var account = account(3_450_000,3_450_000,AS_OF);
        when(account.getUserId()).thenReturn(owner);
        when(account.getInstitutionCode()).thenReturn("0010001");
        when(account.getAccountType()).thenReturn("DEMAND_DEPOSIT");
        when(account.getAccountStatus()).thenReturn("ACTIVE");
        when(account.getIsMinus()).thenReturn(false);
        when(account.getCurrencyCode()).thenReturn("KRW");
        when(account.getSyncId()).thenReturn(bankDetail);
        var salary = row(1,SALARY,IN,3_200_000,AS_OF.minusHours(3));
        var out = row(2,VARIABLE_EXCLUDED,OUT,100_000,AS_OF.minusHours(1));
        var rows = List.of(salary,out);
        var setting = PaydaySetting.forCustomer(owner);
        setting.setSalaryAccountId(ACCOUNT);
        setting.setPaydayDayOfMonth(25);
        setting.setPaydayShiftRule(PaydayShiftRule.PREVIOUS_BUSINESS_DAY);

        var bankProof = mock(Proof.class);
        when(bankProof.complete()).thenReturn(true);
        when(bankProof.evidenceIds()).thenReturn(List.of(SYNC, 32L));
        var detailProof = mock(Proof.class);
        when(detailProof.complete()).thenReturn(true);
        when(detailProof.evidenceIds()).thenReturn(List.of(bankDetail));
        var verified = new VerifiedSync(owner,"sync",AS_OF,
                Map.of(Scope.BANK_DETAIL.key,detailProof,Scope.BANK_TRANSACTION.key,bankProof));

        var main = mock(FinanceSync.class);
        when(main.getId()).thenReturn(SYNC);
        when(main.getUserId()).thenReturn(owner);
        when(main.getScopeKey()).thenReturn("P01:MOCK_AGGREGATED");
        when(main.getInstitutionCode()).thenReturn("0010001");
        when(main.getEndpointCode()).thenReturn(Scope.BANK_TRANSACTION.endpoint);
        when(main.getSourceSystem()).thenReturn(Scope.BANK_TRANSACTION.sourceSystem());
        when(main.getLookupStatus()).thenReturn(LookupStatus.SUCCESS);
        when(main.getAllPagesFetched()).thenReturn(true);
        when(main.getDataAsOf()).thenReturn(AS_OF);
        when(main.getRangeStart()).thenReturn(DAY.minusMonths(3));
        when(main.getRangeEnd()).thenReturn(DAY);
        var history = mock(FinanceSync.class);
        when(history.getId()).thenReturn(32L);
        when(history.getScopeKey()).thenReturn("P01:MOCK_SAVINGS_HISTORY");

        // decisions(rows)는 mock getter를 호출하므로 when(...) 바깥에서 완성한다.
        var classified = decisions(rows);
        var batch = new VerifiedTransactionReader.Batch(owner,"sync",AS_OF,classified);
        var changedBatch = new VerifiedTransactionReader.Batch(owner,"changed",AS_OF,classified);
        when(financeSyncs.findAllOwnedByUserId(owner)).thenReturn(List.of(main,history));
        when(reader.read(owner)).thenReturn(batch);
        when(transactions.findAllOwnedByUserId(owner)).thenReturn(rows);
        assertEquals(new SalaryRemainingCalculator.Result(3_100_000,3_100_000),
                service.evaluate(owner,account,salary,setting,verified));

        when(main.getRangeStart()).thenReturn(DAY.plusDays(1));
        assertNull(service.evaluate(owner,account,salary,setting,verified));
        when(main.getRangeStart()).thenReturn(DAY.minusMonths(3));
        when(main.getRangeEnd()).thenReturn(DAY.minusDays(1));
        assertNull(service.evaluate(owner,account,salary,setting,verified));
        when(main.getRangeEnd()).thenReturn(DAY);
        when(reader.read(owner)).thenReturn(changedBatch);
        assertNull(service.evaluate(owner,account,salary,setting,verified));
        when(reader.read(owner)).thenReturn(batch);
        when(financeSyncs.findAllOwnedByUserId(owner)).thenReturn(List.of(history));
        assertNull(service.evaluate(owner,account,salary,setting,verified));
    }
}
