package com.won.payday.global.exception;

import com.won.payday.execution.service.ExecutionInProgressException;
import com.won.payday.global.response.ApiResponse;
import com.won.payday.global.response.ErrorResponse;
import java.util.Arrays;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * 예외를 공통 응답 형식으로 바꿉니다. 로그에 개인정보·토큰을 남기지 않습니다.
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiResponse<Void>> handleBusiness(BusinessException e) {
        ErrorCode errorCode = e.getErrorCode();
        var response = ResponseEntity.status(errorCode.getStatus());
        if (errorCode.getStatus() == HttpStatus.UNAUTHORIZED) {
            response.header(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        }
        if(e instanceof ExecutionInProgressException pending)
            return response.body(new ApiResponse<>(false,null,new ErrorResponse(
                    errorCode.getCode(),errorCode.getMessage(),pending.executionId())));
        return response.body(ApiResponse.fail(errorCode, e.getMessage()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleValidation(MethodArgumentNotValidException e) {
        String message = e.getBindingResult().getFieldErrors().stream()
                .findFirst()
                .map(error -> error.getField() + ": " + error.getDefaultMessage())
                .orElse(ErrorCode.INVALID_INPUT.getMessage());
        return ResponseEntity.status(ErrorCode.INVALID_INPUT.getStatus())
                .body(ApiResponse.fail(ErrorCode.INVALID_INPUT, message));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
            MissingRequestHeaderException.class})
    public ResponseEntity<ApiResponse<Void>> handleMalformedRequest() {
        return failure(ErrorCode.INVALID_INPUT);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound() {
        return failure(ErrorCode.NOT_FOUND);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleUnexpected(Exception e) {
        // 예외 메시지·원인·전체 스택은 입력값, SQL, 인증 정보를 포함할 수 있다.
        // 코드 위치만 최대 5개 남겨 내부 오류를 추적하되 Throwable 자체는 로거에 전달하지 않는다.
        String locations = Arrays.stream(e.getStackTrace())
                .limit(5)
                .map(frame -> frame.getClassName() + "#" + frame.getMethodName() + ":" + frame.getLineNumber())
                .collect(Collectors.joining(" <- "));
        log.error("처리되지 않은 예외 유형: {}, 발생 위치: {}",
                e.getClass().getName(), locations.isEmpty() ? "확인 불가" : locations);
        return failure(ErrorCode.INTERNAL_ERROR);
    }
    private ResponseEntity<ApiResponse<Void>> failure(ErrorCode code) {
        return ResponseEntity.status(code.getStatus()).body(ApiResponse.fail(code));
    }
}
