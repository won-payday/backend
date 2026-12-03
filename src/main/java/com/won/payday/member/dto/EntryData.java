package com.won.payday.member.dto;

public record EntryData(Next next, boolean completed) {
    // 인트로 화면은 프론트가 항상 먼저 보여주므로 서버 분기에서 제외한다(12/02 결정).
    public enum Next { CONNECT, SETTINGS, DASHBOARD }
}
