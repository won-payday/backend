package com.won.payday.execution.repository;

import com.won.payday.execution.domain.ExecutionCheck;
import java.util.UUID;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.JpaRepository;

/** 고객 범위가 있는 데이터는 소유권 조건으로 조회한다. 실제 변경 트랜잭션은 별도 구현한다. */
public interface ExecutionCheckRepository extends JpaRepository<ExecutionCheck, UUID> {
    @Query("select e from ExecutionCheck e where e.planRef.userId = :userId order by e.id")
    List<ExecutionCheck> findAllOwnedByUserId(@Param("userId") Long userId);

    @Query("select e from ExecutionCheck e where e.id = :id and e.planRef.userId = :userId")
    Optional<ExecutionCheck> findOwnedById(@Param("id") UUID id, @Param("userId") Long userId);

    @org.springframework.data.jpa.repository.Modifying(flushAutomatically=true)
    @Query("delete from ExecutionCheck e where e.planId in (select p.id from AllocationPlan p where p.id=:planId and p.userId=:owner)")
    int deleteOwnedForPlan(@Param("owner") long owner,@Param("planId") long planId);

    @org.springframework.data.jpa.repository.Modifying(flushAutomatically=true)
    @Query("delete from ExecutionCheck e where e.itemId=:itemId and e.planId in (select p.id from AllocationPlan p where p.id=:planId and p.userId=:owner)")
    int deleteOwnedForItem(@Param("owner") long owner,@Param("planId") long planId,@Param("itemId") long itemId);
}
