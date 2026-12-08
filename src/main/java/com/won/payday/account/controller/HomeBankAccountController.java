package com.won.payday.account.controller;

import com.won.payday.account.service.HomeBankAccountService;
import com.won.payday.account.service.HomeBankAccountService.HomeAccounts;
import com.won.payday.global.response.ApiResponse;
import com.won.payday.global.security.CustomerPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/home")
@SecurityRequirement(name = "bearerAuth")
@RequiredArgsConstructor
public class HomeBankAccountController {
    private final HomeBankAccountService accounts;

    @GetMapping("/accounts")
    @Operation(summary = "모의 우리은행 홈 본인 입출금 계좌 조회")
    public ResponseEntity<ApiResponse<HomeAccounts>> accounts(@AuthenticationPrincipal CustomerPrincipal customer) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.ok(accounts.read(customer.userId())));
    }
}
