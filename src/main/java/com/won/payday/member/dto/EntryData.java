package com.won.payday.member.dto;

public record EntryData(Next next, boolean completed) {
    public enum Next { INTRO, CONNECT, SETTINGS, DASHBOARD }
}
