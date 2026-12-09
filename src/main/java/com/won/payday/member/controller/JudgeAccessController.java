package com.won.payday.member.controller;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.global.response.ApiResponse;
import com.won.payday.global.security.BrowserSession;
import com.won.payday.member.dto.LoginData;
import com.won.payday.member.service.JudgeAccessService;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Collections;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth/judge")
@RequiredArgsConstructor
public class JudgeAccessController {
    private static final String RECOVERY = "__Host-payday-judge-recovery";
    private final JudgeAccessService access;

    @Operation(summary = "공통 QR 시연 계정 복구 자격 준비")
    @PostMapping("/prepare")
    public ApiResponse<Void> prepare(HttpServletRequest request, HttpServletResponse response) {
        require(request,response);
        var prepared = access.prepare(recovery(request));
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(RECOVERY, prepared.cookie())
                .httpOnly(true).secure(true).sameSite("Strict").path("/").maxAge(prepared.maxAge()).build().toString());
        return ApiResponse.ok();
    }

    @Operation(summary = "공통 QR 시연 계정 자동 생성 또는 복구")
    @PostMapping("/enter")
    public ApiResponse<LoginData> enter(HttpServletRequest request, HttpServletResponse response) {
        require(request,response);
        return ApiResponse.ok(BrowserSession.loginDemo(access.enter(recovery(request)),request,response));
    }

    private void require(HttpServletRequest request,HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL,"no-store");
        response.setHeader("Referrer-Policy","no-referrer");
        BrowserSession.requireIntent(request);
        access.requireOrigin(Collections.list(request.getHeaders(HttpHeaders.ORIGIN)));
        if (request.getHeader(HttpHeaders.AUTHORIZATION)!=null) throw new BusinessException(ErrorCode.FORBIDDEN);
        if (BrowserSession.hasSessionCookie(request)) throw new BusinessException(ErrorCode.DEMO_INVITE_SESSION_CONFLICT);
    }

    private static String recovery(HttpServletRequest request) {
        String value = null;
        if (request.getCookies()!=null) for (var cookie:request.getCookies()) {
            if (!RECOVERY.equals(cookie.getName())) continue;
            if (value!=null) throw new BusinessException(ErrorCode.INVALID_INPUT);
            value=cookie.getValue();
        }
        return value;
    }
}
