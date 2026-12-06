package com.won.payday.execution.dto;

import com.won.payday.global.domain.WonAmount;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.math.BigInteger;
import java.util.Map;
import java.util.Set;

/** 금액의 소수점/문자열 변환과 미확인 요청을 허용하지 않는다. */
public record ExecutionRequest(String approvalId,long planVersion,String checkRef,long requestedKrw) {
    public static ExecutionRequest fromJson(Map<String,Object> body) {
        if(body==null||!body.keySet().equals(Set.of("approvalId","planVersion","checkRef","requestedKrw","confirmed"))
                ||!Boolean.TRUE.equals(body.get("confirmed")))throw invalid();
        String token=ref(body.get("checkRef"));
        if(!token.matches("[A-Za-z0-9_-]{43}"))throw invalid();
        return new ExecutionRequest(ref(body.get("approvalId")),integer(body.get("planVersion"),Integer.MAX_VALUE),
                token,integer(body.get("requestedKrw"),WonAmount.MAX_KRW));
    }
    private static String ref(Object v) {
        if(!(v instanceof String s)||s.isBlank()||s.length()>128)throw invalid();
        return s;
    }
    private static long integer(Object v,long max) {
        if(!(v instanceof Integer||v instanceof Long||v instanceof BigInteger||v instanceof Short||v instanceof Byte))throw invalid();
        try { long n=new BigInteger(v.toString()).longValueExact(); if(n<1||n>max)throw invalid(); return n; }
        catch(ArithmeticException ex){throw invalid();}
    }
    private static BusinessException invalid(){return new BusinessException(ErrorCode.INVALID_INPUT);}
    @Override public String toString(){return "ExecutionRequest[redacted]";}
}
