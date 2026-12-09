package com.won.payday.payday.service;

import com.won.payday.payday.dto.SalaryDtos.Salary;

public interface SalaryLookup {
    Salary get(long owner, String salaryId);
    Salary get(long owner, String salaryId, boolean includeRecommendation);
}
