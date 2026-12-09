package com.won.payday.member.controller;

import com.won.payday.global.response.ApiResponse;
import com.won.payday.member.dto.LoginData;
import com.won.payday.member.dto.SignupInput;
import com.won.payday.member.service.SignupService;
import com.won.payday.member.service.StudentSignupAccess;
import io.swagger.v3.oas.annotations.Operation;
import com.won.payday.global.security.BrowserSession;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class SignupController {
    private final SignupService signup;
    private final StudentSignupAccess students;

    @Operation(summary = "합성 금융 체험 회원가입 (승인된 시연 환경 전용)")
    @PostMapping("/signup")
    public ApiResponse<LoginData> signup(@Valid @RequestBody SignupInput input,
            HttpServletRequest request, HttpServletResponse response) {
        BrowserSession.requireIntentIfRequested(request);
        boolean student = students.requireIfRequested(request, response);
        return ApiResponse.ok(BrowserSession.login(student ? signup.signup(input, true) : signup.signup(input), request, response));
    }
}
