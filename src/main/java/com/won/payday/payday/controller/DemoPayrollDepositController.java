package com.won.payday.payday.controller;

import com.won.payday.global.response.ApiResponse;
import com.won.payday.payday.service.DemoPayrollDepositService;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 공개 고객 API가 아닌 별도 승인된 합성 시연 운영 경로. */
@Hidden
@RestController
@RequestMapping("/api/v1/internal")
@RequiredArgsConstructor
public class DemoPayrollDepositController {
    private final DemoPayrollDepositService deposits;

    public record Request(@NotNull LocalDate demoDate,
                          @Pattern(regexp = "[A-Za-z0-9_-]{1,128}") String depositRef) {}

    @PostMapping("/demo-payroll-deposits")
    public ApiResponse<DemoPayrollDepositService.Deposit> deposit(@Valid @RequestBody Request request) {
        return ApiResponse.ok(deposits.deposit(request.demoDate(),request.depositRef()));
    }
}
