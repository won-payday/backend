package com.won.payday.admin.controller;

import com.won.payday.admin.dto.AdminDtos.*;
import com.won.payday.admin.service.AdminPayrollService;
import com.won.payday.global.response.ApiResponse;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** 내부 운영 경로. SecurityConfig는 명시된 네 경로에만 운영자 역할을 허용한다. */
@Hidden
@RestController
@RequestMapping("/api/v1/internal/admin")
@RequiredArgsConstructor
public class AdminController {
    private final AdminPayrollService service;

    @GetMapping("/session")
    public ResponseEntity<ApiResponse<Session>> session() { return response(service.session()); }

    @GetMapping("/users")
    public ResponseEntity<ApiResponse<UserPage>> users(@RequestParam(required=false) String cursor,
                                                        @RequestParam(defaultValue="30") int size) {
        return response(service.users(cursor,size));
    }

    @PostMapping("/payroll/preview")
    public ResponseEntity<ApiResponse<Preview>> preview(@Valid @RequestBody PreviewInput request) {
        return response(service.preview(request));
    }

    @PostMapping("/payroll/confirm")
    public ResponseEntity<ApiResponse<BatchResult>> confirm(@Valid @RequestBody ConfirmInput request) {
        return response(service.confirm(request.ticket()));
    }

    private static <T> ResponseEntity<ApiResponse<T>> response(T data) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.ok(data));
    }
}
