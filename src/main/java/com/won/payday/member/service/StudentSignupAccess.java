package com.won.payday.member.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.global.security.BrowserSession;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.net.URI;
import java.util.Collections;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** 공개 QR 전용 가입 요청의 제한. 회원 역할이나 실AI 권한을 부여하는 인증 수단은 아니다. */
@Component
public final class StudentSignupAccess {
    private final boolean enabled;
    private final String origin;

    public StudentSignupAccess(@Value("${app.signup.student-enabled:false}") boolean enabled,
            @Value("${app.signup.student-origin:}") String origin) {
        this.enabled=enabled;
        this.origin=validOrigin(origin) ? origin : "";
    }

    static boolean isStudentLoginId(String loginId) {
        return loginId!=null && loginId.matches("STU[A-Z0-9]{1,7}");
    }

    public boolean requireIfRequested(HttpServletRequest request, HttpServletResponse response) {
        var headers=Collections.list(request.getHeaders("X-Payday-Student"));
        if(headers.isEmpty())return false;
        response.setHeader("Cache-Control","no-store");
        response.setHeader("Referrer-Policy","no-referrer");
        if(!headers.equals(List.of("1")))throw new BusinessException(ErrorCode.FORBIDDEN);
        if(!enabled || origin.isEmpty())throw new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
        BrowserSession.requireIntent(request);
        if(!request.isSecure() || !Collections.list(request.getHeaders("Origin")).equals(List.of(origin))
                || request.getHeader("Authorization")!=null || BrowserSession.hasSessionCookie(request))
            throw new BusinessException(ErrorCode.FORBIDDEN);
        return true;
    }

    private static boolean validOrigin(String value) {
        try {
            if(value==null || value.isBlank() || !value.equals(value.strip()))return false;
            var uri=URI.create(value);
            return "https".equals(uri.getScheme()) && uri.getHost()!=null && uri.getUserInfo()==null
                    && uri.getRawPath().isEmpty() && uri.getRawQuery()==null && uri.getRawFragment()==null
                    && (uri.getPort()==-1 || uri.getPort()>0 && uri.getPort()<=65535);
        } catch(RuntimeException malformed) { return false; }
    }
}
