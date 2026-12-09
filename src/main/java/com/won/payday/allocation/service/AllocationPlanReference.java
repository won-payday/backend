package com.won.payday.allocation.service;

import com.won.payday.allocation.domain.AllocationPlan;
import com.won.payday.account.domain.LoanRepaymentQuote;
import com.won.payday.expense.service.SetupReferences;
import com.won.payday.mydata.service.MockSourceReplay;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;

/** 영구 계획 API들이 공유하는 불투명 참조. 조회 시 고객 소유권은 별도로 검증한다. */
public final class AllocationPlanReference {
    private AllocationPlanReference() {}

    public static boolean isPlanRef(String value) {
        return value != null && value.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    }

    // #57/#92도 동일한 영구 항목·실행 참조를 재사용한다.
    public static String line(long owner, long id) {
        return SetupReferences.ref(owner, "allocation-item", id);
    }

    public static String execution(long owner, long id) {
        return SetupReferences.ref(owner, "allocation-execution", id);
    }

    // 고객이 확인한 견적의 금융 조건이 달라지면 참조도 달라진다.
    public static String quote(long owner, LoanRepaymentQuote q) {
        var fields = java.util.Arrays.asList(owner, q.getId(), q.getLoanId(), q.getExecutionDate(),
                q.getPrincipalAmount(), q.getPrepaymentFeeAmount(), q.getAccruedInterestAmount(),
                q.getSettlementInterestAmount(), q.getOtherSettlementAmount(), q.getTotalDebitAmount(),
                q.getQuoteAsOf() == null ? null : q.getQuoteAsOf().toInstant(),
                q.getQuoteValidUntil() == null ? null : q.getQuoteValidUntil().toInstant(),
                q.getQuoteSource(), q.getVerificationStatus());
        return "allocation-quote_" + MockSourceReplay.sha256(fields.stream()
                .map(v -> Objects.toString(v, "null")).collect(java.util.stream.Collectors.joining("|")));
    }

    public static String of(AllocationPlan plan) {
        return of(plan.getId(), plan.getDepositTxnId());
    }

    public static String of(long id, long depositTxnId) {
        String stableKey = "allocation-plan:v1:" + id + ":" + depositTxnId;
        return UUID.nameUUIDFromBytes(stableKey.getBytes(StandardCharsets.UTF_8)).toString();
    }
}
