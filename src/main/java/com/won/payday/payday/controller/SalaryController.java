package com.won.payday.payday.controller;

import com.won.payday.global.response.ApiResponse;
import com.won.payday.global.security.CustomerPrincipal;
import com.won.payday.payday.dto.SalaryDtos.Event;
import com.won.payday.payday.dto.SalaryDtos.Matched;
import com.won.payday.payday.dto.SalaryDtos.Salary;
import com.won.payday.payday.service.PayrollEvents;
import com.won.payday.payday.service.SalaryLookup;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class SalaryController {
    private final SalaryLookup salaries;
    private final PayrollEvents events;

    @Operation(summary = "모의 급여 입금 이벤트 수신")
    @SecurityRequirement(name = "mockInstitutionAuth")
    @PostMapping("/internal/payroll-events")
    public ApiResponse<Matched> receive(@Valid @RequestBody Event event) {
        return ApiResponse.ok(events.receive(event));
    }

    @Operation(summary = "급여 입금액 및 배분 가능액 조회")
    @SecurityRequirement(name = "bearerAuth")
    @GetMapping("/salaries/{salaryId}")
    public ApiResponse<Salary> get(
        @AuthenticationPrincipal CustomerPrincipal customer, @PathVariable String salaryId,
        @RequestParam(defaultValue = "false") boolean includeRecommendation) {
        return ApiResponse.ok(includeRecommendation ? salaries.get(customer.userId(), salaryId, true)
                : salaries.get(customer.userId(), salaryId));
    }
}
