package com.won.payday.payday.service;

import static com.won.payday.payday.dto.SalaryDtos.Kind.BONUS;
import static com.won.payday.payday.dto.SalaryDtos.Kind.SALARY;
import static com.won.payday.payday.dto.SalaryDtos.Match.IGNORED;
import static com.won.payday.payday.dto.SalaryDtos.Match.MATCHED;
import static com.won.payday.payday.dto.SalaryDtos.Match.UNCONFIRMED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.won.payday.account.domain.BankAccount;
import com.won.payday.account.repository.BankAccountRepository;
import com.won.payday.global.domain.FinanceEnums.ClassificationSource;
import com.won.payday.global.domain.FinanceEnums.ClassificationStatus;
import com.won.payday.global.domain.FinanceEnums.DedupStatus;
import com.won.payday.global.domain.FinanceEnums.PaydayShiftRule;
import com.won.payday.global.domain.FinanceEnums.TransactionCategory;
import com.won.payday.global.domain.FinanceEnums.TransactionDirection;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.member.domain.PaydayUser;
import com.won.payday.member.repository.PaydayUserRepository;
import com.won.payday.member.service.SetupMutationService;
import com.won.payday.member.service.SetupReceipts;
import com.won.payday.mydata.repository.FinanceAccessRequestRepository;
import com.won.payday.mydata.repository.FinanceConnectionRepository;
import com.won.payday.mydata.service.MockAssetReader;
import com.won.payday.mydata.service.MockMydataPolicy;
import com.won.payday.mydata.service.MockMydataService;
import com.won.payday.mydata.service.MockSourceReplay;
import com.won.payday.mydata.service.TermsCatalog;
import com.won.payday.mydata.service.ServiceTermsConsent;
import com.won.payday.notification.repository.PaydayNotificationRepository;
import com.won.payday.payday.domain.PaydaySetting;
import com.won.payday.payday.domain.PayrollEventReceipt;
import com.won.payday.payday.dto.SalaryDtos.Event;
import com.won.payday.payday.dto.SalaryDtos.Kind;
import com.won.payday.payday.repository.PaydaySettingRepository;
import com.won.payday.payday.repository.PayrollEventReceiptRepository;
import com.won.payday.transaction.domain.BankTransaction;
import com.won.payday.transaction.repository.BankTransactionRepository;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.test.util.ReflectionTestUtils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class PayrollEventServiceTest {
    private static final String ID = "event-1";
    private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-11-25T03:00:00Z");

    private final PayrollEventReceiptRepository receipts = mock(PayrollEventReceiptRepository.class);
    private final BankAccountRepository accounts = mock(BankAccountRepository.class);
    private final BankTransactionRepository transactions = mock(BankTransactionRepository.class);
    private final PaydayNotificationRepository notifications = mock(PaydayNotificationRepository.class);
    private final PaydaySettingRepository settings = mock(PaydaySettingRepository.class);
    private final MockMydataService mydata = mock(MockMydataService.class);
    private final SalaryPrincipalService salaries = mock(SalaryPrincipalService.class);
    private final SetupMutationService mutation = mock(SetupMutationService.class);
    private final PayrollEventService service = new PayrollEventService(receipts, accounts, transactions,
            settings, mydata, salaries, notifications, Clock.fixed(NOW.toInstant(), ZoneOffset.UTC),
            mock(SetupReceipts.class), mutation);

    @Test
    @DisplayName("성과급은 계좌나 급여 원본을 조회하지 않고 제외한다")
    void ignoresNonPayroll() {
        var event = event(BONUS, NOW.toInstant(), 100_000);
        String key = SetupReceipts.keyHash(ID);
        when(receipts.insertIfAbsent(key, fingerprint(event), "IGNORED", null, NOW)).thenReturn(1);
        assertEquals(IGNORED, service.receive(event).state());
        verifyNoInteractions(accounts, transactions, notifications);
    }

    @Test
    @DisplayName("근거 없는 모의 급여 후보를 보류하며 알림을 등록하지 않는다")
    void holdsUnknownAccount() {
        var event = event(SALARY, NOW.toInstant(), 3_200_000);
        String key = SetupReceipts.keyHash(ID);
        when(receipts.insertIfAbsent(key, fingerprint(event), "UNCONFIRMED", null, NOW)).thenReturn(1);
        assertEquals(UNCONFIRMED, service.receive(event).state());
        verify(accounts).findByInstitutionCodeAndSourceAccountKey("0010001", event.accountRef());
        verifyNoInteractions(transactions, notifications);
    }

    @Test
    @DisplayName("기관 조회의 일시 장애 후 같은 이벤트를 다시 판정할 수 있다")
    void retriesSameEventAfterTemporaryOutage() {
        var event = event(SALARY, NOW.toInstant(), 3_200_000);
        long owner = 7L;
        var account = mock(BankAccount.class);
        when(account.getUserId()).thenReturn(owner);
        when(accounts.findByInstitutionCodeAndSourceAccountKey("0010001", event.accountRef()))
                .thenReturn(List.of(account));
        var users = mock(PaydayUserRepository.class);
        var user = mock(PaydayUser.class);
        when(users.lockAuthenticatedCustomer(owner)).thenReturn(Optional.of(user));
        var jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(eq("SELECT clock_timestamp()"),
                ArgumentMatchers.<RowMapper<OffsetDateTime>>any())).thenReturn(NOW);
        var policy = mock(MockMydataPolicy.class);
        when(policy.requireEnabled(owner,NOW))
                .thenThrow(new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE)).thenReturn(NOW);
        var mydata = new MockMydataService(users, mock(FinanceConnectionRepository.class),
                mock(FinanceAccessRequestRepository.class), jdbc, policy,
                mock(MockSourceReplay.class), mock(MockAssetReader.class), mock(SetupMutationService.class),
                mock(EntityManager.class), mock(TermsCatalog.class), mock(ServiceTermsConsent.class),
                mock(com.won.payday.transaction.classify.TransactionAutoClassifier.class));
        var payroll = new PayrollEventService(receipts, accounts, transactions, mock(PaydaySettingRepository.class),
                mydata, mock(SalaryPrincipalService.class), notifications, Clock.fixed(NOW.toInstant(), ZoneOffset.UTC),
                mock(SetupReceipts.class), mock(SetupMutationService.class));
        String key = SetupReceipts.keyHash(ID);

        var unavailable = assertThrows(BusinessException.class, () -> payroll.receive(event));
        assertEquals(ErrorCode.TEMPORARILY_UNAVAILABLE, unavailable.getErrorCode());
        verify(receipts).findByEventKeyHash(key);
        verifyNoMoreInteractions(receipts);

        // 조회 서비스는 복구됐지만 현재 동의가 없어, 같은 ID에 첫 업무 판정을 기록한다.
        when(receipts.insertIfAbsent(key, fingerprint(event), "UNCONFIRMED", null, NOW)).thenReturn(1);
        assertEquals(UNCONFIRMED, payroll.receive(event).state());
        verify(receipts).insertIfAbsent(key, fingerprint(event), "UNCONFIRMED", null, NOW);
        verify(users,times(2)).lockAuthenticatedCustomer(owner);
        verifyNoInteractions(notifications);
    }

    @Test
    @DisplayName("같은 이벤트는 접수 결과를 재사용하고 본문 변경은 충돌로 거절한다")
    void replaysNormalizedTimestampAndRejectsChangedBody() {
        var original = event(SALARY, NOW.toInstant(), 3_200_000);
        var receipt = mock(PayrollEventReceipt.class);
        when(receipt.getRequestFingerprint()).thenReturn(fingerprint(original));
        when(receipt.getMatchState()).thenReturn(UNCONFIRMED);
        when(receipts.findByEventKeyHash(SetupReceipts.keyHash(ID))).thenReturn(Optional.of(receipt));

        var otherOffset = new Event(ID, original.transactionRef(), original.accountRef(), original.payerLabel(),
                original.postedAt().withOffsetSameInstant(ZoneOffset.ofHours(9)), original.amountKrw(), SALARY);
        assertFalse(service.receive(otherOffset).notificationSent());
        assertEquals(ErrorCode.EVENT_CONFLICT, assertThrows(BusinessException.class,
                () -> service.receive(event(SALARY, NOW.toInstant(), 3_199_999))).getErrorCode());
        verifyNoInteractions(accounts, transactions, notifications);
    }

    private static final long OWNER = 7L;
    private static final long ACCOUNT_ID = 11L;
    private static final long TXN_ID = 100L;
    private static final long PRIOR_AMOUNT = 3_000_000L;
    private static final LocalDate PAY_DATE = LocalDate.of(2026, 11, 25);
    private static final String COMPANY = CompanyMatchToken.of("합성 급여");

    /** 종류 미확인 입금 판정에 필요한 고객 설정·계좌·거래·직전 월급을 mock/실객체로 구성한다. */
    private BankTransaction arrangeUnknown(Event event, String settingToken, Long priorAmount) {
        var account = mock(BankAccount.class);
        when(account.getId()).thenReturn(ACCOUNT_ID);
        when(account.getUserId()).thenReturn(OWNER);
        when(account.getInstitutionCode()).thenReturn("0010001");
        when(account.getAccountType()).thenReturn("DEMAND_DEPOSIT");
        when(account.getAccountStatus()).thenReturn("ACTIVE");
        when(account.getIsMinus()).thenReturn(false);
        when(account.getCurrencyCode()).thenReturn("KRW");
        when(account.getSyncId()).thenReturn(5L);
        when(account.getBalanceAsOf()).thenReturn(NOW);
        when(accounts.findByInstitutionCodeAndSourceAccountKey("0010001", event.accountRef()))
                .thenReturn(List.of(account));

        var proof = mock(MockSourceReplay.Proof.class);
        when(proof.complete()).thenReturn(true);
        when(proof.evidenceIds()).thenReturn(List.of(5L));
        var sync = mock(MockMydataService.VerifiedSync.class);
        when(sync.owner()).thenReturn(OWNER);
        when(sync.sourceAsOf()).thenReturn(NOW);
        when(sync.proofs()).thenReturn(Map.of(MockMydataPolicy.Scope.BANK_DETAIL.key, proof));
        when(mydata.findVerifiedSyncOrThrowIfUnavailable(OWNER)).thenReturn(Optional.of(sync));

        var setting = newEntity(PaydaySetting.class);
        setting.setSalaryAccountId(ACCOUNT_ID);
        setting.setCompanyMatchToken(settingToken);
        setting.setPaydayDayOfMonth(25);
        setting.setPaydayShiftRule(PaydayShiftRule.CALENDAR_DAY);
        setting.setSalaryNotificationEnabled(false);
        when(settings.findAllOwnedByUserId(OWNER)).thenReturn(List.of(setting));

        var txn = newEntity(BankTransaction.class);
        ReflectionTestUtils.setField(txn, "id", TXN_ID);
        txn.setAccountId(ACCOUNT_ID);
        txn.setSourceRowKey(event.transactionRef());
        txn.setDedupStatus(DedupStatus.CONFIRMED);
        txn.setTransDate(PAY_DATE);
        txn.setTransAt(event.postedAt());
        txn.setDirection(TransactionDirection.IN);
        txn.setAmount(event.amountKrw());
        txn.setCategory(TransactionCategory.OTHER_INCOME);
        txn.setClassificationStatus(ClassificationStatus.CANDIDATE);
        txn.setClassificationSource(ClassificationSource.PATTERN);
        txn.setCounterpartyToken(COMPANY);
        when(transactions.findOwnedByReference(OWNER, event.transactionRef())).thenReturn(List.of(txn));

        var prior = new ArrayList<BankTransaction>();
        if (priorAmount != null) {
            var previous = newEntity(BankTransaction.class);
            previous.setAmount(priorAmount);
            prior.add(previous);
        }
        when(transactions.findPreviousConfirmedSalaries(eq(OWNER), eq(ACCOUNT_ID), eq(TXN_ID), eq(PAY_DATE),
                ArgumentMatchers.any())).thenReturn(prior);
        when(salaries.isVerifiedSalary(OWNER, TXN_ID)).thenReturn(true);
        when(salaries.isVerifiedSalaryIfConfirmed(OWNER, TXN_ID)).thenReturn(true);
        when(receipts.insertIfAbsent(ArgumentMatchers.any(), ArgumentMatchers.any(), ArgumentMatchers.any(),
                ArgumentMatchers.any(), ArgumentMatchers.any())).thenReturn(1);
        return txn;
    }

    private static <T> T newEntity(Class<T> type) {
        try {
            var constructor = type.getDeclaredConstructor();
            constructor.setAccessible(true);
            return constructor.newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    @DisplayName("종류 미확인 입금이 설정과 모두 맞으면 급여로 판정한다")
    void unknownKindMatchingSettingsIsMatched() {
        var event = event(Kind.UNKNOWN, NOW.toInstant(), 3_200_000);
        arrangeUnknown(event, COMPANY, PRIOR_AMOUNT);
        assertEquals(MATCHED, service.receive(event).state());
    }

    @Test
    @DisplayName("종류 미확인 입금이 맞으면 거래를 급여·확정·규칙 출처로 저장하고 분석을 무효화한다")
    void unknownKindWritesSalaryRuleSource() {
        var event = event(Kind.UNKNOWN, NOW.toInstant(), 3_200_000);
        var txn = arrangeUnknown(event, COMPANY, PRIOR_AMOUNT);
        service.receive(event);
        assertEquals(TransactionCategory.SALARY, txn.getCategory());
        assertEquals(ClassificationStatus.CONFIRMED, txn.getClassificationStatus());
        assertEquals(ClassificationSource.RULE, txn.getClassificationSource());
        assertEquals(Boolean.FALSE, txn.getConsumptionIncluded());
        verify(transactions).save(txn);
        verify(mutation).invalidateAnalysis(OWNER);
    }

    @Test
    @DisplayName("직전 확정 월급이 없으면 종류 미확인 입금은 미확정으로 두고 저장하지 않는다")
    void unknownKindWithoutPriorConfirmedSalaryStaysUnconfirmed() {
        var event = event(Kind.UNKNOWN, NOW.toInstant(), 3_200_000);
        var txn = arrangeUnknown(event, COMPANY, null);
        assertEquals(UNCONFIRMED, service.receive(event).state());
        assertEquals(TransactionCategory.OTHER_INCOME, txn.getCategory());
        verifyNoInteractions(mutation);
    }

    @Test
    @DisplayName("회사 토큰이 설정과 다르면 종류 미확인 입금은 미확정으로 둔다")
    void unknownKindWrongCompanyStaysUnconfirmed() {
        var event = event(Kind.UNKNOWN, NOW.toInstant(), 3_200_000);
        var txn = arrangeUnknown(event, CompanyMatchToken.of("다른 회사"), PRIOR_AMOUNT);
        assertEquals(UNCONFIRMED, service.receive(event).state());
        assertEquals(TransactionCategory.OTHER_INCOME, txn.getCategory());
        verifyNoInteractions(mutation);
    }

    @Test
    @DisplayName("직전 확정 월급 대비 10%를 넘으면 종류 미확인 입금은 미확정으로 둔다")
    void unknownKindAmountOverTenPercentStaysUnconfirmed() {
        var event = event(Kind.UNKNOWN, NOW.toInstant(), 3_300_001);
        var txn = arrangeUnknown(event, COMPANY, PRIOR_AMOUNT);
        assertEquals(UNCONFIRMED, service.receive(event).state());
        assertEquals(TransactionCategory.OTHER_INCOME, txn.getCategory());
        verifyNoInteractions(mutation);
    }

    @Test
    @DisplayName("고객이 급여가 아닌 분류로 직접 정한 거래는 종류 미확인 입금이어도 덮어쓰지 않는다")
    void unknownKindCustomerProtectedStaysUnconfirmed() {
        var event = event(Kind.UNKNOWN, NOW.toInstant(), 3_200_000);
        var txn = arrangeUnknown(event, COMPANY, PRIOR_AMOUNT);
        txn.setClassificationSource(ClassificationSource.CUSTOMER);
        txn.setClassificationStatus(ClassificationStatus.CONFIRMED);
        assertEquals(UNCONFIRMED, service.receive(event).state());
        assertEquals(TransactionCategory.OTHER_INCOME, txn.getCategory());
        verifyNoInteractions(mutation);
    }

    @Test
    @DisplayName("이미 급여로 확정된 거래는 다시 저장하지 않고 급여로 판정한다")
    void unknownKindAlreadyConfirmedSalaryWritesNothing() {
        var event = event(Kind.UNKNOWN, NOW.toInstant(), 3_200_000);
        var txn = arrangeUnknown(event, COMPANY, PRIOR_AMOUNT);
        txn.setCategory(TransactionCategory.SALARY);
        txn.setClassificationStatus(ClassificationStatus.CONFIRMED);
        txn.setClassificationSource(ClassificationSource.SOURCE);
        assertEquals(MATCHED, service.receive(event).state());
        assertEquals(ClassificationSource.SOURCE, txn.getClassificationSource());
        verifyNoInteractions(mutation);
    }

    @Test
    @DisplayName("원천이 이미 확정한 급여 외 분류는 종류 미확인 입금이어도 덮어쓰지 않는다")
    void unknownKindSourceConfirmedNonSalaryStaysUnconfirmed() {
        var event = event(Kind.UNKNOWN, NOW.toInstant(), 3_200_000);
        var txn = arrangeUnknown(event, COMPANY, PRIOR_AMOUNT);
        txn.setClassificationSource(ClassificationSource.SOURCE);
        txn.setClassificationStatus(ClassificationStatus.CONFIRMED);
        assertEquals(UNCONFIRMED, service.receive(event).state());
        assertEquals(TransactionCategory.OTHER_INCOME, txn.getCategory());
        verify(transactions, never()).save(ArgumentMatchers.any());
        verifyNoInteractions(mutation);
    }

    @Test
    @DisplayName("급여 검증이 거절하면 거래를 저장하지 않고 분석도 무효화하지 않는다")
    void unknownKindVerificationRejectedLeavesRowUntouched() {
        var event = event(Kind.UNKNOWN, NOW.toInstant(), 3_200_000);
        var txn = arrangeUnknown(event, COMPANY, PRIOR_AMOUNT);
        when(salaries.isVerifiedSalaryIfConfirmed(OWNER, TXN_ID)).thenReturn(false);
        assertEquals(UNCONFIRMED, service.receive(event).state());
        assertEquals(TransactionCategory.OTHER_INCOME, txn.getCategory());
        assertEquals(ClassificationSource.PATTERN, txn.getClassificationSource());
        verify(transactions, never()).save(ArgumentMatchers.any());
        verifyNoInteractions(mutation);
    }

    @Test
    @DisplayName("접수 기록이 이미 있으면 재생만 하고 거래를 저장하지 않는다")
    void unknownKindWritesOnlyAfterReceiptInserted() {
        var event = event(Kind.UNKNOWN, NOW.toInstant(), 3_200_000);
        var txn = arrangeUnknown(event, COMPANY, PRIOR_AMOUNT);
        when(receipts.insertIfAbsent(ArgumentMatchers.any(), ArgumentMatchers.any(), ArgumentMatchers.any(),
                ArgumentMatchers.any(), ArgumentMatchers.any())).thenReturn(0);
        var receipt = mock(PayrollEventReceipt.class);
        when(receipt.getRequestFingerprint()).thenReturn(fingerprint(event));
        when(receipt.getMatchState()).thenReturn(MATCHED);
        when(receipts.findByEventKeyHash(SetupReceipts.keyHash(ID))).thenReturn(Optional.empty(), Optional.of(receipt));
        assertEquals(MATCHED, service.receive(event).state());
        assertEquals(TransactionCategory.OTHER_INCOME, txn.getCategory());
        verify(transactions, never()).save(ArgumentMatchers.any());
        verifyNoInteractions(mutation);
    }

    @Test
    @DisplayName("규칙으로 승격된 월급은 직전 월급 기준에서 제외한다")
    void baselineIgnoresRulePromotedSalary() {
        var event = event(Kind.UNKNOWN, NOW.toInstant(), 3_200_000);
        arrangeUnknown(event, COMPANY, PRIOR_AMOUNT);
        var promoted = newEntity(BankTransaction.class);
        promoted.setAmount(4_000_000L);
        promoted.setClassificationSource(ClassificationSource.RULE);
        var original = newEntity(BankTransaction.class);
        original.setAmount(PRIOR_AMOUNT);
        when(transactions.findPreviousConfirmedSalaries(eq(OWNER), eq(ACCOUNT_ID), eq(TXN_ID), eq(PAY_DATE),
                ArgumentMatchers.any())).thenReturn(List.of(promoted, original));
        assertEquals(MATCHED, service.receive(event).state());
    }

    @Test
    @DisplayName("성과급·실비·이체 종류는 설정을 조회하지 않고 제외한다")
    void bonusKindStillIgnored() {
        for (Kind kind : List.of(BONUS, Kind.REIMBURSEMENT, Kind.TRANSFER)) {
            var event = event(kind, NOW.toInstant(), 3_200_000);
            when(receipts.insertIfAbsent(ArgumentMatchers.any(), ArgumentMatchers.any(), eq("IGNORED"),
                    ArgumentMatchers.any(), ArgumentMatchers.any())).thenReturn(1);
            assertEquals(IGNORED, service.receive(event).state());
        }
        verifyNoInteractions(accounts, transactions, settings, mutation);
    }

    private static Event event(Kind kind, Instant posted, long amount) {
        return new Event(ID, "test-transaction", "test-account", "합성 급여",
                posted.atOffset(ZoneOffset.UTC), amount, kind);
    }

    private static String fingerprint(Event event) {
        return SetupReceipts.hash(List.of(event.transactionRef(), event.accountRef(), event.payerLabel(),
                event.postedAt().toInstant().toString(), event.amountKrw(), event.kind().name()));
    }
}
