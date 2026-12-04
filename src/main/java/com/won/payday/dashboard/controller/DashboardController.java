package com.won.payday.dashboard.controller;

import com.won.payday.dashboard.dto.DashboardDtos.Calendar;
import com.won.payday.dashboard.dto.DashboardDtos.Detail;
import com.won.payday.dashboard.dto.DashboardDtos.History;
import com.won.payday.dashboard.dto.DashboardDtos.Home;
import com.won.payday.dashboard.service.DashboardReadService;
import com.won.payday.dashboard.service.AppliedPlanReadService;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.global.response.ApiResponse;
import com.won.payday.global.security.CustomerPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
public class DashboardController {
    private final DashboardReadService dashboard;
    private final AppliedPlanReadService appliedPlans;

    @Operation(summary = "최초 대시보드 및 확인된 미적용 급여 조회")
    @GetMapping("/dashboard")
    public ApiResponse<Home> dashboard(@AuthenticationPrincipal CustomerPrincipal customer) {
        return ApiResponse.ok(dashboard.home(customer.userId()));
    }

    @Operation(summary = "월간 금융 원천 캘린더 조회")
    @GetMapping("/calendar")
    public ApiResponse<Calendar> calendar(@AuthenticationPrincipal CustomerPrincipal customer,
                                          @RequestParam("month") String month) {
        return ApiResponse.ok(dashboard.calendar(customer.userId(), month));
    }

    // 필수 query parameter로 선언하되 기존 누락 오류 계약(INVALID_MONTH)을 보존한다.
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ApiResponse<Void>> missingParameter(MissingServletRequestParameterException e) {
        var error = "month".equals(e.getParameterName()) ? ErrorCode.INVALID_MONTH : ErrorCode.INVALID_INPUT;
        return ResponseEntity.status(error.getStatus()).body(ApiResponse.fail(error));
    }

    @Operation(summary = "급여별 최종 적용 계획 상세 및 기존 실행 증빙 조회")
    @GetMapping("/plans/{planId}")
    public ApiResponse<Detail> detail(@AuthenticationPrincipal CustomerPrincipal customer,
                                      @PathVariable("planId") String planId) {
        return ApiResponse.ok(appliedPlans.detail(customer.userId(), planId));
    }

    @Operation(summary = "최종 적용 월급 배분 이력 조회")
    @GetMapping("/plans")
    public ApiResponse<History> history(@AuthenticationPrincipal CustomerPrincipal customer,
                                        @RequestParam(required = false) String cursor,
                                        @RequestParam(defaultValue = "20") int limit) {
        return ApiResponse.ok(dashboard.history(customer.userId(), cursor, limit));
    }
}
