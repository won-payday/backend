package com.won.payday.global.response;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 실패 응답의 error 필드입니다. code는 프론트가 분기할 때 쓰는 고정 문자열입니다.
 */
public record ErrorResponse(String code, String message,
        @JsonInclude(JsonInclude.Include.NON_NULL) String executionId) {
    public ErrorResponse(String code,String message) { this(code,message,null); }
}
