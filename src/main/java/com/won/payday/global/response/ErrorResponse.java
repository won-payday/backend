package com.won.payday.global.response;

/**
 * 실패 응답의 error 필드입니다. code는 프론트가 분기할 때 쓰는 고정 문자열입니다.
 */
public record ErrorResponse(String code, String message,
        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) String executionId) {
    public ErrorResponse(String code,String message) { this(code,message,null); }
}
