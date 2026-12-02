package com.won.payday.global.security;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

class PasswordVerifierTest {
    @Test
    @DisplayName("미등록·비활성·잘못된 cost 및 과다 길이도 더미 BCrypt 검증을 거친다")
    void sameCostPath() {
        var encoder = mock(BCryptPasswordEncoder.class);
        String dummy = "$2a$12$" + "d".repeat(53);
        String active = "$2a$12$" + "a".repeat(53);
        when(encoder.encode(any())).thenReturn(dummy);
        when(encoder.matches(any(), any())).thenReturn(true);
        var verifier = new PasswordVerifier(encoder);
        assertFalse(verifier.matches("raw", null));
        assertFalse(verifier.matches("raw", "!MOCK_FIXTURE_LOGIN_DISABLED!"));
        assertFalse(verifier.matches("raw", "$2a$10$" + "a".repeat(53)));
        assertFalse(verifier.matches("가".repeat(25), active));
        assertTrue(verifier.matches("raw", active));
        verify(encoder, times(3)).matches("raw", dummy);
        verify(encoder).matches("invalid-password-input", dummy);
        verify(encoder).matches("raw", active);
        assertFalse(PasswordVerifier.isActiveHash("$2a$14$" + "a".repeat(53)));
    }
}
