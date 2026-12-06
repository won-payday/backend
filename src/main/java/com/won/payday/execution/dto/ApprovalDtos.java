package com.won.payday.execution.dto;

import com.won.payday.dashboard.dto.DashboardDtos.Line;
import com.won.payday.dashboard.dto.DashboardDtos.QuoteView;
import com.won.payday.global.domain.WonAmount;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.math.BigInteger;
import java.time.OffsetDateTime;
import java.util.*;

/** 기존 API-21/29 계약의 엄격한 정수·필수 필드 검증. */
public final class ApprovalDtos {
    private ApprovalDtos() {}
    public record ConfirmedQuote(String lineId, String quoteRef) {}
    public record Approve(long planVersion, List<ConfirmedQuote> confirmedQuotes) {
        public static Approve fromJson(Map<String,Object> body) {
            if (body == null || !body.keySet().equals(Set.of("planVersion","confirmed","confirmedQuotes"))
                    || !Boolean.TRUE.equals(body.get("confirmed"))
                    || !(body.get("confirmedQuotes") instanceof List<?> values)) throw invalid();
            var quotes = new ArrayList<ConfirmedQuote>();
            var seen = new HashSet<String>();
            for (Object value : values) {
                if (!(value instanceof Map<?,?> q) || !q.keySet().equals(Set.of("lineId","quoteRef"))) throw invalid();
                String line = ref(q.get("lineId"));
                if (!seen.add(line)) throw invalid();
                quotes.add(new ConfirmedQuote(line, ref(q.get("quoteRef"))));
            }
            quotes.sort(Comparator.comparing(ConfirmedQuote::lineId));
            return new Approve(integer(body.get("planVersion"),Integer.MAX_VALUE), List.copyOf(quotes));
        }
    }
    public record Approval(String planId,long planVersion,String approvalId,List<Line> items) {}
    public record ApprovalResult(Approval approval,boolean replayed) {}
    public record CheckInput(String approvalId,long planVersion,long requestedKrw,Long requestedPrincipalKrw) {
        public static CheckInput fromJson(Map<String,Object> body) {
            if (body == null || !body.keySet().containsAll(Set.of("approvalId","planVersion","requestedKrw"))
                    || !Set.of("approvalId","planVersion","requestedKrw","requestedPrincipalKrw").containsAll(body.keySet())) throw invalid();
            return new CheckInput(ref(body.get("approvalId")),integer(body.get("planVersion"),Integer.MAX_VALUE),
                    integer(body.get("requestedKrw"),WonAmount.MAX_KRW),
                    body.containsKey("requestedPrincipalKrw") ? integer(body.get("requestedPrincipalKrw"),WonAmount.MAX_KRW) : null);
        }
    }
    public record Issue(String code,String message,boolean retryable) {}
    public record ExecutionCheckData(String checkRef,String status,String lineId,String approvalId,long planVersion,
            long requestedKrw,long remainingKrw,Long currentlyExecutableKrw,Long availableKrw,QuoteView quote,
            OffsetDateTime checkedAt,OffsetDateTime expiresAt,boolean requiresReapproval,List<Issue> issues,
            String existingExecutionId) {
        @Override public String toString() { return "ExecutionCheckData[redacted]"; }
    }
    private static long integer(Object value,long max) {
        if (!(value instanceof Integer || value instanceof Long || value instanceof BigInteger
                || value instanceof Short || value instanceof Byte)) throw invalid();
        try {
            long n=new BigInteger(value.toString()).longValueExact();
            if(n<1 || n>max)throw invalid();
            return n;
        } catch (ArithmeticException e) { throw invalid(); }
    }
    private static String ref(Object value) {
        if (!(value instanceof String s) || s.isBlank() || s.length()>128) throw invalid();
        return s;
    }
    private static BusinessException invalid() { return new BusinessException(ErrorCode.INVALID_INPUT); }
}
