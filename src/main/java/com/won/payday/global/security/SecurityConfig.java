package com.won.payday.global.security;

import com.won.payday.global.exception.ErrorCode;
import com.won.payday.admin.service.AdminAccess;
import com.won.payday.member.repository.PaydayUserRepository;
import com.won.payday.member.service.DemoInviteService;
import com.won.payday.member.service.JudgeAccessService;
import org.springframework.beans.factory.ObjectProvider;
import java.time.Clock;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/** 고객 JWT와 기관 전용 인증 경계를 분리한다. */
@Configuration
@SecurityScheme(name = "bearerAuth", type = SecuritySchemeType.HTTP, scheme = "bearer", bearerFormat = "JWT")
@SecurityScheme(name = "mockInstitutionAuth", type = SecuritySchemeType.HTTP, scheme = "bearer")
public class SecurityConfig {
    static final String PAYROLL_EVENT_PATH = "/api/v1/internal/payroll-events";
    static final String DEMO_DEPOSIT_PATH = "/api/v1/internal/demo-payroll-deposits";
    static final String DEMO_INVITE_PATH = "/api/v1/auth/demo-invite/exchange";
    static final String JUDGE_PREPARE_PATH = "/api/v1/auth/judge/prepare";
    static final String JUDGE_ENTER_PATH = "/api/v1/auth/judge/enter";
    static final String STUDENT_PREPARE_PATH = "/api/v1/auth/student/prepare";
    static final String STUDENT_ENTER_PATH = "/api/v1/auth/student/enter";
    static final String ADMIN_PREFIX = "/api/v1/internal/admin";
    @Value("${app.admin.reset-maintenance:false}")
    private boolean resetMaintenance;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.won.payday.admin.service.AdminResetRegistry resetRegistry;
    private static final String[] PUBLIC_PATHS = {
            "/swagger-ui.html", "/swagger-ui/**", "/v3/api-docs/**",
            "/actuator/health", "/actuator/prometheus"
    };

    @Bean
    public Clock authenticationClock() {
        return Clock.systemUTC();
    }

    // Boot가 별도 기본 사용자/자동 생성 비밀번호를 만들지 않도록 명시한다.
    // 실제 인증은 AuthService와 JWT 필터에서만 수행한다.
    @Bean
    public AuthenticationManager authenticationManager() {
        return authentication -> { throw new BadCredentialsException("고객 Bearer 인증 필요"); };
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, JwtTokenService tokens,
            PaydayUserRepository users, ObjectProvider<DemoInviteService> demoInvites, ObjectProvider<AdminAccess> admins,
            ObjectProvider<JudgeAccessService> judges,
            @Value("${app.payday.mock-payroll-token:}") String payrollToken,
            @Value("${app.payday.demo-deposit.token:}") String depositToken) throws Exception {
        SecurityErrorWriter errors = new SecurityErrorWriter();
        // 서블릿 필터로 중복 등록되지 않도록 SecurityFilterChain 안에서만 생성한다.
        JwtAuthenticationFilter filter = new JwtAuthenticationFilter(tokens, users, errors, payrollToken, depositToken,
                (owner, invite) -> {
                    JudgeAccessService judge = judges.getIfAvailable();
                    if (judge != null && judge.ownsEvent(invite)) return judge.sessionActive(owner, invite);
                    DemoInviteService service = demoInvites.getIfAvailable();
                    return service != null && service.sessionActive(owner, invite);
                }, admins.getIfAvailable());
        filter.setResetRegistry(resetRegistry);
        http
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // 전역 필터 체인의 저장소를 요청 attribute 전용으로 명시한다.
                // SSE의 동일 서블릿 요청 ASYNC redispatch에서 최초 인증을 복원하기 위한 것이다.
                // STATELESS + explicit save 유지: JwtAuthenticationFilter는 인증된 GET /events에만
                // 저장한다. 일반 고객/기관/관리자 요청의 인증은 매 새 요청에서 다시 수행하며,
                // HTTP 세션/쿠키/다른 요청에 SecurityContext를 저장하거나 공유하지 않는다.
                .securityContext(context -> context.requireExplicitSave(true).securityContextRepository(
                        new org.springframework.security.web.context.RequestAttributeSecurityContextRepository()))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint((req, res, e) -> errors.write(res, ErrorCode.UNAUTHORIZED))
                        .accessDeniedHandler((req, res, e) -> errors.write(res, ErrorCode.FORBIDDEN)))
                .authorizeHttpRequests(auth -> {
                    auth.requestMatchers(PUBLIC_PATHS).permitAll()
                        .requestMatchers(HttpMethod.GET, ADMIN_PREFIX + "/users", ADMIN_PREFIX + "/session",
                                ADMIN_PREFIX + "/reset/users").hasRole("PRESENTATION_ADMIN")
                        .requestMatchers(HttpMethod.POST, ADMIN_PREFIX + "/reset/preview",
                                ADMIN_PREFIX + "/reset/confirm").hasRole("PRESENTATION_ADMIN");
                    // 유지보수 전용: 신규 인증·가입, SSE, 고객·기관·급여 지급 요청은 차단.
                    if(resetMaintenance)auth.anyRequest().denyAll();
                    else auth.requestMatchers(HttpMethod.POST, "/api/v1/auth/login", "/api/v1/auth/signup",
                                "/api/v1/auth/signup/availability", "/api/v1/auth/logout", DEMO_INVITE_PATH,
                                JUDGE_PREPARE_PATH, JUDGE_ENTER_PATH, STUDENT_PREPARE_PATH, STUDENT_ENTER_PATH).permitAll()
                        .requestMatchers(HttpMethod.POST, PAYROLL_EVENT_PATH).hasRole("MOCK_PAYROLL_BANK")
                        .requestMatchers(HttpMethod.POST, DEMO_DEPOSIT_PATH).hasRole("MOCK_PAYROLL_DEPOSIT")
                        .requestMatchers(HttpMethod.GET, ADMIN_PREFIX + "/events").hasRole("PRESENTATION_ADMIN")
                        .requestMatchers(HttpMethod.POST, ADMIN_PREFIX + "/payroll/preview", ADMIN_PREFIX + "/payroll/confirm").hasRole("PRESENTATION_ADMIN")
                        .requestMatchers("/api/v1/internal/**").denyAll()
                        .anyRequest().hasRole("CUSTOMER");
                })
                .addFilterBefore(filter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }
}
