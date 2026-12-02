package com.won.payday.payday.service;

import static com.won.payday.payday.dto.SalaryDtos.Kind.BONUS;
import static com.won.payday.payday.dto.SalaryDtos.Kind.SALARY;
import static com.won.payday.payday.dto.SalaryDtos.Match.IGNORED;
import static com.won.payday.payday.dto.SalaryDtos.Match.UNCONFIRMED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.won.payday.account.repository.BankAccountRepository;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.member.repository.PaydayUserRepository;
import com.won.payday.member.service.SetupReceipts;
import com.won.payday.mydata.service.MockMydataService;
import com.won.payday.notification.repository.PaydayNotificationRepository;
import com.won.payday.payday.domain.PayrollEventReceipt;
import com.won.payday.payday.dto.SalaryDtos.Event;
import com.won.payday.payday.dto.SalaryDtos.Kind;
import com.won.payday.payday.repository.PaydaySettingRepository;
import com.won.payday.payday.repository.PayrollEventReceiptRepository;
import com.won.payday.transaction.repository.BankTransactionRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PayrollEventServiceTest {
    private static final String ID = "event-1";
    private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-11-25T03:00:00Z");

    private final PayrollEventReceiptRepository receipts = mock(PayrollEventReceiptRepository.class);
    private final BankAccountRepository accounts = mock(BankAccountRepository.class);
    private final BankTransactionRepository transactions = mock(BankTransactionRepository.class);
    private final PaydayNotificationRepository notifications = mock(PaydayNotificationRepository.class);
    private final PayrollEventService service = new PayrollEventService(receipts, accounts, transactions,
            mock(PaydaySettingRepository.class), mock(PaydayUserRepository.class), mock(MockMydataService.class),
            mock(SalaryPrincipalService.class), notifications, Clock.fixed(NOW.toInstant(), ZoneOffset.UTC));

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
