package com.won.payday.ai.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.time.OffsetDateTime;
import org.springframework.jdbc.core.JdbcTemplate;

/** 금융 조회의 기준시각은 고정하되 모의 견적의 만료는 현재 업무 시각으로 검사한다. */
final class AnalysisQuoteFreshness {
    private AnalysisQuoteFreshness() {}

    // 같은 대출/날짜/원금의 조회 시점 최신 단일 견적만 대상으로 삼는다.
    // 이미 조회 시점에 만료/미확인된 견적, 과거 실행일, 타 고객 및 최신 견적에
    // 밀린 과거 견적은 공통 자료의 새 만료 원인으로 간주하지 않는다.
    static boolean expired(JdbcTemplate jdbc, long owner, OffsetDateTime asOf, OffsetDateTime now) {
        if (asOf == null) return false;
        if (now == null || now.isBefore(asOf)) return true;
        Boolean expired = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM loan_repayment_quote q
                    JOIN loan l ON l.id = q.loan_id
                    WHERE l.user_id = ?
                      AND q.quote_as_of <= ?
                      AND q.quote_valid_until > ?
                      AND q.quote_valid_until <= ?
                      AND q.execution_date >= ?
                      AND q.quote_source = 'MOCK_BANK'
                      AND q.verification_status = 'MOCK_CONFIRMED'
                      AND NOT EXISTS (
                          SELECT 1 FROM loan_repayment_quote other
                          WHERE other.loan_id = q.loan_id
                            AND other.execution_date = q.execution_date
                            AND other.principal_amount = q.principal_amount
                            AND other.id <> q.id
                            AND other.quote_as_of >= q.quote_as_of
                            AND other.quote_as_of <= ?
                      )
                )
                """, Boolean.class, owner, asOf, asOf, now,
                asOf.atZoneSameInstant(AnalysisWorkflow.SEOUL).toLocalDate(), asOf);
        if (expired == null) throw new IllegalStateException("분석 견적 유효기간 조회 결과 누락");
        return expired;
    }

    static void requireFresh(JdbcTemplate jdbc, long owner, OffsetDateTime asOf, OffsetDateTime now) {
        if (expired(jdbc, owner, asOf, now)) throw new BusinessException(ErrorCode.STALE_VERSION);
    }
}
