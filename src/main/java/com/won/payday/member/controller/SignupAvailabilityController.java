package com.won.payday.member.controller;

import com.won.payday.global.response.ApiResponse;
import com.won.payday.global.security.BrowserSession;
import com.won.payday.member.service.SignupAvailability;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
public class SignupAvailabilityController {
    private final SignupAvailability availability;

    @PostMapping("/api/v1/auth/signup/availability")
    public ApiResponse<Result> check(@RequestBody Input input, HttpServletRequest request,
                                     HttpServletResponse response) {
        BrowserSession.requireIntentIfRequested(request);
        response.setHeader("Cache-Control", "no-store");
        return ApiResponse.ok(new Result(availability.available(input.loginId())));
    }

    public record Input(String loginId) {}
    public record Result(boolean available) {}
}
