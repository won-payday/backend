package com.won.payday.execution.controller;

import com.won.payday.dashboard.dto.DashboardDtos.Receipt;
import com.won.payday.execution.dto.ExecutionRequest;
import com.won.payday.execution.service.MockExecutionService;
import com.won.payday.global.response.ApiResponse;
import com.won.payday.global.security.CustomerPrincipal;
import com.won.payday.global.validation.IdempotencyKey;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
@SecurityRequirement(name="bearerAuth")
public class MockExecutionController {
    private final MockExecutionService service;
    @PostMapping("/plans/{planId}/items/{itemId}/executions")
    @Operation(summary="승인된 금융 항목 모의 실행 접수")
    public ResponseEntity<ApiResponse<Receipt>> execute(@AuthenticationPrincipal CustomerPrincipal customer,
            @PathVariable("planId") String planId,@PathVariable("itemId") String itemId,
            @RequestHeader(IdempotencyKey.HEADER) String key,@RequestBody Map<String,Object> body) {
        var accepted=service.execute(customer.userId(),planId,itemId,key,ExecutionRequest.fromJson(body));
        return ResponseEntity.status(accepted.replayed()?200:202).body(ApiResponse.ok(accepted.receipt()));
    }
    @GetMapping("/executions/{executionId}")
    @Operation(summary="기존 모의 실행 결과 조회")
    public ApiResponse<Receipt> result(@AuthenticationPrincipal CustomerPrincipal customer,@PathVariable("executionId") String id) {
        return ApiResponse.ok(service.result(customer.userId(),id));
    }
}
