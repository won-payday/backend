package com.won.payday.member.controller;

import com.won.payday.global.response.ApiResponse;
import com.won.payday.global.security.CustomerPrincipal;
import com.won.payday.member.dto.EntryData;
import com.won.payday.member.dto.LoginData;
import com.won.payday.member.dto.LoginInput;
import com.won.payday.member.service.CustomerLogin;
import com.won.payday.member.service.CustomerEntry;
import com.won.payday.global.security.BrowserSession;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class AuthController {
    private final CustomerLogin authService;
    private final CustomerEntry entryService;

    @Operation(summary = "모의 고객 ID 로그인")
    @PostMapping("/auth/login")
    public ApiResponse<LoginData> login(@Valid @RequestBody LoginInput input,
            HttpServletRequest request, HttpServletResponse response) {
        BrowserSession.requireIntentIfRequested(request);
        return ApiResponse.ok(BrowserSession.login(authService.login(input), request, response));
    }

    @GetMapping("/auth/session")
    public ApiResponse<SessionStatus> session(@AuthenticationPrincipal CustomerPrincipal customer,
            HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return ApiResponse.ok(new SessionStatus("user_" + customer.userId(), customer.demoInvite(), customer.student()));
    }

    public record SessionStatus(String userId, boolean demoInvite, boolean student) {}

    @PostMapping("/auth/logout")
    public ApiResponse<Void> logout(HttpServletRequest request, HttpServletResponse response) {
        BrowserSession.requireIntent(request);
        BrowserSession.clear(response);
        return ApiResponse.ok();
    }

    @Operation(summary = "서비스 진입 상태")
    @SecurityRequirement(name = "bearerAuth")
    @GetMapping("/entry")
    public ApiResponse<EntryData> getEntry(@AuthenticationPrincipal CustomerPrincipal customer) {
        return ApiResponse.ok(entryService.getEntry(customer.userId()));
    }
}
