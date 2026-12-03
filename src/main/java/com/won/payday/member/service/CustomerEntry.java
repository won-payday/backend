package com.won.payday.member.service;

import com.won.payday.member.dto.EntryData;

public interface CustomerEntry {
    EntryData getEntry(long userId);
}
