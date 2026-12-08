package com.won.payday.account.service;

import com.won.payday.account.domain.BankAccount;
import com.won.payday.account.repository.BankAccountRepository;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class HomeBankAccountServiceTest {
    private final BankAccountRepository repository = mock(BankAccountRepository.class);
    private final HomeBankAccountService service = new HomeBankAccountService(repository);

    private BankAccount account(String institution, String status, String number, Long balance) {
        BankAccount row = mock(BankAccount.class);
        when(row.getInstitutionCode()).thenReturn(institution);
        when(row.getAccountStatus()).thenReturn(status);
        when(row.getAccountType()).thenReturn("DEMAND_DEPOSIT");
        when(row.getCurrencyCode()).thenReturn("KRW");
        when(row.getIsMinus()).thenReturn(false);
        when(row.getProductName()).thenReturn("테스트 입출금");
        when(row.getAccountNumberMasked()).thenReturn(number);
        when(row.getBalance()).thenReturn(balance);
        when(row.getBalanceAsOf()).thenReturn(OffsetDateTime.parse("2026-12-08T00:00:00+09:00"));
        return row;
    }

    @Test
    void returnsOnlyOwnActiveWooriDemandDepositsWithMaskedNumber() {
        var accounts = List.of(
                account("0010001", "ACTIVE", "******4821", 123456L),
                account("other", "ACTIVE", "******9999", 99L),
                account("0010001", "CLOSED", "******1111", 100L));
        when(repository.findAllOwnedByUserId(1L)).thenReturn(accounts);
        var result = service.read(1L).accounts();
        assertEquals(1, result.size());
        assertEquals("****4821", result.getFirst().maskedNumber());
        assertEquals(123456L, result.getFirst().balanceKrw());
        verify(repository).findAllOwnedByUserId(1L);
        when(repository.findAllOwnedByUserId(2L)).thenReturn(List.of());
        assertTrue(service.read(2L).accounts().isEmpty());
    }

    @Test
    void neverReturnsUnmaskedNumberOrUnknownBalanceAsZero() {
        var accounts = List.of(
                account("0010001", "ACTIVE", "1234567890", null),
                account("0010001", "ACTIVE", "****1234", 0L));
        when(repository.findAllOwnedByUserId(1L)).thenReturn(accounts);
        var result = service.read(1L).accounts();
        assertNull(result.getFirst().maskedNumber());
        assertNull(result.getFirst().balanceKrw());
        assertEquals(0L, result.getLast().balanceKrw());
    }
}
