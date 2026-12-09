package com.won.payday.global.security;

import static org.junit.jupiter.api.Assertions.*;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class JwtTokenServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-01T00:00:00Z");
    private static final String HASH = "$2a$12$" + "a".repeat(53);

    private String randomSecret() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }

    private JwtTokenService at(String secret, Instant time) {
        return new JwtTokenService(secret, Clock.fixed(time, ZoneOffset.UTC));
    }

    @Test
    @DisplayName("유효한 JWT만 내부 고객 ID로 인증하고 현재 해시가 달라지면 거절한다")
    void validAndCredentialChange() {
        String key = randomSecret();
        var service = at(key, NOW);
        String token = service.issue(1L, HASH);
        var claims = service.verify(token).orElseThrow();
        assertEquals(1L, claims.userId());
        assertTrue(service.matchesCurrentCredential(claims, HASH));
        assertFalse(service.matchesCurrentCredential(claims, "!MOCK_FIXTURE_LOGIN_DISABLED!"));
        assertFalse(service.matchesCurrentCredential(claims, "$2a$12$" + "b".repeat(53)));
        assertNotEquals(token, service.issue(1L, HASH));
        assertTrue(at(key, NOW.plusSeconds(3599)).verify(token).isPresent());
        assertTrue(at(key, NOW.plusSeconds(3600)).verify(token).isEmpty());
        assertTrue(at(key, NOW.plusSeconds(3601)).verify(token).isEmpty());
    }

    @Test
    @DisplayName("다중 WAS의 발급 시각 오차는 30초까지만 허용하고 만료 시각에는 유예를 주지 않는다")
    void toleratesOnlyIssuedAtClockSkew() {
        String key = randomSecret();
        // WAS A에서 발급하고 시계가 다른 WAS B에서 검증한다(동일 서명 키).
        String token = at(key, NOW).issue(1L, HASH);
        assertTrue(at(key, NOW.minusSeconds(1)).verify(token).isPresent());
        assertTrue(at(key, NOW.minusSeconds(30)).verify(token).isPresent());
        assertTrue(at(key, NOW.minusSeconds(31)).verify(token).isEmpty());
        assertTrue(at(key, NOW.plusSeconds(3599)).verify(token).isPresent());
        assertTrue(at(key, NOW.plusSeconds(3600)).verify(token).isEmpty());
        assertTrue(at(key, NOW.plusSeconds(3601)).verify(token).isEmpty());
    }

    @Test
    @DisplayName("서명 변조·다른 키·alg none·누락 서명·과다 길이 토큰은 거절한다")
    void rejectInvalid() {
        String key = randomSecret();
        var service = at(key, NOW);
        String token = service.issue(1L, HASH);
        String[] parts = token.split("\\.");
        String altered = (parts[2].charAt(0) == 'A' ? "B" : "A") + parts[2].substring(1);
        assertTrue(service.verify(parts[0] + "." + parts[1] + "." + altered).isEmpty());
        assertTrue(service.verify(parts[0] + "." + parts[1] + ".").isEmpty());
        assertTrue(service.verify("eyJhbGciOiJub25lIn0." + parts[1] + ".").isEmpty());
        assertTrue(at(randomSecret(), NOW).verify(token).isEmpty());
        assertTrue(service.verify("x".repeat(4097)).isEmpty());
    }

    @Test
    @DisplayName("비어 있거나 짧은 JWT 시크릿은 기본 키로 대체하지 않는다")
    void missingSecret() {
        var service = at("", NOW);
        assertFalse(service.configured());
        assertEquals(ErrorCode.TEMPORARILY_UNAVAILABLE,
                assertThrows(BusinessException.class, () -> service.issue(1L, HASH)).getErrorCode());
        assertTrue(service.verify("a.b.c").isEmpty());
    }

    @Test
    void judgeJwtNeverOutlivesRecoveryCredential() {
        String key = randomSecret();
        var event = java.util.UUID.randomUUID();
        String token = at(key, NOW).issueDemo(1L, HASH, event, NOW.plusSeconds(90));
        assertEquals(event, at(key, NOW.plusSeconds(89)).verify(token).orElseThrow().demoInviteId());
        assertTrue(at(key, NOW.plusSeconds(90)).verify(token).isEmpty());
        assertThrows(BusinessException.class, () -> at(key, NOW).issueDemo(1L, HASH, event, NOW));
        String ordinaryDemo = at(key, NOW).issueDemo(1L, HASH, event);
        assertTrue(at(key, NOW.plusSeconds(3599)).verify(ordinaryDemo).isPresent());
    }

    @Test
    void demoClaimIsSignedAndOrdinaryClaimContractRemains() {
        var service = at(randomSecret(), NOW);
        assertNull(service.verify(service.issue(1L, HASH)).orElseThrow().demoInviteId());
        var invite = java.util.UUID.randomUUID();
        var claims = service.verify(service.issueDemo(1L, HASH, invite)).orElseThrow();
        assertEquals(invite, claims.demoInviteId());
        assertTrue(service.matchesCurrentCredential(claims, HASH));
    }
}
