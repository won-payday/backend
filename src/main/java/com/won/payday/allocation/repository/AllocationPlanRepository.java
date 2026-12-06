package com.won.payday.allocation.repository;

import com.won.payday.allocation.domain.AllocationPlan;
import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 고객 데이터는 소유권 조건이 포함된 조회 메서드를 사용한다. */
public interface AllocationPlanRepository extends JpaRepository<AllocationPlan, Long> {
    Optional<AllocationPlan> findByDepositTxnIdAndUserId(long depositTxnId, long userId);

    Optional<AllocationPlan> findByAppliedSessionIdAndUserId(java.util.UUID appliedSessionId, long userId);

    interface CursorKey {
        Long getId();
        Long getDepositTxnId();
        LocalDate getThisPayday();
    }

    @Query("""
            select e.id as id, e.depositTxnId as depositTxnId, e.thisPayday as thisPayday
            from AllocationPlan e where e.userId = :owner
            """)
    List<CursorKey> findOwnedCursorKeys(@Param("owner") long owner);

    @Query("select e from AllocationPlan e where e.userId = :owner order by e.thisPayday desc, e.id desc")
    List<AllocationPlan> findOwnedHistoryPage(@Param("owner") long owner, Pageable pageable);

    @Query("""
            select e from AllocationPlan e where e.userId = :owner
            and (e.thisPayday < :day or (e.thisPayday = :day and e.id < :id))
            order by e.thisPayday desc, e.id desc
            """)
    List<AllocationPlan> findOwnedHistoryPageAfter(@Param("owner") long owner, @Param("day") LocalDate day,
                                                   @Param("id") long id, Pageable pageable);

    @Query("select e from AllocationPlan e where e.userId = :userId order by e.id")
    List<AllocationPlan> findAllOwnedByUserId(@Param("userId") Long userId);

    @Query("select e from AllocationPlan e where e.id = :id and e.userId = :userId")
    Optional<AllocationPlan> findOwnedById(@Param("id") Long id, @Param("userId") Long userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from AllocationPlan e where e.id = :id and e.userId = :owner")
    Optional<AllocationPlan> lockOwnedById(@Param("id") long id,@Param("owner") long owner);
}
