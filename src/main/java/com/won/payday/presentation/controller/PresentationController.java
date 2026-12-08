package com.won.payday.presentation.controller;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.global.response.ApiResponse;
import com.won.payday.presentation.dto.PresentationDtos;
import com.won.payday.presentation.dto.PresentationDtos.*;
import com.won.payday.presentation.service.PresentationBroadcastService;
import io.swagger.v3.oas.annotations.Hidden;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** 공개 학생 경로 하나와 별도 운영자 경로. 공개 고객 OpenAPI에는 등록하지 않는다. */
@Hidden
@RestController
public final class PresentationController {
    private final PresentationBroadcastService service;
    public PresentationController(PresentationBroadcastService service){this.service=service;}

    @PostMapping("/api/v1/presentation/heartbeat")
    public ResponseEntity<ApiResponse<GuestView>> heartbeat(HttpServletRequest req){
        return response(service.heartbeat(PresentationDtos.heartbeat(body(req,4096))));
    }
    @GetMapping("/api/v1/internal/admin/presentation")
    public ResponseEntity<ApiResponse<AdminView>> status(){return response(service.status());}

    @PostMapping("/api/v1/internal/admin/presentation/preview")
    public ResponseEntity<ApiResponse<Preview>> preview(HttpServletRequest req){
        return response(service.preview(PresentationDtos.command(body(req,8192))));
    }
    @PostMapping("/api/v1/internal/admin/presentation/confirm")
    public ResponseEntity<ApiResponse<Confirm>> confirm(HttpServletRequest req){
        return response(service.confirm(PresentationDtos.confirmation(body(req,12288))));
    }
    private static byte[] body(HttpServletRequest req,int max){
        try{
            if(req.getContentType()==null||!MediaType.APPLICATION_JSON.isCompatibleWith(MediaType.parseMediaType(req.getContentType()))
                    ||req.getContentLengthLong()>max||req.getQueryString()!=null)throw invalid();
            byte[] bytes=req.getInputStream().readNBytes(max+1);
            if(bytes.length==0||bytes.length>max)throw invalid();return bytes;
        }catch(IOException|IllegalArgumentException failure){throw invalid();}
    }
    private static BusinessException invalid(){return new BusinessException(ErrorCode.INVALID_INPUT);}
    private static <T> ResponseEntity<ApiResponse<T>> response(T data){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("Referrer-Policy","no-referrer").body(ApiResponse.ok(data));
    }
}
