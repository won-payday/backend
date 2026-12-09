package com.won.payday.execution.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 공유 DB의 만료된 실행 확인값만 정리한다. 소비 및 거래 접수는 별도 트랜잭션의 책임이다. */
@Component
@RequiredArgsConstructor
public class ExecutionCheckExpiry {
    private final JdbcTemplate jdbc;

    @Scheduled(fixedDelayString = "${payday.analysis.cleanup-delay:PT1M}", initialDelayString = "${payday.analysis.cleanup-delay:PT1M}")
    void removeExpired() {
        jdbc.update("""
                DELETE FROM execution_check
                WHERE id IN (SELECT id FROM execution_check
                    WHERE expires_at <= statement_timestamp()
                    ORDER BY expires_at LIMIT 500 FOR UPDATE SKIP LOCKED)
                    AND expires_at <= statement_timestamp()
                """);
    }
}
