package com.won.payday.ai.controller;

import com.won.payday.ai.dto.AnalysisFinalizationDtos.ApplyInput;
import com.won.payday.ai.dto.AnalysisFinalizationDtos.CancelResult;
import com.won.payday.ai.service.AnalysisFinalizationService;
import com.won.payday.ai.service.AnalysisRunStore;
import com.won.payday.dashboard.dto.DashboardDtos.Plan;
import com.won.payday.global.response.ApiResponse;
import com.won.payday.global.security.CustomerPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(AnalysisRunController.RUNS)
@SecurityRequirement(name = "bearerAuth")
@RequiredArgsConstructor
public class AnalysisFinalizationController {
    private final AnalysisFinalizationService finalization;
    private final AnalysisRunStore runs;

    @Operation(summary = "검증된 배분안 최종 적용",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(schema = @Schema(implementation = ApplyInput.class))))
    @PostMapping("/{runId}/apply")
    public ApiResponse<Plan> apply(@AuthenticationPrincipal CustomerPrincipal customer,
            @PathVariable UUID runId, @RequestBody Map<String,Object> input) {
        return ApiResponse.ok(finalization.apply(customer.userId(), runId, ApplyInput.fromJson(input)));
    }

    @Operation(summary = "미적용 분석 세션 취소")
    @DeleteMapping("/{runId}")
    public ApiResponse<CancelResult> cancel(@AuthenticationPrincipal CustomerPrincipal customer, @PathVariable UUID runId) {
        return ApiResponse.ok(runs.cancel(customer.userId(), runId));
    }
}
