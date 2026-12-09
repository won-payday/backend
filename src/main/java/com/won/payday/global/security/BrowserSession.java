package com.won.payday.global.security;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.member.dto.LoginData;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Collections;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;

/** Browser opt-in. Legacy Bearer clients retain the existing response contract. */
public final class BrowserSession {
    static final String COOKIE = "__Host-payday-session";
    static final String INTENT = "X-Payday-Browser";
    private BrowserSession() {}

    public static boolean browserIntent(HttpServletRequest request) {
        // 중복·쉼표 결합 등 모호한 헤더를 첫 값만으로 승인하지 않는다.
        List<String> intent = Collections.list(request.getHeaders(INTENT));
        List<String> site = Collections.list(request.getHeaders("Sec-Fetch-Site"));
        return intent.equals(List.of("1"))
                && (site.isEmpty() || site.equals(List.of("same-origin")));
    }

    public static boolean safeMethod(HttpServletRequest request) {
        return "GET".equals(request.getMethod()) || "HEAD".equals(request.getMethod())
                || "OPTIONS".equals(request.getMethod());
    }

    public static void requireIntent(HttpServletRequest request) {
        if (!browserIntent(request)) throw new BusinessException(ErrorCode.FORBIDDEN);
    }

    public static void requireIntentIfRequested(HttpServletRequest request) {
        if (request.getHeader(INTENT) != null) requireIntent(request);
    }

    /** 초대 교환에서 기존 브라우저 계정을 암묵적으로 덮어쓰지 않는다. */
    public static boolean hasSessionCookie(HttpServletRequest request) {
        if (request.getCookies() == null) return false;
        for (Cookie cookie : request.getCookies()) if (COOKIE.equals(cookie.getName())) return true;
        return false;
    }

    static String token(HttpServletRequest request) {
        String value = null;
        boolean seen = false;
        if (request.getCookies() == null) return null;
        for (Cookie cookie : request.getCookies()) {
            if (!COOKIE.equals(cookie.getName())) continue;
            if (seen) return null;
            seen = true;
            value = cookie.getValue();
        }
        return value == null || value.isBlank() ? null : value;
    }

    private static ResponseCookie.ResponseCookieBuilder cookie(String value) {
        return ResponseCookie.from(COOKIE, value).httpOnly(true).secure(true)
                .sameSite("Strict").path("/");
    }

    public static LoginData login(LoginData data, HttpServletRequest request, HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        if (!browserIntent(request)) return data;
        response.addHeader(HttpHeaders.SET_COOKIE, cookie(data.accessToken()).build().toString());
        return new LoginData(null, "Cookie", data.expiresIn(), data.user());
    }

    /** 자동 시연 계정의 앱 재실행을 지원한다. 일반 수동 로그인은 기존 세션 쿠키 유지. */
    public static LoginData loginDemo(LoginData data, HttpServletRequest request, HttpServletResponse response) {
        requireIntent(request);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        // 만료·행사 종료·철회는 보호 요청마다 서버가 별도로 확인한다.
        response.addHeader(HttpHeaders.SET_COOKIE,
                cookie(data.accessToken()).maxAge(data.expiresIn()).build().toString());
        return new LoginData(null, "Cookie", data.expiresIn(), data.user());
    }

    public static void clear(HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.addHeader(HttpHeaders.SET_COOKIE, cookie("").maxAge(0).build().toString());
    }
}
