package com.won.payday.global.security;

/** 검증된 JWT와 현재 계정 상태에서 얻은 내부 고객 ID만 보관한다. */
public record CustomerPrincipal(long userId, boolean demoInvite, boolean student) {
    public CustomerPrincipal(long userId) { this(userId, false, false); }
    public CustomerPrincipal(long userId, boolean demoInvite) { this(userId, demoInvite, false); }
    public CustomerPrincipal {
        if (userId <= 0) throw new IllegalArgumentException("유효하지 않은 고객 식별자");
    }
}
