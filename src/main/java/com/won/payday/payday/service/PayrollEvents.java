package com.won.payday.payday.service;

import com.won.payday.payday.dto.SalaryDtos.Event;
import com.won.payday.payday.dto.SalaryDtos.Matched;

public interface PayrollEvents {
    Matched receive(Event event);
}
