package com.won.payday.payday.service;

import static com.won.payday.payday.dto.SalaryDtos.Kind.BONUS;
import static com.won.payday.payday.dto.SalaryDtos.Kind.SALARY;
import static com.won.payday.payday.dto.SalaryDtos.Match.IGNORED;
import static com.won.payday.payday.dto.SalaryDtos.Match.UNCONFIRMED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.won.payday.account.domain.BankAccount;
import com.won.payday.account.repository.BankAccountRepository;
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
import com.won.payday.payday.domain.PayrollEventReceipt;
import com.won.payday.payday.dto.SalaryDtos.Event;
import com.won.payday.payday.dto.SalaryDtos.Kind;
import com.won.payday.payday.repository.PaydaySettingRepository;
import com.won.payday.payday.repository.PayrollEventReceiptRepository;
import com.won.payday.transaction.repository.BankTransactionRepository;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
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
    private final PayrollEventService service = new PayrollEventService(receipts, accounts, transactions,
            mock(PaydaySettingRepository.class), mock(MockMydataService.class),
            mock(SalaryPrincipalService.class), notifications, Clock.fixed(NOW.toInstant(), ZoneOffset.UTC), mock(SetupReceipts.class));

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
                mydata, mock(SalaryPrincipalService.class), notifications, Clock.fixed(NOW.toInstant(), ZoneOffset.UTC), mock(SetupReceipts.class));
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

    private static Event event(Kind kind, Instant posted, long amount) {
        return new Event(ID, "test-transaction", "test-account", "합성 급여",
                posted.atOffset(ZoneOffset.UTC), amount, kind);
    }

    private static String fingerprint(Event event) {
        return SetupReceipts.hash(List.of(event.transactionRef(), event.accountRef(), event.payerLabel(),
                event.postedAt().toInstant().toString(), event.amountKrw(), event.kind().name()));
    }
}
