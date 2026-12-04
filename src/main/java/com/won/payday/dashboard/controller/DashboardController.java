package com.won.payday.dashboard.controller;

import com.won.payday.dashboard.dto.DashboardDtos.Calendar;
import com.won.payday.dashboard.dto.DashboardDtos.History;
import com.won.payday.dashboard.dto.DashboardDtos.Home;
import com.won.payday.dashboard.service.DashboardReadService;
import com.won.payday.global.response.ApiResponse;
import com.won.payday.global.security.CustomerPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
public class DashboardController {
    private final DashboardReadService dashboard;

    @Operation(summary = "최초 대시보드 및 확인된 미적용 급여 조회")
    @GetMapping("/dashboard")
    public ApiResponse<Home> dashboard(@AuthenticationPrincipal CustomerPrincipal customer) {
        return ApiResponse.ok(dashboard.home(customer.userId()));
    }

    @Operation(summary = "월간 금융 원천 캘린더 조회")
    @GetMapping("/calendar")
    public ApiResponse<Calendar> calendar(@AuthenticationPrincipal CustomerPrincipal customer,
                                          @RequestParam(required = false) String month) {
        return ApiResponse.ok(dashboard.calendar(customer.userId(), month));
    }

    @Operation(summary = "최종 적용 월급 배분 이력 조회")
    @GetMapping("/plans")
    public ApiResponse<History> history(@AuthenticationPrincipal CustomerPrincipal customer,
                                        @RequestParam(required = false) String cursor,
                                        @RequestParam(defaultValue = "20") int limit) {
        return ApiResponse.ok(dashboard.history(customer.userId(), cursor, limit));
    }
}
