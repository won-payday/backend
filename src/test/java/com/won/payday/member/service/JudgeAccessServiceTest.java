package com.won.payday.member.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import com.won.payday.global.security.JwtTokenService;
import com.won.payday.global.security.PasswordVerifier;

class JudgeAccessServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-10T00:00:00Z");
    private final MockEnvironment env = new MockEnvironment()
            .withProperty("app.judge.enabled", "true")
            .withProperty("app.judge.access-controls-approved", "true")
            .withProperty("app.judge.event", UUID.randomUUID().toString())
            .withProperty("app.judge.origin", "https://example.test")
            .withProperty("app.judge.key", Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[32]))
            .withProperty("app.judge.max-accounts", "10");

    private JudgeAccessService at(Instant time) {
        return new JudgeAccessService(env, mock(JdbcTemplate.class), mock(SignupCatalog.class),
                mock(SignupProvisioner.class), mock(SignupAdmission.class), mock(PasswordVerifier.class),
                mock(JwtTokenService.class), Clock.fixed(time, ZoneOffset.UTC), mock(PlatformTransactionManager.class));
    }

    @Test
    void devicesHaveIndependentFourHourRecoveryWindowsWithoutGlobalDates() {
        var first = at(NOW).prepare(null);
        var second = at(NOW.plusSeconds(18000)).prepare(null);
        assertEquals(14400, first.maxAge());
        assertEquals(14400, second.maxAge());
        assertNotEquals(first.cookie(), second.cookie());
        var recovery = at(NOW.plusSeconds(3600)).prepare(first.cookie());
        assertEquals(first.cookie(), recovery.cookie());
        assertEquals(10800, recovery.maxAge());
        assertNotEquals(first.cookie(), at(NOW.plusSeconds(14400)).prepare(first.cookie()).cookie());
    }

    @Test
    void operatorCanStillDisableAccess() {
        env.setProperty("app.judge.enabled", "false");
        assertThrows(com.won.payday.global.exception.BusinessException.class, () -> at(NOW).prepare(null));
    }
}
