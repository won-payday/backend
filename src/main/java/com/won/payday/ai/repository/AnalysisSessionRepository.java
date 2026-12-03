package com.won.payday.ai.repository;

import com.won.payday.ai.domain.AnalysisSession;
import java.util.UUID;
import java.util.List;
import java.util.Optional;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.JpaRepository;

/** 고객 범위가 있는 데이터는 소유권 조건으로 조회한다. */
public interface AnalysisSessionRepository extends JpaRepository<AnalysisSession, UUID> {
    @Query("select e from AnalysisSession e where e.userId = :userId order by e.id")
    List<AnalysisSession> findAllOwnedByUserId(@Param("userId") Long userId);

    @Query("select e from AnalysisSession e where e.id = :id and e.userId = :userId")
    Optional<AnalysisSession> findOwnedById(@Param("id") UUID id, @Param("userId") Long userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from AnalysisSession e where e.id = :id and e.userId = :userId")
    Optional<AnalysisSession> lockOwnedById(@Param("id") UUID id, @Param("userId") Long userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from AnalysisSession e where e.depositTxnId = :deposit and e.userId = :userId")
    Optional<AnalysisSession> lockOwnedByDeposit(@Param("deposit") long deposit, @Param("userId") long userId);
}
