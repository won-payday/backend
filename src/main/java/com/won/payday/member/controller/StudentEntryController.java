package com.won.payday.member.controller;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.global.response.ApiResponse;
import com.won.payday.global.security.BrowserSession;
import com.won.payday.member.dto.LoginData;
import com.won.payday.member.service.StudentEntryService;
import com.won.payday.member.service.StudentSignupAccess;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth/student")
@RequiredArgsConstructor
public class StudentEntryController {
    private static final String RECOVERY = "__Host-payday-student-recovery";
    private final StudentSignupAccess students;
    private final StudentEntryService access;

    @Operation(summary = "공통 학생 QR 복구 자격 준비")
    @PostMapping("/prepare")
    public ApiResponse<Void> prepare(HttpServletRequest request, HttpServletResponse response) {
        require(request,response);
        var prepared = access.prepare(recovery(request));
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(RECOVERY, prepared.cookie())
                .httpOnly(true).secure(true).sameSite("Strict").path("/").maxAge(prepared.maxAge()).build().toString());
        return ApiResponse.ok();
    }

    @Operation(summary = "공통 학생 QR 독립 P01 계정 자동 생성 또는 복구")
    @PostMapping("/enter")
    public ApiResponse<LoginData> enter(HttpServletRequest request, HttpServletResponse response) {
        require(request,response);
        // 지속 쿠키만 재사용한다. JWT 자체는 심사위원 초대가 아닌 일반 고객 인증이다.
        return ApiResponse.ok(BrowserSession.loginDemo(access.enter(recovery(request)),request,response));
    }

    private void require(HttpServletRequest request, HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL,"no-store");
        response.setHeader("Referrer-Policy","no-referrer");
        if (!students.requireIfRequested(request,response)) throw new BusinessException(ErrorCode.FORBIDDEN);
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
