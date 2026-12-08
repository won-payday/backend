package com.won.payday.payday.service;

import static com.won.payday.global.domain.FinanceEnums.ClassificationStatus.CONFIRMED;
import static com.won.payday.global.domain.FinanceEnums.TransactionCategory.SALARY;
import static com.won.payday.global.domain.FinanceEnums.TransactionDirection.IN;
import static com.won.payday.payday.dto.SalaryDtos.Eligibility.ELIGIBLE;
import static com.won.payday.payday.dto.SalaryDtos.Eligibility.UNAVAILABLE;
import static com.won.payday.payday.dto.SalaryDtos.Eligibility.UNCONFIRMED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.won.payday.account.domain.BankAccount;
import com.won.payday.account.repository.BankAccountRepository;
import com.won.payday.allocation.repository.AllocationPlanRepository;
import com.won.payday.global.domain.FinanceEnums.DedupStatus;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.mydata.service.MockMydataPolicy.Scope;
import com.won.payday.mydata.service.MockMydataService;
import com.won.payday.mydata.service.MockMydataService.VerifiedSync;
import com.won.payday.mydata.service.MockSourceReplay.Proof;
import com.won.payday.mydata.service.VerifiedTransactionReader;
import com.won.payday.payday.domain.PaydaySetting;
import com.won.payday.payday.repository.PaydaySettingRepository;
import com.won.payday.transaction.domain.BankTransaction;
import com.won.payday.transaction.repository.BankTransactionRepository;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Decision;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Ref;
import com.won.payday.transaction.service.TransactionClassificationPolicy.Source;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SalaryPrincipalServiceTest {
    private static final long OWNER = 7L;
    private static final long ACCOUNT = 12L;
    private static final long TRANSACTION = 34L;
    private static final String REFERENCE = "test-salary";
    private static final OffsetDateTime AS_OF = OffsetDateTime.parse("2026-11-25T12:00:00+09:00");

    private final BankTransactionRepository transactions = mock(BankTransactionRepository.class);
    private final BankAccountRepository accounts = mock(BankAccountRepository.class);
    private final PaydaySettingRepository settings = mock(PaydaySettingRepository.class);
    private final AllocationPlanRepository plans = mock(AllocationPlanRepository.class);
    private final MockMydataService mydata = mock(MockMydataService.class);
    private final VerifiedTransactionReader verifiedTransactions = mock(VerifiedTransactionReader.class);
    private final SalaryRemainingPrincipalReview remainingReview = mock(SalaryRemainingPrincipalReview.class);
    private final com.won.payday.ai.service.ExistingSalaryRecommendation recommendations =
            mock(com.won.payday.ai.service.ExistingSalaryRecommendation.class);
    private final SalaryPrincipalService service = new SalaryPrincipalService(transactions, accounts, settings, plans,
            mydata, verifiedTransactions, remainingReview, recommendations);

    @Test
    @DisplayName("급여 잔여액으로 조회와 세션의 동일 원금 상한을 검증한다")
    void verifiesSharedCapAndUnallocatedAmount() {
        ownedSalary();
        verifiedSalary();

        var detail = service.get(OWNER, REFERENCE);
        assertEquals(ELIGIBLE, detail.eligibility());
        assertNull(detail.creditedAt());
        assertEquals(3_200_000L, detail.amountKrw());
        assertEquals(3_100_000L, detail.selectableMaxKrw());
        assertEquals(50_000L, service.requirePrincipal(OWNER, REFERENCE, 3_050_000L).unallocatedKrw());
        assertEquals(ErrorCode.INSUFFICIENT_FUNDS, assertThrows(BusinessException.class,
                () -> service.requirePrincipal(OWNER, REFERENCE, 3_100_001L)).getErrorCode());
    }

    @Test
    @DisplayName("신규·기존 급여 공통 최소 원금 20만원과 기존 선택 상한을 검증한다")
    void enforcesMinimumPrincipalWithoutChangingAvailableCap() {
        ownedSalary();
        verifiedSalary();
        for (long amount : new long[]{500L, 199_999L}) {
            assertEquals(ErrorCode.BELOW_MIN_PRINCIPAL, assertThrows(BusinessException.class,
                    () -> service.requirePrincipal(OWNER, REFERENCE, amount)).getErrorCode());
        }
        assertEquals(ErrorCode.INVALID_INPUT, assertThrows(BusinessException.class,
                () -> service.requirePrincipal(OWNER, REFERENCE, 0L)).getErrorCode());
        assertEquals(200_000L, service.requirePrincipal(OWNER, REFERENCE, 200_000L).selectedKrw());
        assertEquals(2_900_000L, service.requirePrincipal(OWNER, REFERENCE, 200_000L).unallocatedKrw());
        assertEquals(3_100_000L, service.requirePrincipal(OWNER, REFERENCE, 3_100_000L).selectedKrw());
        assertEquals(ErrorCode.INSUFFICIENT_FUNDS, assertThrows(BusinessException.class,
                () -> service.requirePrincipal(OWNER, REFERENCE, 3_100_001L)).getErrorCode());
        var account = accounts.findOwnedById(ACCOUNT, OWNER).orElseThrow();
        var txn = transactions.findOwnedByReference(OWNER, REFERENCE).getFirst();
        var setting = settings.findAllOwnedByUserId(OWNER).getFirst();
        var verified = mydata.findVerifiedSync(OWNER).orElseThrow();
        when(remainingReview.evaluate(OWNER, account, txn, setting, verified))
                .thenReturn(new SalaryRemainingCalculator.Result(3_100_000, 199_999));
        assertEquals(199_999L, service.get(OWNER, REFERENCE).selectableMaxKrw());
        assertEquals(ErrorCode.INSUFFICIENT_FUNDS, assertThrows(BusinessException.class,
                () -> service.requirePrincipal(OWNER, REFERENCE, 200_000L)).getErrorCode());
        org.mockito.Mockito.verifyNoInteractions(recommendations);
    }

    @Test
    @DisplayName("출금가능액이 0원인 경우와 확인되지 않은 경우를 구분한다")
    void separatesKnownZeroFromUnknownBalance() {
        ownedSalary();
        verifiedSalary();
        var account = accounts.findOwnedById(ACCOUNT, OWNER).orElseThrow();
        var txn = transactions.findOwnedByReference(OWNER, REFERENCE).getFirst();
        var setting = settings.findAllOwnedByUserId(OWNER).getFirst();
        var verified = mydata.findVerifiedSync(OWNER).orElseThrow();
        when(remainingReview.evaluate(OWNER,account,txn,setting,verified))
                .thenReturn(new SalaryRemainingCalculator.Result(3_100_000,0));
        assertEquals(UNAVAILABLE, service.get(OWNER, REFERENCE).eligibility());
        assertEquals(0L, service.get(OWNER, REFERENCE).selectableMaxKrw());
        when(remainingReview.evaluate(OWNER,account,txn,setting,verified)).thenReturn(null);
        assertEquals(UNCONFIRMED, service.get(OWNER, REFERENCE).eligibility());
        assertNull(service.get(OWNER, REFERENCE).selectableMaxKrw());
    }

    @Test
    @DisplayName("미조회와 다른 고객 또는 취소된 급여 거래를 구분한다")
    void guardsUnverifiedAndReversedTransactions() {
        ownedSalary();
        assertEquals(UNCONFIRMED, service.get(OWNER, REFERENCE).eligibility());
        assertEquals(ErrorCode.NOT_FOUND, assertThrows(BusinessException.class,
                () -> service.get(OWNER + 1, REFERENCE)).getErrorCode());
        when(transactions.hasRelatedReversal(OWNER, TRANSACTION)).thenReturn(true);
        assertEquals(ErrorCode.NOT_FOUND, assertThrows(BusinessException.class,
                () -> service.get(OWNER, REFERENCE)).getErrorCode());
    }

    @Test
    @DisplayName("일반 상세·선택 원금 검증은 기존 급여 권장 선계산을 호출하지 않는다")
    void optInOnly() {
        ownedSalary();
        verifiedSalary();
        var normal = service.get(OWNER, REFERENCE);
        assertEquals(com.won.payday.payday.dto.SalaryDtos.RecommendationStatus.NOT_REQUESTED,
                normal.allocationRecommendationStatus());
        assertNull(normal.requiredReserveKrw());
        service.requirePrincipal(OWNER, REFERENCE, 3_050_000L);
        org.mockito.Mockito.verifyNoInteractions(recommendations);
        when(recommendations.evaluate(OWNER, TRANSACTION, 3_100_000L, null))
                .thenReturn(new com.won.payday.payday.dto.SalaryDtos.Recommendation(2_800_000L, 300_000L,
                        com.won.payday.payday.dto.SalaryDtos.RecommendationStatus.RECOMMENDED));
        var preview = service.get(OWNER, REFERENCE, true);
        assertEquals(3_100_000L, preview.selectableMaxKrw());
        assertEquals(2_800_000L, preview.requiredReserveKrw());
        assertEquals(300_000L, preview.allocatableSurplusKrw());
        org.junit.jupiter.api.Assertions.assertTrue(preview.allocationRecommended());
        org.mockito.Mockito.verify(recommendations).evaluate(OWNER, TRANSACTION, 3_100_000L, null);
    }

    @Test
    @DisplayName("미확인 급여는 선계산을 호출하지 않고 카드 미권장으로 반환한다")
    void unknownSkipsRecommendation() {
        ownedSalary();
        var result = service.get(OWNER, REFERENCE, true);
        assertEquals(com.won.payday.payday.dto.SalaryDtos.RecommendationStatus.UNCONFIRMED,
                result.allocationRecommendationStatus());
        org.junit.jupiter.api.Assertions.assertFalse(result.allocationRecommended());
        org.mockito.Mockito.verifyNoInteractions(recommendations);
    }

    private void ownedSalary() {
        var transaction = mock(BankTransaction.class);
        when(transaction.getId()).thenReturn(TRANSACTION);
        when(transaction.getAccountId()).thenReturn(ACCOUNT);
        when(transaction.getSourceRowKey()).thenReturn(REFERENCE);
        when(transaction.getCategory()).thenReturn(SALARY);
        when(transaction.getDirection()).thenReturn(IN);
        when(transaction.getClassificationStatus()).thenReturn(CONFIRMED);
        when(transaction.getDedupStatus()).thenReturn(DedupStatus.CONFIRMED);
        when(transaction.getReversalOfId()).thenReturn(null);
        when(transaction.getAmount()).thenReturn(3_200_000L);
        when(transaction.getTransDate()).thenReturn(AS_OF.toLocalDate());
        when(transactions.findOwnedByReference(OWNER, REFERENCE)).thenReturn(List.of(transaction));

        var account = mock(BankAccount.class);
        when(account.getId()).thenReturn(ACCOUNT);
        when(account.getUserId()).thenReturn(OWNER);
        when(account.getInstitutionCode()).thenReturn("0010001");
        when(account.getAccountType()).thenReturn("DEMAND_DEPOSIT");
        when(account.getAccountStatus()).thenReturn("ACTIVE");
        when(account.getIsMinus()).thenReturn(false);
        when(account.getCurrencyCode()).thenReturn("KRW");
        when(account.getSyncId()).thenReturn(1L);
        when(account.getBalanceAsOf()).thenReturn(AS_OF);
        when(account.getBalance()).thenReturn(3_450_000L);
        when(account.getWithdrawableAmount()).thenReturn(3_300_000L);
        when(accounts.findOwnedById(ACCOUNT, OWNER)).thenReturn(Optional.of(account));
        var setting = PaydaySetting.forCustomer(OWNER);
        setting.setSalaryAccountId(ACCOUNT);
        when(settings.findAllOwnedByUserId(OWNER)).thenReturn(List.of(setting));
    }

    private void verifiedSalary() {
        var proof = mock(Proof.class);
        when(proof.complete()).thenReturn(true);
        when(proof.evidenceIds()).thenReturn(List.of(1L));
        when(mydata.findVerifiedSync(OWNER)).thenReturn(
                Optional.of(new VerifiedSync(OWNER, "sync", AS_OF, Map.of(Scope.BANK_DETAIL.key, proof))));
        var decision = new Decision(new Ref(Source.BANK, TRANSACTION), ACCOUNT, AS_OF.toLocalDate(), SALARY,
                CONFIRMED, false, 0L, 3_200_000L, 3_200_000L, false, true);
        when(verifiedTransactions.read(OWNER)).thenReturn(
                new VerifiedTransactionReader.Batch(OWNER, "sync", AS_OF, List.of(decision)));
        var account = accounts.findOwnedById(ACCOUNT, OWNER).orElseThrow();
        var txn = transactions.findOwnedByReference(OWNER, REFERENCE).getFirst();
        var setting = settings.findAllOwnedByUserId(OWNER).getFirst();
        var verified = mydata.findVerifiedSync(OWNER).orElseThrow();
        when(remainingReview.evaluate(OWNER,account,txn,setting,verified))
                .thenReturn(new SalaryRemainingCalculator.Result(3_100_000,3_100_000));
    }
}
