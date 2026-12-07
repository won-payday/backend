package com.won.payday.notification.controller;

import com.won.payday.global.response.ApiResponse;
import com.won.payday.global.security.CustomerPrincipal;
import com.won.payday.notification.dto.PushDtos.*;
import com.won.payday.notification.service.PushService;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
@SecurityRequirement(name="bearerAuth")
@RequiredArgsConstructor
public class PushController {
    private final PushService service;

    @GetMapping("/push/config")
    public ResponseEntity<ApiResponse<Config>> config(@AuthenticationPrincipal CustomerPrincipal customer) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.ok(service.config()));
    }

    @PutMapping("/push/subscriptions")
    public ResponseEntity<ApiResponse<Mutation>> subscribe(@AuthenticationPrincipal CustomerPrincipal customer,
                                                            @Valid @RequestBody Subscription request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.ok(service.subscribe(customer.userId(),request)));
    }

    @DeleteMapping("/push/subscriptions/{deviceId}")
    public ResponseEntity<ApiResponse<Mutation>> unsubscribe(@AuthenticationPrincipal CustomerPrincipal customer,
                                                             @PathVariable UUID deviceId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.ok(service.unsubscribe(customer.userId(),deviceId)));
    }

    @PostMapping("/notifications/heartbeat")
    public ResponseEntity<ApiResponse<HeartbeatResult>> heartbeat(@AuthenticationPrincipal CustomerPrincipal customer,
                                                                    @Valid @RequestBody Heartbeat request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.ok(service.heartbeat(customer.userId(),request)));
    }
}
