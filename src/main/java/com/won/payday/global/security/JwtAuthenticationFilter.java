package com.won.payday.global.security;

import com.won.payday.global.exception.ErrorCode;
import com.won.payday.admin.service.AdminAccess;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.member.repository.PaydayUserRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.function.BiPredicate;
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
    private final byte[] payrollToken;
    private final byte[] depositToken;
    private final BiPredicate<Long, UUID> demoSession;
    private final AdminAccess admin;
    private com.won.payday.admin.service.AdminResetRegistry resetRegistry;

    void setResetRegistry(com.won.payday.admin.service.AdminResetRegistry registry){this.resetRegistry=registry;}

    JwtAuthenticationFilter(JwtTokenService tokens, PaydayUserRepository users,
                            SecurityErrorWriter errors, String payrollToken) {
        this(tokens, users, errors, payrollToken, "");
    }

    JwtAuthenticationFilter(JwtTokenService tokens, PaydayUserRepository users,
                            SecurityErrorWriter errors, String payrollToken, String depositToken) {
        this(tokens, users, errors, payrollToken, depositToken, (owner, invite) -> false);
    }

    JwtAuthenticationFilter(JwtTokenService tokens, PaydayUserRepository users,
                            SecurityErrorWriter errors, String payrollToken, String depositToken,
                            BiPredicate<Long, UUID> demoSession) {
        this(tokens, users, errors, payrollToken, depositToken, demoSession, null);
    }

    JwtAuthenticationFilter(JwtTokenService tokens, PaydayUserRepository users,
                            SecurityErrorWriter errors, String payrollToken, String depositToken,
                            BiPredicate<Long, UUID> demoSession, AdminAccess admin) {
        this.tokens = tokens;
        this.admin = admin;
        this.demoSession = demoSession;
        this.users = users;
        this.errors = errors;
        this.payrollToken = payrollToken.matches("[A-Za-z0-9_-]{43,128}")
                ? payrollToken.getBytes(StandardCharsets.US_ASCII) : new byte[0];
        this.depositToken = depositToken.matches("[A-Za-z0-9_-]{43,128}") && !depositToken.equals(payrollToken)
                ? depositToken.getBytes(StandardCharsets.US_ASCII) : new byte[0];
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        // 헬스체크·문서 및 공개 로그인·가입은 기존 토큰 유무와 독립적으로 처리한다.
        return !path.startsWith("/api/v1/")
                || ("POST".equals(request.getMethod()) && ("/api/v1/auth/login".equals(path)
                || "/api/v1/auth/signup".equals(path)
                || "/api/v1/auth/signup/availability".equals(path)
                || "/api/v1/auth/logout".equals(path)));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain chain) throws ServletException, IOException {
        if (request.getRequestURI().startsWith(request.getContextPath() + SecurityConfig.ADMIN_PREFIX + "/")) {
            authenticateAdmin(request, response, chain);
            return;
        }
        if ("POST".equals(request.getMethod()) && request.getRequestURI().equals(
                request.getContextPath() + SecurityConfig.DEMO_INVITE_PATH) || "POST".equals(request.getMethod())
                && (request.getRequestURI().equals(request.getContextPath() + SecurityConfig.JUDGE_PREPARE_PATH)
                || request.getRequestURI().equals(request.getContextPath() + SecurityConfig.JUDGE_ENTER_PATH)
                || request.getRequestURI().equals(request.getContextPath() + SecurityConfig.STUDENT_PREPARE_PATH)
                || request.getRequestURI().equals(request.getContextPath() + SecurityConfig.STUDENT_ENTER_PATH))) {
            // 공개 교환의 인증·기존 세션 충돌은 전용 controller에서 검사한다.
            // DTO 파싱 실패 응답에도 캐시·Referer 방지 헤더를 남긴다.
            response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
            response.setHeader("Referrer-Policy", "no-referrer");
            chain.doFilter(request, response);
            return;
        }
        List<String> headers = Collections.list(request.getHeaders(HttpHeaders.AUTHORIZATION));
        String credential;
        if (headers.isEmpty()) {
            if (request.getRequestURI().startsWith(request.getContextPath() + "/api/v1/internal/")) {
                chain.doFilter(request, response);
                return;
            }
            credential = BrowserSession.token(request);
            if (credential == null) {
                chain.doFilter(request, response);
                return;
            }
            if (!BrowserSession.safeMethod(request) && !BrowserSession.browserIntent(request)) {
                errors.write(response, ErrorCode.FORBIDDEN);
                return;
            }
        } else {
            if (headers.size() != 1 || !headers.getFirst().regionMatches(true, 0, "Bearer ", 0, 7)) {
                errors.write(response, ErrorCode.UNAUTHORIZED);
                return;
            }
            credential = headers.getFirst().substring(7);
        }
        if (!headers.isEmpty() && "POST".equals(request.getMethod())
                && request.getRequestURI().equals(request.getContextPath() + SecurityConfig.PAYROLL_EVENT_PATH)
                && payrollToken.length > 0 && credential.length() == payrollToken.length
                && MessageDigest.isEqual(payrollToken, credential.getBytes(StandardCharsets.UTF_8))) {
            authenticate("mock-payroll-bank", "ROLE_MOCK_PAYROLL_BANK");
            chain.doFilter(request, response);
            return;
        }
        if (!headers.isEmpty() && "POST".equals(request.getMethod())
                && request.getRequestURI().equals(request.getContextPath() + SecurityConfig.DEMO_DEPOSIT_PATH)
                && depositToken.length > 0 && credential.length() == depositToken.length
                && MessageDigest.isEqual(depositToken, credential.getBytes(StandardCharsets.UTF_8))) {
            authenticate("mock-payroll-deposit", "ROLE_MOCK_PAYROLL_DEPOSIT");
            chain.doFilter(request, response);
            return;
        }
        var claims = tokens.verify(credential);
        if (claims.isEmpty()) {
            errors.write(response, ErrorCode.UNAUTHORIZED);
            return;
        }
        var verified = claims.orElseThrow();
        // 서명 검증 후, 현재 credential/세대 검증보다 먼저 활동 등록한다.
        // 초기화 전 인증된 요청이 복원 후에 쓰기를 시작할 수 없도록 응답까지 유지한다.
        com.won.payday.admin.service.AdminResetRegistry.Activity activity;
        try { activity=resetRegistry==null?null:resetRegistry.enter(verified.userId()); }
        catch(BusinessException|DataAccessException busy) {
            errors.write(response,ErrorCode.TEMPORARILY_UNAVAILABLE);
            return;
        }
        try(activity) {
        boolean student = false;
        try {
            if (verified.demoInviteId() != null && (!headers.isEmpty()
                    || !demoSession.test(verified.userId(), verified.demoInviteId()))) {
                errors.write(response, ErrorCode.UNAUTHORIZED);
                return;
            }
            // 인증 주체 자체를 확인하는 용도이며 고객 소유 업무 데이터 조회가 아니다.
            var user = users.findById(verified.userId()).orElse(null);
            if (user == null || !tokens.matchesCurrentCredential(verified, user.passwordHashForAuthentication())) {
                errors.write(response, ErrorCode.UNAUTHORIZED);
                return;
            }
            // 서버가 인증한 로그인 ID의 학생 예약 영역 표시만 제공한다. 권한 부여가 아니다.
            student = verified.demoInviteId() == null && user.getLoginId() != null
                    && user.getLoginId().matches("STU[A-Z0-9]{1,7}");
        } catch (BusinessException unavailable) {
            errors.write(response, ErrorCode.TEMPORARILY_UNAVAILABLE);
            return;
        } catch (DataAccessException unavailable) {
            errors.write(response, ErrorCode.TEMPORARILY_UNAVAILABLE);
            return;
        }
        authenticate(new CustomerPrincipal(verified.userId(), verified.demoInviteId() != null, student), "ROLE_CUSTOMER");
        chain.doFilter(request, response);
        }
    }

    private void authenticateAdmin(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setHeader("Referrer-Policy", "no-referrer");
        if (admin == null || !admin.active()) {
            errors.write(response, ErrorCode.TEMPORARILY_UNAVAILABLE);
            return;
        }
        List<String> headers = Collections.list(request.getHeaders(HttpHeaders.AUTHORIZATION));
        if (headers.size() != 1 || !headers.getFirst().startsWith("Bearer ")
                || !admin.matches(headers.getFirst().substring(7))) {
            errors.write(response, ErrorCode.UNAUTHORIZED);
            return;
        }
        List<String> origins = Collections.list(request.getHeaders(HttpHeaders.ORIGIN));
        List<String> sites = Collections.list(request.getHeaders("Sec-Fetch-Site"));
        boolean write = !"GET".equals(request.getMethod());
        if (!request.isSecure() || !Collections.list(request.getHeaders("X-Payday-Admin")).equals(List.of("1"))
                || !(sites.isEmpty() || sites.equals(List.of("same-origin")))
                || !(origins.equals(List.of(admin.origin())) || !write && origins.isEmpty())) {
            errors.write(response, ErrorCode.FORBIDDEN);
            return;
        }
        if (!admin.admit(write)) {
            errors.write(response, ErrorCode.ADMIN_RATE_LIMIT);
            return;
        }
        authenticate("presentation-operator", "ROLE_PRESENTATION_ADMIN");
        // 승인된 SSE 원 요청의 async redispatch에만 사용. 다른 요청의 자격을 캐싱하지 않는다.
        if ("GET".equals(request.getMethod()) && request.getRequestURI().equals(
                request.getContextPath()+SecurityConfig.ADMIN_PREFIX+"/events")) {
            new org.springframework.security.web.context.RequestAttributeSecurityContextRepository()
                    .saveContext(SecurityContextHolder.getContext(),request,response);
        }
        chain.doFilter(request,response);
    }

    private static void authenticate(Object principal, String role) {
        var authentication = UsernamePasswordAuthenticationToken.authenticated(
                principal, null, List.of(new SimpleGrantedAuthority(role)));
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
    }
}
