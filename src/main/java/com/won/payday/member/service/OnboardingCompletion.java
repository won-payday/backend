package com.won.payday.member.service;

import com.won.payday.member.dto.EntryData;

public interface OnboardingCompletion {
    EntryData complete(long owner, String key);
}
