package com.won.payday.payday.service;

import com.won.payday.global.exception.BusinessException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PendingPayrollSourceTest {
    private static final LocalDate DAY=LocalDate.parse("2026-12-07");

    @Test
    @DisplayName("승인 원천에서 날짜 기본값과 다른 고객의 입금 참조를 구분한다")
    void selectsOnlyApprovedManifest() {
        var source=new PendingPayrollSource();
        var a=source.resolve(DAY,null);
        var b=source.resolve(DAY,"demo-payroll-P03-2026-12-07");
        assertEquals("P02-B001",a.accountRef());
        assertEquals(2800000L,a.amountKrw());
        assertEquals(7500000L,a.afterBalanceKrw());
        assertEquals("P03-B001",b.accountRef());
        assertEquals(2600000L,b.amountKrw());
        assertEquals(2900000L,b.afterBalanceKrw());
        assertThrows(BusinessException.class,()->source.resolve(DAY,"not-approved"));
        assertThrows(BusinessException.class,()->source.resolve(DAY.plusDays(1),b.depositRef()));
        assertThrows(BusinessException.class,()->source.resolve(DAY.minusDays(1),null));
    }

    @Test
    @DisplayName("새 합성 원천도 동일한 산술을 사용하고 잘못된 금액 및 중복은 차단한다")
    void validatesGenericInput() {
        var x=new PendingPayrollSource.Pending("event-x",DAY,true,"example","account-x","모의 회사",
                CompanyMatchToken.of("모의 회사"),"old-x","example:MOCK_AGGREGATED",
                OffsetDateTime.parse("2026-12-07T06:00:00+09:00"),450000L,123000L,120000L,12,List.of("older-x"));
        assertEquals(573000L,x.afterBalanceKrw());assertEquals(570000L,x.afterWithdrawableKrw());
        assertThrows(IllegalArgumentException.class,()->PendingPayrollSource.validate(new PendingPayrollSource.Manifest(1,List.of(x,x))));
        assertThrows(IllegalArgumentException.class,()->new PendingPayrollSource.Pending("event-x",DAY,true,"example","account-x",
                "모의 회사","bad-token","old-x","example:MOCK_AGGREGATED",
                OffsetDateTime.parse("2026-12-07T06:00:00+09:00"),-1L,123000L,120000L,12,List.of("older-x")));
        assertThrows(ArithmeticException.class,()->new PendingPayrollSource.Pending("event-x",DAY,true,"example","account-x",
                "모의 회사",CompanyMatchToken.of("모의 회사"),"old-x","example:MOCK_AGGREGATED",
                OffsetDateTime.parse("2026-12-07T06:00:00+09:00"),Long.MAX_VALUE,123000L,120000L,12,List.of("older-x")));
    }
}
