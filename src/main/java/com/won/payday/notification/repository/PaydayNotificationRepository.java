package com.won.payday.notification.repository;

import com.won.payday.notification.domain.PaydayNotification;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.JpaRepository;

/** 고객 범위가 있는 데이터는 소유권 조건으로 조회한다. 실제 변경 트랜잭션은 별도 구현한다. */
public interface PaydayNotificationRepository extends JpaRepository<PaydayNotification, Long> {
    @Modifying
    @Query(value = """
            INSERT INTO payday_notification(user_id, deposit_txn_id, status, created_at)
            SELECT :owner, t.id, 'PENDING', :now
            FROM bank_transaction t JOIN bank_account a ON a.id = t.account_id
            WHERE t.id = :txnId AND a.user_id = :owner
            ON CONFLICT (deposit_txn_id) DO NOTHING
            """, nativeQuery = true)
    int insertPendingIfAbsent(@Param("owner") long owner, @Param("txnId") long txnId,
                              @Param("now") OffsetDateTime now);

    @Query("select e from PaydayNotification e where e.userId = :userId order by e.id")
    List<PaydayNotification> findAllOwnedByUserId(@Param("userId") Long userId);

    @Query("select e from PaydayNotification e where e.id = :id and e.userId = :userId")
    Optional<PaydayNotification> findOwnedById(@Param("id") Long id, @Param("userId") Long userId);
}
