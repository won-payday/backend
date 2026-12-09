package com.won.payday.member.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.security.JwtTokenService;
import com.won.payday.global.security.PasswordVerifier;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

class StudentEntryServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-10T00:00:00Z");
    private final SignupCatalog catalog = mock(SignupCatalog.class);
    private final SignupAdmission admission = new SignupAdmission(true,100,5,System::nanoTime);

    private StudentEntryService at(Instant time, String key) {
        return new StudentEntryService(key,mock(JdbcTemplate.class),catalog,mock(SignupProvisioner.class),
                admission,mock(PasswordVerifier.class),mock(JwtTokenService.class),Clock.fixed(time,ZoneOffset.UTC),
                mock(PlatformTransactionManager.class));
    }

    @Test void recoveryIsIndependentAndDoesNotExtendTheOriginalWindow() {
        String key = "s".repeat(32);
        var one = at(NOW,key).prepare(null);
        var two = at(NOW,key).prepare(null);
        assertEquals(14400,one.maxAge());
        assertNotEquals(one.cookie(),two.cookie());
        var recovery = at(NOW.plusSeconds(3600),key).prepare(one.cookie());
        assertEquals(one.cookie(),recovery.cookie());
        assertEquals(10800,recovery.maxAge());
        assertNotEquals(one.cookie(),at(NOW.plusSeconds(14400),key).prepare(one.cookie()).cookie());
        assertNotEquals(one.cookie(),at(NOW,"x".repeat(32)).prepare(one.cookie()).cookie());
    }

    @Test void rejectsMissingAndTamperedCredentialsBeforeDatabaseWork() {
        var service = at(NOW,"s".repeat(32));
        var cookie = service.prepare(null).cookie();
        assertThrows(BusinessException.class, () -> service.enter(null));
        assertThrows(BusinessException.class, () -> service.enter(cookie.substring(0,cookie.length()-1) + "!"));
        assertThrows(BusinessException.class, () -> at(NOW,"short").prepare(null));
        verify(catalog,atLeastOnce()).requireStudentPrepared();
    }
}
