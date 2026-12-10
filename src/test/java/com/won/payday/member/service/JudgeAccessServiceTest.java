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
        var service=spy(new JudgeAccessService(env, mock(JdbcTemplate.class), mock(SignupCatalog.class),
                mock(SignupProvisioner.class), mock(SignupAdmission.class), mock(PasswordVerifier.class),
                mock(JwtTokenService.class), Clock.fixed(time, ZoneOffset.UTC), mock(PlatformTransactionManager.class)));
        doReturn(JudgePreCreditCatalog.unconfigured()).when(service).payrollCatalog();
        return service;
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
    void openRecoveryWindowDoesNotBecomeAnAdminEvent() {
        assertNull(at(NOW).adminWindow());
        assertEquals(14400,at(NOW).prepare(null).maxAge());
        env.setProperty("app.judge.starts-at",NOW.minusSeconds(3600).toString());
        assertNull(at(NOW).adminWindow());
        assertEquals(14400,at(NOW).prepare(null).maxAge());
        env.setProperty("app.judge.starts-at","1970-01-01T00:00:00Z");
        env.setProperty("app.judge.ends-at",NOW.plusSeconds(3600).toString());
        assertNull(at(NOW).adminWindow());
        assertEquals(14400,at(NOW).prepare(null).maxAge());
        env.setProperty("app.judge.starts-at",NOW.minusSeconds(3600).toString());
        env.setProperty("app.judge.ends-at","9999-12-31T23:59:59Z");
        assertNull(at(NOW).adminWindow());
    }

    @Test
    void boundedActiveEventCanExceedFourHoursWithoutExtendingDeviceCredentials() {
        Instant start=NOW.minusSeconds(3600),end=NOW.plusSeconds(18000);
        env.setProperty("app.judge.starts-at",start.toString());
        env.setProperty("app.judge.ends-at",end.toString());
        var active=at(NOW);
        var window=active.adminWindow();
        assertNotNull(window);
        assertEquals(start,window.startsAt().toInstant());
        assertEquals(end,window.endsAt().toInstant());
        assertEquals(10,window.maxAccounts());
        assertEquals(14400,active.prepare(null).maxAge());
        assertNull(at(start.minusSeconds(1)).adminWindow());
        assertNotNull(at(start).adminWindow());
        assertNull(at(end).adminWindow());
        env.setProperty("app.judge.access-controls-approved","false");
        assertNull(at(NOW).adminWindow());
        env.setProperty("app.judge.access-controls-approved","true");
        env.setProperty("app.judge.ends-at","invalid");
        assertNull(at(NOW).adminWindow());
    }

    @Test
    void operatorCanStillDisableAccess() {
        env.setProperty("app.judge.enabled", "false");
        assertThrows(com.won.payday.global.exception.BusinessException.class, () -> at(NOW).prepare(null));
        assertNull(at(NOW).adminWindow());
    }
    @Test
    void existingDistinctSlotsAndRepeatedP01AreCompatibleButMixedSlotsAreNot() {
        for(int i=0;i<50;i++)assertTrue(JudgePreCreditCatalog.compatibleExistingSlot(i,"P01"));
        assertTrue(JudgePreCreditCatalog.compatibleExistingSlot(1,"P02"));
        assertTrue(JudgePreCreditCatalog.compatibleExistingSlot(2,"P03"));
        assertTrue(JudgePreCreditCatalog.compatibleExistingSlot(3,"P04"));
        assertFalse(JudgePreCreditCatalog.compatibleExistingSlot(0,"P02"));
        assertFalse(JudgePreCreditCatalog.compatibleExistingSlot(4,"P02"));
        assertFalse(JudgePreCreditCatalog.compatibleExistingSlot(4,"P05"));
        assertFalse(JudgePreCreditCatalog.compatibleExistingSlot(4,null));
        assertFalse(JudgePreCreditCatalog.compatibleExistingSlot(-1,"P01"));
    }

    @Test
    void packagedJudgeReleaseIfPresentMustBeValidAndComplete() throws Exception {
        var manifest=new org.springframework.core.io.ClassPathResource("mock/signup/judge-precredit/manifest.json");
        var pack=JudgePreCreditCatalog.load();
        if(!manifest.exists()){
            assertFalse(pack.configured(),"partial release files must not be packaged without manifest");
            return;
        }
        try(var in=manifest.getInputStream()){
            var doc=tools.jackson.databind.json.JsonMapper.builder().build().readTree(in);
            var date=java.time.LocalDate.parse(doc.path("date").asText());
            assertTrue(pack.configured());
            assertEquals(java.util.List.of("P01","P02","P03","P04"),pack.personas(date));
        }
    }
}
