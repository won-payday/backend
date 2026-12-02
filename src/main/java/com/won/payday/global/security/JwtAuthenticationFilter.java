package com.won.payday.global.security;

import com.won.payday.global.exception.ErrorCode;
import com.won.payday.member.repository.PaydayUserRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/** 보호 요청마다 JWT와 현재 계정 해시를 확인한다. 요청의 고객 ID는 신뢰하지 않는다. */
final class JwtAuthenticationFilter extends OncePerRequestFilter {
    private final JwtTokenService tokens;
    private final PaydayUserRepository users;
    private final SecurityErrorWriter errors;

    JwtAuthenticationFilter(JwtTokenService tokens, PaydayUserRepository users, SecurityErrorWriter errors) {
        this.tokens = tokens;
        this.users = users;
        this.errors = errors;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        // 헬스체크·문서 및 공개 로그인은 기존 토큰 유무와 독립적으로 처리한다.
        return !path.startsWith("/api/v1/")
                || ("POST".equals(request.getMethod()) && "/api/v1/auth/login".equals(path));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain chain) throws ServletException, IOException {
        List<String> headers = Collections.list(request.getHeaders(HttpHeaders.AUTHORIZATION));
        if (headers.isEmpty()) {
            chain.doFilter(request, response);
            return;
        }
        if (headers.size() != 1 || !headers.getFirst().regionMatches(true, 0, "Bearer ", 0, 7)) {
            errors.write(response, ErrorCode.UNAUTHORIZED);
            return;
        }
        var claims = tokens.verify(headers.getFirst().substring(7));
        if (claims.isEmpty()) {
            errors.write(response, ErrorCode.UNAUTHORIZED);
            return;
        }
        var verified = claims.orElseThrow();
        try {
            // 인증 주체 자체를 확인하는 용도이며 고객 소유 업무 데이터 조회가 아니다.
            var user = users.findById(verified.userId()).orElse(null);
            if (user == null || !tokens.matchesCurrentCredential(verified, user.passwordHashForAuthentication())) {
                errors.write(response, ErrorCode.UNAUTHORIZED);
                return;
            }
        } catch (DataAccessException unavailable) {
            errors.write(response, ErrorCode.TEMPORARILY_UNAVAILABLE);
            return;
        }
        var principal = new CustomerPrincipal(verified.userId());
        var authentication = UsernamePasswordAuthenticationToken.authenticated(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER")));
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        chain.doFilter(request, response);
    }
}
