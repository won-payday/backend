package com.won.payday.member.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;
import static org.junit.jupiter.api.Assertions.*;

class SignupAdmissionTest {
    @Test
    @DisplayName("접근·비용 제한 승인과 유효한 운영 한도가 없으면 가입을 차단한다")
    void failClosed() {
        for (var limit : java.util.List.of(new SignupAdmission(false, 5, 1, () -> 0),
                new SignupAdmission(true, 0, 1, () -> 0), new SignupAdmission(true, 5, 0, () -> 0))) {
            assertEquals(ErrorCode.TEMPORARILY_UNAVAILABLE,
                    assertThrows(BusinessException.class, limit::acquire).getErrorCode());
        }
    }

    @Test
    @DisplayName("동시 제한과 1분 이동창 제한은 별개이며 허용된 요청은 시도 횟수를 소진한다")
    void limitsAttemptsAndConcurrency() {
        AtomicLong ticker = new AtomicLong(0);
        var limiter = new SignupAdmission(true, 2, 1, ticker::get);
        var first = limiter.acquire();
        assertEquals(ErrorCode.SIGNUP_RATE_LIMIT,
                assertThrows(BusinessException.class, limiter::acquire).getErrorCode());
        first.close();
        first.close();
        try (var second = limiter.acquire()) {
            assertNotNull(second);
        }
        ticker.set(Duration.ofMinutes(1).minusNanos(1).toNanos());
        assertEquals(ErrorCode.SIGNUP_RATE_LIMIT,
                assertThrows(BusinessException.class, limiter::acquire).getErrorCode());
        ticker.incrementAndGet();
        try (var recovered = limiter.acquire()) {
            assertNotNull(recovered);
        }
    }
}
