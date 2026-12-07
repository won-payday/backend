package com.won.payday.payday.service;

import com.won.payday.payday.dto.PayrollDtos.Settings;
import com.won.payday.payday.dto.PayrollDtos.SettingsInput;

public interface PayrollSettings {
    com.won.payday.payday.dto.PayrollDtos.SavedSettings get(long owner);
    Settings save(long owner, SettingsInput input);
}
