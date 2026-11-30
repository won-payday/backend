package com.won.payday.ai.dto;

import java.time.LocalDate;
import java.util.Map;
import java.util.Objects;

/**
 * 서버가 검증한 최초 분석 조건. API 요청 DTO가 아니다.
 * 배분 가능액은 호출자가 실제 재원과 기존 확보금을 확인한 뒤 전달한다.
 */
public record InitialAnalysisContext(
        long salaryTransactionId,
        long allocationBudget,
        long availableAllocationAmount,
        LocalDate nextPayday,
        LocalDate comparisonEndDate,
        TaxBasis taxBasis,
        ReservationEvidence reservations
) {
    public enum TaxBasis { PRE_TAX, AFTER_TAX, UNKNOWN }

    public InitialAnalysisContext {
        Objects.requireNonNull(nextPayday);
        Objects.requireNonNull(comparisonEndDate);
        Objects.requireNonNull(taxBasis);
        Objects.requireNonNull(reservations);
    }

    /**
     * DB 확정 계획 외의 기존 확보금은 검증된 자료가 있을 때만 보완한다.
     * key=해당 고객 planned_cashflow DB ID, value=확보한 원화 금액.
     * complete=false는 0원이 아니라 확인 불가를 뜻한다.
     * 모의 고객 자료를 자동으로 운영 코드에 로딩하지 않는다.
     */
    public record ReservationEvidence(boolean complete, Map<Long, Long> additionalByCashflowId) {
        public ReservationEvidence {
            additionalByCashflowId = Map.copyOf(additionalByCashflowId);
        }
        @Override
        public String toString() { return "ReservationEvidence[redacted]"; }
    }

    @Override
    public String toString() { return "InitialAnalysisContext[redacted]"; }
}

