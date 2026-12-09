package com.won.payday.member.controller;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.global.response.ApiResponse;
import com.won.payday.global.security.BrowserSession;
import com.won.payday.member.dto.DemoInviteInput;
import com.won.payday.member.dto.LoginData;
import com.won.payday.member.service.DemoInviteService;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.util.Collections;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth/demo-invite")
@RequiredArgsConstructor
public class DemoInviteController {
    private final DemoInviteService invites;

    @Operation(summary = "발표용 일회성 QR·PC 코드 교환 (HTTPS 브라우저 전용)")
    @PostMapping("/exchange")
    public ApiResponse<LoginData> exchange(@Valid @RequestBody DemoInviteInput input,
            HttpServletRequest request, HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setHeader("Referrer-Policy", "no-referrer");
        BrowserSession.requireIntent(request);
        invites.requireOrigin(Collections.list(request.getHeaders(HttpHeaders.ORIGIN)));
        if (request.getHeader(HttpHeaders.AUTHORIZATION) != null) throw new BusinessException(ErrorCode.FORBIDDEN);
        // 만료된 쿠키도 명시적으로 logout 후 교환. 기존 고객을 조용히 전환하지 않는다.
        if (BrowserSession.hasSessionCookie(request))
            throw new BusinessException(ErrorCode.DEMO_INVITE_SESSION_CONFLICT);
        // getRemoteAddr는 WAS의 직접 peer. 전달된 X-Forwarded-For는 신뢰하지 않는다.
        // 실제 클라이언트 IP와 비정상 요청 전체 제한은 승인된 Gateway의 필수 조건이다.
        return ApiResponse.ok(BrowserSession.loginDemo(invites.exchange(input, request.getRemoteAddr()), request, response));
    }
}
