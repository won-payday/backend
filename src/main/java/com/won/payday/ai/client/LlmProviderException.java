package com.won.payday.ai.client;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.util.Set;

/** 두 OpenAI 호환 공급자의 안전한 내부 장애 분류. 원본 예외/메시지/요청을 보관하지 않는다. */
public final class LlmProviderException extends BusinessException {
    private static final Set<Integer> TRANSIENT = Set.of(408,429,500,502,503,504);
    private final Integer httpStatus;
    private final boolean timedOut;

    public LlmProviderException(Integer httpStatus,boolean timedOut) {
        super(ErrorCode.AI_CALL_FAILED);
        this.httpStatus=httpStatus!=null&&httpStatus>=100&&httpStatus<=599?httpStatus:null;
        this.timedOut=timedOut;
    }

    public Integer httpStatus() { return httpStatus; }

    public boolean retryable() {
        // 명시된 영구 HTTP 오류는 중첩 timeout이 있어도 우선한다. 미확인 예외는 재전송하지 않는다.
        return httpStatus==null?timedOut:TRANSIENT.contains(httpStatus);
    }
}
