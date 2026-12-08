package com.won.payday.member.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.time.Clock;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import static org.junit.jupiter.api.Assertions.*;

@ExtendWith(OutputCaptureExtension.class)
class DemoInviteServiceConfigurationTest {
    @Test
    @org.junit.jupiter.api.DisplayName("초대 설정 오류는 고정 경고만 남기고 기존 인증 기동을 유지한다")
    void malformedConfigurationWarnsWithoutValues(CapturedOutput output) {
        var service = new DemoInviteService(null, null, Clock.systemUTC(), true, true,
                "synthetic-private-path", "synthetic-invalid-event", "synthetic-invalid-key",
                "synthetic-jwt-key", "https://demo.example.invalid", "invalid-time", "invalid-time",
                100, 50, 20, "1,2,3,4");
        assertEquals(ErrorCode.TEMPORARILY_UNAVAILABLE, assertThrows(BusinessException.class,
                () -> service.requireOrigin(List.of("https://demo.example.invalid"))).getErrorCode());
        String logs = output.getAll();
        assertTrue(logs.contains("DEMO_INVITE_CONFIG_INVALID_DISABLED"));
        assertFalse(logs.contains("synthetic-private-path"));
        assertFalse(logs.contains("synthetic-invalid-event"));
        assertFalse(logs.contains("synthetic-invalid-key"));
        assertFalse(logs.contains("synthetic-jwt-key"));
    }
}
