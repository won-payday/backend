package com.won.payday.ai.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
@RequiredArgsConstructor
public class AnalysisSessionExpiry {
    private final JdbcTemplate jdbc;

    @Scheduled(fixedDelayString = "${payday.analysis.cleanup-delay:PT1M}", initialDelayString = "${payday.analysis.cleanup-delay:PT1M}")
    void removeExpired() {
        jdbc.update("""
                DELETE FROM analysis_session
                WHERE id IN (SELECT id FROM analysis_session
                    WHERE expires_at <= statement_timestamp()
                    ORDER BY expires_at LIMIT 500 FOR UPDATE SKIP LOCKED)
                    AND expires_at <= statement_timestamp()
                """);
        jdbc.update("""
                DELETE FROM execution_check
                WHERE id IN (SELECT id FROM execution_check
                    WHERE expires_at <= statement_timestamp()
                    ORDER BY expires_at LIMIT 500 FOR UPDATE SKIP LOCKED)
                    AND expires_at <= statement_timestamp()
                """);
    }
}
