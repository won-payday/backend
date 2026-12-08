package com.won.payday.mydata.controller;

import com.won.payday.global.response.ApiResponse;
import com.won.payday.global.security.CustomerPrincipal;
import com.won.payday.global.validation.IdempotencyKey;
import com.won.payday.mydata.dto.TermsDtos;
import com.won.payday.mydata.service.MockMydataService;
import com.won.payday.mydata.service.ServiceTermsConsent;
import com.won.payday.mydata.service.TermsCatalog;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 네 가지 교육용 동의 문서와 본인 증빙 조회. 기관 동의 접수는 기존 API-02를 사용한다. */
@RestController
@RequestMapping("/api/v1/consents")
@RequiredArgsConstructor
@SecurityRequirement(name="bearerAuth")
public class TermsController {
    private final TermsCatalog catalog;
    private final ServiceTermsConsent service;
    private final MockMydataService mydata;

    @GetMapping("/documents")
    public ApiResponse<TermsDtos.Catalog> documents() {
        return ApiResponse.ok(catalog.get());
    }

    @GetMapping("/status")
    public ApiResponse<TermsDtos.Status> status(@AuthenticationPrincipal CustomerPrincipal customer) {
        return ApiResponse.ok(mydata.consentStatus(customer.userId()));
    }

    @PostMapping("/service-terms")
    public ResponseEntity<ApiResponse<TermsDtos.ServiceReceipt>> record(
            @AuthenticationPrincipal CustomerPrincipal customer,
            @RequestHeader(value=IdempotencyKey.HEADER,required=false) String key,
            @Valid @RequestBody TermsDtos.ServiceGrant input) {
        IdempotencyKey.requireValid(key);
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(service.record(customer.userId(),key,input)));
    }
}
