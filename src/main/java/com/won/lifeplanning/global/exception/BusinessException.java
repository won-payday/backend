package com.won.lifeplanning.global.exception;

import lombok.Getter;

/**
 * 업무 규칙 위반을 알리는 예외입니다. 서비스에서 throw new BusinessException(ErrorCode.X) 형태로 씁니다.
 */
@Getter
public class BusinessException extends RuntimeException {

    private final ErrorCode errorCode;

    public BusinessException(ErrorCode errorCode) {
        super(errorCode.getMessage());
        this.errorCode = errorCode;
    }

    public BusinessException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }
}
