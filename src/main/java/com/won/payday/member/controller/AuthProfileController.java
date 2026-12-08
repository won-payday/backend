package com.won.payday.member.controller;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.global.response.ApiResponse;
import com.won.payday.global.security.CustomerPrincipal;
import com.won.payday.member.repository.PaydayUserRepository;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class AuthProfileController {
    private final PaydayUserRepository users;

    @GetMapping("/api/v1/auth/profile")
    public ApiResponse<Profile> profile(@AuthenticationPrincipal CustomerPrincipal customer,
                                       HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        try {
            var user = users.findById(customer.userId())
                    .orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED));
            return ApiResponse.ok(new Profile("user_" + customer.userId(), user.getName()));
        } catch (DataAccessException unavailable) {
            throw new BusinessException(ErrorCode.TEMPORARILY_UNAVAILABLE);
        }
    }

    public record Profile(String userId, String name) {}
}
