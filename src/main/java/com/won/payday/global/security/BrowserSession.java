package com.won.payday.global.security;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.member.dto.LoginData;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;

/** Browser opt-in. Legacy Bearer clients retain the existing response contract. */
public final class BrowserSession {
    static final String COOKIE = "__Host-payday-session";
    static final String INTENT = "X-Payday-Browser";
    private BrowserSession() {}

    public static boolean browserIntent(HttpServletRequest request) {
        String site = request.getHeader("Sec-Fetch-Site");
        return "1".equals(request.getHeader(INTENT))
                && (site == null || "same-origin".equals(site));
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

    static String token(HttpServletRequest request) {
        String value = null;
        if (request.getCookies() == null) return null;
        for (Cookie cookie : request.getCookies()) {
            if (!COOKIE.equals(cookie.getName())) continue;
            if (value != null) return null;
            value = cookie.getValue();
        }
        return value;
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

    public static void clear(HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.addHeader(HttpHeaders.SET_COOKIE, cookie("").maxAge(0).build().toString());
    }
}
