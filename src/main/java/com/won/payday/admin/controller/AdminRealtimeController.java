package com.won.payday.admin.controller;

import com.won.payday.admin.service.AdminRealtimeService;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.response.ApiResponse;
import io.swagger.v3.oas.annotations.Hidden;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** 기존 관리자 인증 경계의 읽기 전용 변경 신호. */
@Hidden
@RestController
@RequestMapping("/api/v1/internal/admin")
@RequiredArgsConstructor
public class AdminRealtimeController {
    private final AdminRealtimeService realtime;

    @GetMapping("/events")
    public ResponseEntity<SseEmitter> events(){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header("X-Accel-Buffering","no").contentType(MediaType.TEXT_EVENT_STREAM)
                .body(realtime.subscribe());
    }

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiResponse<Void>> unavailable(BusinessException failure){
        var code=failure.getErrorCode();
        return ResponseEntity.status(code.getStatus()).cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_JSON).body(ApiResponse.fail(code));
    }
}
