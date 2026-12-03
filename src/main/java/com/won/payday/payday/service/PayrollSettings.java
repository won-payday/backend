package com.won.payday.payday.service;

import com.won.payday.payday.dto.PayrollDtos.Settings;
import com.won.payday.payday.dto.PayrollDtos.SettingsInput;

public interface PayrollSettings {
    Settings save(long owner, SettingsInput input);
}
