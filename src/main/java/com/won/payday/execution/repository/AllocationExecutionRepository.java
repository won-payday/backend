package com.won.payday.execution.repository;

import com.won.payday.execution.domain.AllocationExecution;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 고객 데이터는 소유권 조건이 포함된 조회 메서드를 사용한다. */
public interface AllocationExecutionRepository extends JpaRepository<AllocationExecution, Long> {
    @Query("select e from AllocationExecution e where e.itemRef.planRef.userId = :userId order by e.id")
    List<AllocationExecution> findAllOwnedByUserId(@Param("userId") Long userId);

    @Query("select e from AllocationExecution e where e.itemRef.planRef.userId = :owner and e.planId in :planIds")
    List<AllocationExecution> findOwnedByPlanIds(@Param("owner") long owner, @Param("planIds") Collection<Long> planIds);

    @Query("select count(e) > 0 from AllocationExecution e where e.itemRef.planRef.userId = :owner")
    boolean hasOwnedExecution(@Param("owner") long owner);

    @Query("select e from AllocationExecution e where e.id = :id and e.itemRef.planRef.userId = :userId")
    Optional<AllocationExecution> findOwnedById(@Param("id") Long id, @Param("userId") Long userId);
}
