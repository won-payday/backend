package com.won.payday.execution.controller;

import com.won.payday.execution.dto.ApprovalDtos.*;
import com.won.payday.execution.service.ApprovalExecutionService;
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
@RequestMapping("/api/v1/plans")
@RequiredArgsConstructor
@SecurityRequirement(name="bearerAuth")
public class ApprovalExecutionController {
    private final ApprovalExecutionService service;

    @PostMapping("/{planId}/approvals")
    @Operation(summary="최종 적용 계획 고객 승인")
    public ResponseEntity<ApiResponse<Approval>> approve(@AuthenticationPrincipal CustomerPrincipal customer,
            @PathVariable("planId") String planId,@RequestHeader(IdempotencyKey.HEADER) String key,
            @RequestBody Map<String,Object> body) {
        var result=service.approve(customer.userId(),planId,key,Approve.fromJson(body));
        return ResponseEntity.status(result.replayed()?200:201).body(ApiResponse.ok(result.approval()));
    }

    @PostMapping("/{planId}/items/{itemId}/execution-check")
    @Operation(summary="모의 실행 전 최신 조건 확인 및 일회용 확인값 발급")
    public ApiResponse<ExecutionCheckData> check(@AuthenticationPrincipal CustomerPrincipal customer,
            @PathVariable("planId") String planId,@PathVariable("itemId") String itemId,
            @RequestBody Map<String,Object> body) {
        return ApiResponse.ok(service.check(customer.userId(),planId,itemId,CheckInput.fromJson(body)));
    }
}
