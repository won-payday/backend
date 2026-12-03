package com.won.payday.payday.repository;

import com.won.payday.payday.domain.PayrollEventReceipt;
import java.time.OffsetDateTime;
import java.util.Optional;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

public interface PayrollEventReceiptRepository extends Repository<PayrollEventReceipt, Long> {
    Optional<PayrollEventReceipt> findByEventKeyHash(String eventKeyHash);

    @Modifying
    @Query(value = """
            INSERT INTO payroll_event_receipt(event_key_hash, request_fingerprint, match_state, salary_ref, created_at)
            VALUES (:eventKeyHash, :fingerprint, :state, :salaryRef, :now)
            ON CONFLICT (event_key_hash) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(@Param("eventKeyHash") String eventKeyHash, @Param("fingerprint") String fingerprint,
                       @Param("state") String state, @Param("salaryRef") String salaryRef,
                       @Param("now") OffsetDateTime now);
}
