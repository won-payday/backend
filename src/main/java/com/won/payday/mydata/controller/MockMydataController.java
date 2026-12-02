package com.won.payday.mydata.controller;

import com.won.payday.global.response.ApiResponse;
import com.won.payday.global.security.CustomerPrincipal;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.member.dto.EntryData;
import com.won.payday.member.service.OnboardingService;
import com.won.payday.mydata.dto.MydataDtos.Assets;
import com.won.payday.mydata.dto.MydataDtos.Grant;
import com.won.payday.mydata.dto.MydataDtos.GrantResult;
import com.won.payday.mydata.dto.MydataDtos.Sync;
import com.won.payday.mydata.dto.MydataDtos.SyncInput;
import com.won.payday.mydata.service.MockMydataService;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 합성 자료 조회 전용 API. 고객 식별자는 검증된 JWT에서만 받는다. */
@RestController
@RequestMapping("/api/v1")
@SecurityRequirement(name="bearerAuth")
@RequiredArgsConstructor
public class MockMydataController {
    private final MockMydataService service;
    private final OnboardingService onboarding;

    @PostMapping("/consents")
    public ResponseEntity<ApiResponse<GrantResult>> consent(@AuthenticationPrincipal CustomerPrincipal customer,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody Grant input) {
        requireKey(key);
        var result=service.grant(customer.userId(),key,input);
        // API-02의 201 응답 계약을 유지하며 재전송은 기존 동일 결과만 반환한다.
        return ResponseEntity.status(201).body(ApiResponse.ok(result.data()));
    }

    @PostMapping("/syncs")
    public ResponseEntity<ApiResponse<Sync>> sync(@AuthenticationPrincipal CustomerPrincipal customer,
            @RequestHeader(value="Idempotency-Key",required=false) String key,@Valid @RequestBody SyncInput input) {
        requireKey(key);
        var result=service.sync(customer.userId(),key,input);
        return ResponseEntity.status(result.replay()?200:202).body(ApiResponse.ok(result.data()));
    }

    @GetMapping("/syncs/{syncId}")
    public ApiResponse<Sync> sync(@AuthenticationPrincipal CustomerPrincipal customer,@PathVariable String syncId) {
        return ApiResponse.ok(service.getSync(customer.userId(),syncId));
    }

    @GetMapping("/assets")
    public ApiResponse<Assets> assets(@AuthenticationPrincipal CustomerPrincipal customer) {
        return ApiResponse.ok(service.getAssets(customer.userId()));
    }

    @PostMapping("/onboarding/complete")
    public ApiResponse<EntryData> complete(@AuthenticationPrincipal CustomerPrincipal customer,
            @RequestHeader(value="Idempotency-Key",required=false) String key) {
        requireKey(key);
        return ApiResponse.ok(onboarding.complete(customer.userId(),key));
    }

    private static void requireKey(String key) {
        if(key==null||key.isBlank()||key.length()>128) throw new BusinessException(ErrorCode.INVALID_INPUT);
    }
}
