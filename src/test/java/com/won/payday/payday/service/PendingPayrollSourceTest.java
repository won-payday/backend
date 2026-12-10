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
    @Test @DisplayName("운영자 신규 고객은 고유 급여 참조를 사용하고 고정 기관 API 및 다른 고객의 참조를 거절한다")
    void namespacedJudgeSource() {
        var source=new PendingPayrollSource();
        var a=source.forAdminOwner(DAY,100,"D194ABCDE1").getFirst();
        var b=source.forAdminOwner(DAY,101,"D194ABCDE2").getFirst();
        assertEquals("SG100-P02-B001",a.accountRef());
        assertEquals("SG100-demo-payroll-P02-2026-12-07",a.depositRef());
        assertEquals("SG100-P02-SAL-20261125",a.withheldRef());
        assertEquals(2800000L,a.amountKrw());
        assertEquals(4700000L,a.beforeBalanceKrw());
        assertEquals(21,a.beforeSourceCount());
        assertTrue(a.priorSalaryRefs().stream().allMatch(x->x.startsWith("SG100-")));
        assertNotEquals(a.depositRef(),b.depositRef());
        assertEquals(a,source.resolveAdmin(DAY,a.depositRef(),100,"D194ABCDE1"));
        assertThrows(BusinessException.class,()->source.resolveAdmin(DAY,b.depositRef(),100,"D194ABCDE1"));
        assertThrows(BusinessException.class,()->source.resolve(DAY,a.depositRef()));
        assertThrows(BusinessException.class,()->source.resolveAdmin(DAY,a.depositRef(),100,"PAYDAY02"));
        assertTrue(source.forAdminOwner(DAY.plusDays(4),100,"D194ABCDE1").isEmpty());
    }

    @Test @DisplayName("학생 전용 P01 지급 원천은 일반 기관 및 다른 고객 참조에서 접근 불가")
    void studentPreCreditSource() {
        var source=new PendingPayrollSource();
        var a=source.forAdminOwner(DAY,100,"STUCLASS1").getFirst();
        var b=source.forAdminOwner(DAY,101,"STUCLASS2").getFirst();
        assertEquals("P01",a.persona());
        assertEquals("SG100-P01-B001",a.accountRef());
        assertEquals(250000L,a.beforeBalanceKrw());
        assertEquals(3200000L,a.amountKrw());
        assertEquals(3450000L,a.afterBalanceKrw());
        assertEquals(36,a.beforeSourceCount());
        assertEquals(3,a.priorSalaryRefs().size());
        assertNotEquals(a.depositRef(),b.depositRef());
        assertThrows(BusinessException.class,()->source.resolveAdmin(DAY,b.depositRef(),100,"STUCLASS1"));
        assertThrows(BusinessException.class,()->source.resolve(DAY,a.depositRef()));
        assertThrows(BusinessException.class,()->source.resolve(DAY,source.student(DAY).depositRef()));
        assertEquals("P02",source.resolve(DAY,null).persona());
    }
    @Test @DisplayName("공통 QR P01~P04 입금 원천은 소유자별로 분리하며 기관 API에서는 조회하지 못한다")
    void commonJudgePreCreditSources() {
        var source=new PendingPayrollSource();
        var date=LocalDate.parse("2026-12-10");
        var plans=source.forAdminOwner(date,100,"J9ABCDEF12");
        assertEquals(List.of("P01","P02","P03","P04"),plans.stream().map(PendingPayrollSource.Pending::persona).toList());
        assertEquals(List.of(3_200_000L,2_800_000L,2_600_000L,2_600_000L),plans.stream().map(PendingPayrollSource.Pending::amountKrw).toList());
        assertEquals(List.of(250_000L,4_700_000L,300_000L,3_700_000L),plans.stream().map(PendingPayrollSource.Pending::beforeBalanceKrw).toList());
        assertEquals(List.of(36,21,18,21),plans.stream().map(PendingPayrollSource.Pending::beforeSourceCount).toList());
        for(var plan:plans){
            assertEquals(plan,source.resolveAdmin(date,plan.depositRef(),100,"J9ABCDEF12"));
            assertThrows(BusinessException.class,()->source.resolveAdmin(date,plan.depositRef(),101,"J9ABCDEF13"));
            assertThrows(BusinessException.class,()->source.resolve(date,plan.depositRef()));
        }
        assertTrue(source.forAdminOwner(date.plusDays(1),100,"J9ABCDEF12").isEmpty());
        assertThrows(BusinessException.class,()->source.resolve(date,source.judge(date,"P03").depositRef()));
        assertThrows(BusinessException.class,()->source.resolve(date,source.judge(date,"P04").depositRef()));
        assertThrows(BusinessException.class,()->source.judge(date,"P05"));
        assertEquals(List.of("P01"),source.forAdminOwner(date,100,"STUCLASS1").stream().map(PendingPayrollSource.Pending::persona).toList());
    }
    @Test @DisplayName("수동 모의 선택은 같은 소유자의 승인 후보만 조회하고 일반 기관/고정 계정 우회를 차단한다")
    void manualMockSources() {
        var source=new PendingPayrollSource();
        var date=LocalDate.parse("2026-12-10");
        var plans=source.forManualMockOwner(date,100,"MOCK100");
        assertEquals(List.of("P01","P02","P03","P04"),plans.stream().map(PendingPayrollSource.Pending::persona).toList());
        for(var plan:plans){
            assertTrue(plan.accountRef().startsWith("SG100-"));
            assertEquals(plan,source.resolveManualMock(date,plan.depositRef(),100,"MOCK100"));
            assertThrows(BusinessException.class,()->source.resolveManualMock(date,plan.depositRef(),101,"MOCK101"));
            assertThrows(BusinessException.class,()->source.resolveAdmin(date,plan.depositRef(),100,"MOCK100"));
            assertThrows(BusinessException.class,()->source.resolve(date,plan.depositRef()));
        }
        assertTrue(source.forManualMockOwner(date.plusDays(1),100,"MOCK100").isEmpty());
        assertTrue(source.forManualMockOwner(date,100,"D194ABCDE1").isEmpty());
        assertEquals(source.forDay(date),source.forManualMockOwner(date,100,"PAYDAY02"));
        assertEquals(List.of("P01"),source.forManualMockOwner(date,100,"STUCLASS1").stream().map(PendingPayrollSource.Pending::persona).toList());
    }

    @Test @DisplayName("pack 없는 기존 고정 J9는 기존 비-SG 원천만 보존하고 신규 원천으로 우회하지 못한다")
    void legacyJudgeSourceIsStrictlySeparate() {
        var source=new PendingPayrollSource();
        var date=LocalDate.parse("2026-12-10");
        var original=source.resolve(date,null);
        assertEquals(source.forDay(date),source.forLegacyJudge(date,100,"J9ABCDEF12"));
        assertEquals(original,source.resolveLegacyJudge(date,original.depositRef(),100,"J9ABCDEF12"));
        assertThrows(BusinessException.class,()->source.resolveAdmin(date,original.depositRef(),100,"J9ABCDEF12"));
        for(var plan:source.forAdminOwner(date,100,"J9ABCDEF12"))
            assertThrows(BusinessException.class,()->source.resolveLegacyJudge(date,plan.depositRef(),100,"J9ABCDEF12"));
        assertThrows(BusinessException.class,()->source.resolveLegacyJudge(date,source.judge(date,"P03").depositRef(),100,"J9ABCDEF12"));
        assertThrows(BusinessException.class,()->source.forLegacyJudge(date,100,"STUCLASS1"));
    }

    @Test @DisplayName("12/10 QR 입금 전 원천만 03시, 일반 및 고정 P02 원천은 06시 유지")
    void earlyQrScope() {
        var source=new PendingPayrollSource();
        var day=LocalDate.parse("2026-12-10");
        var early=OffsetDateTime.parse("2026-12-10T03:00:00+09:00");
        var legacy=early.plusHours(3);
        assertEquals(early,source.student(day).sourceAsOf());
        for(String persona:List.of("P01","P02","P03","P04"))
            assertEquals(early,source.judge(day,persona).sourceAsOf());
        assertEquals(early,source.forAdminOwner(day,100,"STUCLASS1").getFirst().sourceAsOf());
        assertTrue(source.forAdminOwner(day,100,"J9ABCDEF12").stream().allMatch(p->p.sourceAsOf().isEqual(early)));
        // Jackson can normalize manifest offsets to UTC. Compare the instant, not
        // OffsetDateTime's offset-sensitive equality. The expected KST times stay unchanged.
        assertEquals(legacy.toInstant(),source.resolve(day,null).sourceAsOf().toInstant());
        assertEquals(legacy.toInstant(),source.forAdminOwner(day,100,"D194ABCDE1").getFirst().sourceAsOf().toInstant());
        assertEquals(OffsetDateTime.parse("2026-12-09T06:00:00+09:00").toInstant(),
                source.student(day.minusDays(1)).sourceAsOf().toInstant());
        assertEquals(250000L,source.student(day).beforeBalanceKrw());
        assertEquals(3200000L,source.student(day).amountKrw());
    }
}
