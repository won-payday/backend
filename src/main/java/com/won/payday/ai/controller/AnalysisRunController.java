package com.won.payday.ai.controller;

import com.won.payday.global.validation.IdempotencyKey;
import com.won.payday.ai.dto.AnalysisRunDtos.*;
import com.won.payday.ai.service.AnalysisRunCommands;
import com.won.payday.ai.service.AnalysisRunStore;
import com.won.payday.global.response.ApiResponse;
import com.won.payday.global.security.CustomerPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping(AnalysisRunController.RUNS)
@SecurityRequirement(name = "bearerAuth")
@RequiredArgsConstructor
public class AnalysisRunController {
    static final String RUNS = "/api/v1/runs";
    private final AnalysisRunStore runStore;
    private final AnalysisRunCommands runService;

    @Operation(summary = "급여 분석 세션 생성")
    @PostMapping
    public ResponseEntity<ApiResponse<Session>> create(@AuthenticationPrincipal CustomerPrincipal customer,
        @RequestHeader(IdempotencyKey.HEADER) String key, @Valid @RequestBody SessionInput input) {
        var created = runStore.create(customer.userId(), key, input);
        return ResponseEntity.status(created.newSession() ? HttpStatus.CREATED : HttpStatus.OK)
            .header("Link", statusLink(created.response().runId()))
            .body(ApiResponse.ok(created.response()));
    }

    @Operation(summary = "급여 분석 작업 접수")
    @PostMapping("/{runId}/start")
    public ResponseEntity<ApiResponse<Run>> start(@AuthenticationPrincipal CustomerPrincipal customer,
        @PathVariable UUID runId, @RequestHeader(IdempotencyKey.HEADER) String key,
        @Valid @RequestBody RunInput input) {
        return ResponseEntity.accepted()
            .header("Link", statusLink(runId))
            .body(ApiResponse.ok(runService.start(customer.userId(), runId, key, input)));
    }

    @Operation(summary = "급여 분석 상태 조회")
    @GetMapping("/{runId}")
    public ApiResponse<Run> get(
        @AuthenticationPrincipal CustomerPrincipal customer, @PathVariable UUID runId) {
        return ApiResponse.ok(runStore.get(customer.userId(), runId));
    }

    @Operation(summary = "분석 질문 답변·건너뛰기",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(
                            schema = @Schema(implementation = AnswerInput.class))))
    @PostMapping("/{runId}/questions/{questionId}/answers")
    public ResponseEntity<ApiResponse<Run>> answer(@AuthenticationPrincipal CustomerPrincipal customer,
        @PathVariable UUID runId, @PathVariable String questionId, @RequestHeader(IdempotencyKey.HEADER) String key,
        @RequestBody Map<String,Object> input) {
        return ResponseEntity.accepted().header("Link", statusLink(runId))
                .body(ApiResponse.ok(runService.answer(customer.userId(), runId, questionId, key, AnswerInput.fromJson(input))));
    }

    @Operation(summary = "고객 요청 의견 생성·재사용",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(
                            schema = @Schema(implementation = OpinionInput.class))))
    @PostMapping("/{runId}/opinions")
    public ResponseEntity<ApiResponse<Run>> opinion(@AuthenticationPrincipal CustomerPrincipal customer,
            @PathVariable UUID runId, @RequestHeader(IdempotencyKey.HEADER) String key,
            @RequestBody Map<String,Object> input) {
        var accepted = runService.opinion(customer.userId(),runId,key,OpinionInput.fromJson(input));
        return ResponseEntity.status(accepted.accepted() ? HttpStatus.ACCEPTED : HttpStatus.OK)
                .header("Link",statusLink(runId)).body(ApiResponse.ok(accepted.response()));
    }

    @Operation(summary = "급여 분석 후보 조회")
    @GetMapping("/{runId}/candidates")
    public ApiResponse<Candidates> candidates(
        @AuthenticationPrincipal CustomerPrincipal customer, @PathVariable UUID runId) {
        return ApiResponse.ok(runStore.candidates(customer.userId(), runId));
    }

    @Operation(summary = "검증된 배분 후보 선택",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(
                            schema = @Schema(implementation = SelectInput.class))))
    @PutMapping("/{runId}/selection")
    public ApiResponse<Session> select(@AuthenticationPrincipal CustomerPrincipal customer,
        @PathVariable UUID runId, @RequestBody Map<String,Object> input) {
        return ApiResponse.ok(runStore.select(customer.userId(), runId, SelectInput.fromJson(input)));
    }

    @Operation(summary = "선택 배분안 수정 비교 접수",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(
                            schema = @Schema(implementation = EditInput.class))))
    @PostMapping("/{runId}/revisions")
    public ResponseEntity<ApiResponse<Run>> revise(@AuthenticationPrincipal CustomerPrincipal customer,
        @PathVariable UUID runId, @RequestHeader(IdempotencyKey.HEADER) String key,
        @RequestBody Map<String,Object> input) {
        return ResponseEntity.accepted().header("Link", statusLink(runId))
                .body(ApiResponse.ok(runService.revise(customer.userId(), runId, key, EditInput.fromJson(input))));
    }

    private static String statusLink(UUID runId) {
        return "<" + RUNS + "/" + runId + ">; rel=\"status\"";
    }
}
