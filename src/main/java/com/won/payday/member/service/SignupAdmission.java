package com.won.payday.member.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.function.LongSupplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** WAS별 1분 이동창 및 동시 가입 제한. IP/프록시 헤더를 신뢰하지 않는다. */
@Component
public class SignupAdmission {
    private static final long WINDOW = Duration.ofMinutes(1).toNanos();
    private final boolean approved;
    private final int maxAttempts;
    private final int maxInFlight;
    private final LongSupplier ticker;
    private final ArrayDeque<Long> attempts = new ArrayDeque<>();
    private int inFlight;
    private final ArrayDeque<Long> availabilityAttempts = new ArrayDeque<>();
    private int availabilityInFlight;

    @Autowired
    public SignupAdmission(@Value("${app.signup.access-controls-approved:false}") boolean approved,
            @Value("${app.signup.max-attempts-per-minute:0}") int maxAttempts,
            @Value("${app.signup.max-in-flight:0}") int maxInFlight) {
        this(approved, maxAttempts, maxInFlight, System::nanoTime);
    }

    SignupAdmission(boolean approved, int maxAttempts, int maxInFlight, LongSupplier ticker) {
        this.approved = approved;
        this.maxAttempts = maxAttempts;
        this.maxInFlight = maxInFlight;
        this.ticker = ticker;
    }

    synchronized Permit acquire() {
        return acquire(false);
    }

    synchronized Permit acquireAvailability() {
        return acquire(true);
    }

    private Permit acquire(boolean availability) {
        if (!approved || maxAttempts < 1 || maxAttempts > 1000 || maxInFlight < 1 || maxInFlight > 64) {
            throw new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
        }
        var window = availability ? availabilityAttempts : attempts;
        long now = ticker.getAsLong();
        while (!window.isEmpty() && now - window.peekFirst() >= WINDOW) window.removeFirst();
        if (window.size() >= maxAttempts || (availability ? availabilityInFlight : inFlight) >= maxInFlight) {
            throw new BusinessException(ErrorCode.SIGNUP_RATE_LIMIT);
        }
        window.addLast(now);
        if (availability) availabilityInFlight++; else inFlight++;
        return new Permit(availability);
    }

    final class Permit implements AutoCloseable {
        private boolean closed;
        private final boolean availability;
        private Permit(boolean availability) { this.availability = availability; }
        @Override public void close() {
            synchronized (SignupAdmission.this) {
                if (!closed) {
                    if (availability) availabilityInFlight--; else inFlight--;
                    closed = true;
                }
            }
        }
    }
}
