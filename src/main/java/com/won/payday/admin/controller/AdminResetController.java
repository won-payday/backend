package com.won.payday.admin.controller;

import com.won.payday.admin.dto.AdminDtos.PreviewInput;
import com.won.payday.admin.dto.AdminResetDtos.*;
import com.won.payday.admin.service.AdminResetService;
import com.won.payday.global.response.ApiResponse;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@Hidden
@RestController
@RequestMapping("/api/v1/internal/admin/reset")
@RequiredArgsConstructor
public class AdminResetController {
    private final AdminResetService service;
    @GetMapping("/users")
    public ResponseEntity<ApiResponse<Roster>> users(@RequestParam(required=false) String cursor,
            @RequestParam(defaultValue="50") int size){return response(service.users(cursor,size));}
    @PostMapping("/preview")
    public ResponseEntity<ApiResponse<Preview>> preview(@Valid @RequestBody PreviewInput input){return response(service.preview(input));}
    @PostMapping("/confirm")
    public ResponseEntity<ApiResponse<Result>> confirm(@Valid @RequestBody ConfirmInput input){return response(service.confirm(input));}
    private static <T> ResponseEntity<ApiResponse<T>> response(T data){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.ok(data));
    }
}
