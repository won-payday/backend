package com.won.payday.global.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.won.payday.member.repository.PaydayUserRepository;
import java.security.SecureRandom;
import java.util.Base64;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

class PayrollAuthenticationFilterTest {
    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("기관 키는 정확한 급여 이벤트 경로에서만 기관 역할을 부여한다")
    void payrollKeyHasOnlyPayrollRole() throws Exception {
        var jwt = mock(JwtTokenService.class);
        var users = mock(PaydayUserRepository.class);
        byte[] random = new byte[32];
        new SecureRandom().nextBytes(random);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        var filter = new JwtAuthenticationFilter(jwt, users, new SecurityErrorWriter(), token);
        var accepted = request("POST", SecurityConfig.PAYROLL_EVENT_PATH, token);
        var response = new MockHttpServletResponse();
        filter.doFilter(accepted, response, (req, res) -> {
            var roles = SecurityContextHolder.getContext().getAuthentication().getAuthorities();
            assertEquals(1, roles.size());
            assertEquals("ROLE_MOCK_PAYROLL_BANK", roles.iterator().next().getAuthority());
        });
        assertEquals(200, response.getStatus());
        verifyNoInteractions(jwt, users);

        SecurityContextHolder.clearContext();
        var wrongPath = new MockHttpServletResponse();
        filter.doFilter(request("GET", "/api/v1/salaries/test-salary", token), wrongPath,
                (req, res) -> { throw new AssertionError("기관 키가 고객 API에 도달했습니다."); });
        assertEquals(401, wrongPath.getStatus());
    }

    @Test
    @DisplayName("기관 키가 설정되지 않으면 기관 역할을 부여하지 않는다")
    void unconfiguredKeyIsRejected() throws Exception {
        var filter = new JwtAuthenticationFilter(mock(JwtTokenService.class), mock(PaydayUserRepository.class),
                new SecurityErrorWriter(), "");
        var response = new MockHttpServletResponse();
        filter.doFilter(request("POST", SecurityConfig.PAYROLL_EVENT_PATH, "invalid"), response,
                (req, res) -> { throw new AssertionError("인증되지 않은 기관 요청이 도달했습니다."); });
        assertEquals(401, response.getStatus());
        assertTrue(response.getContentAsString().contains("COMMON_401"));
    }

    private static MockHttpServletRequest request(String method, String path, String token) {
        var request = new MockHttpServletRequest(method, path);
        request.addHeader("Authorization", "Bearer " + token);
        return request;
    }
}
