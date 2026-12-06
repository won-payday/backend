package com.won.payday.execution.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;

/** 이미 인증·소유권 검증된 실행 참조만 오류 계약으로 반환한다. */
public final class ExecutionInProgressException extends BusinessException {
    private final String executionId;
    public ExecutionInProgressException(String executionId) {
        super(ErrorCode.EXECUTION_IN_PROGRESS);
        this.executionId=executionId;
    }
    public String executionId() { return executionId; }
}
