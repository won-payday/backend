package com.won.payday.member.controller;

import com.won.payday.global.response.ApiResponse;
import com.won.payday.global.security.CustomerPrincipal;
import com.won.payday.member.dto.EntryData;
import com.won.payday.member.dto.LoginData;
import com.won.payday.member.dto.LoginInput;
import com.won.payday.member.service.AuthService;
import com.won.payday.member.service.EntryService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class AuthController {
    private final AuthService auth;
    private final EntryService entry;

    @PostMapping("/auth/login")
    public ApiResponse<LoginData> login(@Valid @RequestBody LoginInput input) {
        return ApiResponse.ok(auth.login(input));
    }

    @GetMapping("/entry")
    public ApiResponse<EntryData> getEntry(@AuthenticationPrincipal CustomerPrincipal customer) {
        return ApiResponse.ok(entry.getEntry(customer.userId()));
    }
}
