package com.won.payday.payday.controller;

import com.won.payday.global.response.ApiResponse;
import com.won.payday.global.security.CustomerPrincipal;
import com.won.payday.payday.dto.PayrollDtos.Settings;
import com.won.payday.payday.dto.PayrollDtos.SettingsInput;
import com.won.payday.payday.service.PayrollSettings;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/settings")
@SecurityRequirement(name = "bearerAuth")
@RequiredArgsConstructor
public class PayrollSettingsController {
    private final PayrollSettings payrollSettingsService;

    @PutMapping("/payroll")
    public ApiResponse<Settings> save(
        @AuthenticationPrincipal CustomerPrincipal customer, @Valid @RequestBody SettingsInput input) {
        return ApiResponse.ok(payrollSettingsService.save(customer.userId(), input));
    }
}
