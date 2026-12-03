package com.won.payday.global.validation;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;

public final class IdempotencyKey {
    public static final String HEADER = "Idempotency-Key";
    private static final int MAX_LENGTH = 128;

    private IdempotencyKey() {}

    public static void requireValid(String key) {
        if (key == null || key.isBlank() || key.length() > MAX_LENGTH) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
    }
}
