package com.won.payday.member.dto;

/** Entity나 해시를 그대로 반환하지 않는다. user.id는 문자열 식별자다. */
public record LoginData(String accessToken, String tokenType, long expiresIn, User user) {
    public record User(String id, String name) {}
    @Override public String toString() { return "LoginData[REDACTED]"; }
}
