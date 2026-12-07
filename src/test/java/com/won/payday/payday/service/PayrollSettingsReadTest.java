package com.won.payday.payday.service;

import com.won.payday.account.domain.BankAccount;
import com.won.payday.account.repository.BankAccountRepository;
import com.won.payday.global.domain.FinanceEnums.PaydayShiftRule;
import com.won.payday.member.repository.PaydayUserRepository;
import com.won.payday.member.service.SetupMutationService;
import com.won.payday.mydata.service.MockMydataService;
import com.won.payday.payday.domain.PaydaySetting;
import com.won.payday.payday.repository.PaydaySettingRepository;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PayrollSettingsReadTest {
    private final MockMydataService mydata = mock(MockMydataService.class);
    private final BankAccountRepository bank = mock(BankAccountRepository.class);
    private final PaydaySettingRepository settings = mock(PaydaySettingRepository.class);
    private final PaydayUserRepository users = mock(PaydayUserRepository.class);
    private final SetupMutationService mutation = mock(SetupMutationService.class);
    private final PayrollSettingsService service = new PayrollSettingsService(mydata, bank, settings, users, mutation);

    private PaydaySetting saved() {
        var s = PaydaySetting.forCustomer(1L);
        s.setSalaryAccountId(10L);
        s.setLivingAccountId(11L);
        s.setPaydayDayOfMonth(25);
        s.setPaydayShiftRule(PaydayShiftRule.PREVIOUS_BUSINESS_DAY);
        s.setSalaryNotificationEnabled(false);
        s.setCompanyMatchToken("token-not-for-display");
        when(settings.findAllOwnedByUserId(1L)).thenReturn(List.of(s));
        var salary = mock(BankAccount.class);
        var living = mock(BankAccount.class);
        when(salary.getSourceAccountKey()).thenReturn("SALARY");
        when(living.getSourceAccountKey()).thenReturn("LIVING");
        when(bank.findOwnedById(10L,1L)).thenReturn(Optional.of(salary));
        when(bank.findOwnedById(11L,1L)).thenReturn(Optional.of(living));
        return s;
    }

    @Test
    @DisplayName("재연결 중에도 기존 OFF 및 표시 회사명과 계좌 참조를 반환한다")
    void savedOff() {
        saved().setCompanyDisplayName("모의회사");
        var result = service.get(1L);
        assertTrue(result.configured());
        assertEquals(Boolean.FALSE,result.notifications());
        assertEquals("모의회사",result.employer());
        assertEquals("SALARY",result.salaryAccountRef());
        assertEquals("LIVING",result.livingAccountRef());
        assertEquals(25,result.payday());
        assertEquals(PaydayShiftRule.PREVIOUS_BUSINESS_DAY,result.paydayShiftRule());
        assertFalse(result.toString().contains("모의회사"));
        verifyNoInteractions(mydata,mutation);
    }

    @Test
    @DisplayName("기존 미저장 회사명과 알림 미확인은 추정하지 않는다")
    void legacy() {
        saved().setSalaryNotificationEnabled(null);
        var result = service.get(1L);
        assertTrue(result.configured());
        assertNull(result.employer());
        assertNull(result.notifications());
    }

    @Test
    @DisplayName("미설정 고객은 성공한 빈 설정으로 구분한다")
    void absent() {
        when(settings.findAllOwnedByUserId(1L)).thenReturn(List.of());
        var result = service.get(1L);
        assertFalse(result.configured());
        assertNull(result.notifications());
        verifyNoInteractions(bank,mydata,mutation);
    }

    @Test
    @DisplayName("미확인 계좌만 비우고 OFF를 보존하며 실제 조회 실패는 전파한다")
    void ownership() {
        saved();
        when(bank.findOwnedById(10L,1L)).thenReturn(Optional.empty());
        var partial = service.get(1L);
        assertTrue(partial.configured());
        assertNull(partial.salaryAccountRef());
        assertEquals("LIVING", partial.livingAccountRef());
        assertEquals(Boolean.FALSE, partial.notifications());
        assertEquals(25, partial.payday());
        when(settings.findAllOwnedByUserId(1L)).thenThrow(new IllegalStateException("조회 실패"));
        assertThrows(IllegalStateException.class,() -> service.get(1L));
    }

    @Test
    @DisplayName("저장 행 중복은 신규 고객으로 취급하지 않는다")
    void duplicate() {
        var s=saved();
        when(settings.findAllOwnedByUserId(1L)).thenReturn(List.of(s,s));
        assertThrows(IllegalStateException.class,() -> service.get(1L));
    }
}
