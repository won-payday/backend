package com.won.payday.member.controller;

import com.won.payday.global.response.ApiResponse;
import com.won.payday.global.security.BrowserSession;
import com.won.payday.member.service.SignupAvailability;
import com.won.payday.member.service.StudentSignupAccess;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
public class SignupAvailabilityController {
    private final SignupAvailability availability;
    private final StudentSignupAccess students;

    @PostMapping("/api/v1/auth/signup/availability")
    public ApiResponse<Result> check(@Valid @RequestBody Input input, HttpServletRequest request,
                                     HttpServletResponse response) {
        BrowserSession.requireIntentIfRequested(request);
        response.setHeader("Cache-Control", "no-store");
        boolean student = students.requireIfRequested(request, response);
        return ApiResponse.ok(new Result(student ? availability.available(input.loginId(), true) : availability.available(input.loginId())));
    }

    public record Input(@NotBlank @Pattern(regexp = "[A-Z0-9]{1,10}") String loginId) {}
    public record Result(boolean available) {}
}
