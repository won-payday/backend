package com.won.payday.global.domain;

public final class WonAmount {
    public static final long MAX_KRW = 9_007_199_254_740_991L;

    private WonAmount() {}

    public static boolean isValid(Long amount) {
        return amount != null && amount >= 0 && amount <= MAX_KRW;
    }
}
