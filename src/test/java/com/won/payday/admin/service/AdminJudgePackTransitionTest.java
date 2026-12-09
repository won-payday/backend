package com.won.payday.admin.service;

import com.won.payday.admin.dto.AdminDtos.PreviewInput;
import com.won.payday.admin.dto.AdminDtos.Scope;
import com.won.payday.member.service.JudgeAccessService;
import com.won.payday.notification.service.PushService;
import com.won.payday.payday.service.DemoPayrollDepositService;
import com.won.payday.payday.service.PendingPayrollSource;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AdminJudgePackTransitionTest {
    @Test
    void existingFixedJudgeUsesOnlyLegacySourceUntilPackIsRegistered() {
        var day=LocalDate.parse("2026-12-10");
        var now=OffsetDateTime.parse("2026-12-10T07:00:00+09:00");
        long owner=42L;
        String login="J9ABCDEF12",ref="demo-payroll-P02-2026-12-10";
        var access=mock(AdminAccess.class);
        var jdbc=mock(JdbcTemplate.class);
        var deposits=mock(DemoPayrollDepositService.class);
        var judges=mock(JudgeAccessService.class);
        when(access.approved()).thenReturn(Map.of(owner,new AdminAccess.Approved(owner,login,"JUDGE","P02")));
        when(access.now()).thenReturn(now.toEpochSecond());
        when(access.expiresAt()).thenReturn(now.plusHours(1).toEpochSecond());
        when(access.seal(any(byte[].class))).thenReturn("test-only-ticket");
        when(jdbc.queryForObject(eq("SELECT clock_timestamp()"),org.mockito.ArgumentMatchers.<RowMapper<OffsetDateTime>>any())).thenReturn(now);
        when(jdbc.queryForObject(anyString(),eq(Boolean.class),eq(owner),eq(login),eq("P02-B001"))).thenReturn(true);
        when(deposits.adminPreviewLegacyJudge(day,ref,owner,login))
                .thenReturn(new DemoPayrollDepositService.Deposit(ref,now,2_800_000L,"READY"));
        var service=new AdminPayrollService(access,jdbc,new PendingPayrollSource(),deposits,mock(PushService.class),false,judges);
        var request=new PreviewInput(Scope.SELECTED,List.of("user_42"));

        // 기존 main의 고정 J9/비-SG 원천을 그대로 사용한다. 새 SG 원천으로 바꿔치기하지 않는다.
        when(judges.payrollPackConfigured()).thenReturn(false);
        var legacy=service.preview(request);
        assertEquals(1,legacy.eligibleCount());
        assertEquals("READY",legacy.candidates().getFirst().status());
        verify(deposits).adminPreviewLegacyJudge(day,ref,owner,login);
        verify(deposits,never()).adminPreview(any(),anyString(),anyLong(),anyString());

        // pack이 불완전하거나 기간이 맞지 않는 경우 고정 매핑으로 우회할 수 없다.
        when(judges.payrollPackConfigured()).thenReturn(true);
        var blocked=service.preview(request);
        assertEquals(0,blocked.eligibleCount());
        assertEquals("NOT_APPROVED",blocked.candidates().getFirst().status());
        assertNull(blocked.ticket());
        verifyNoMoreInteractions(deposits);
    }
}
