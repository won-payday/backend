package com.won.payday.allocation.repository;

import com.won.payday.allocation.domain.AllocationItem;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 고객 데이터는 소유권 조건이 포함된 조회 메서드를 사용한다. */
public interface AllocationItemRepository extends JpaRepository<AllocationItem, Long> {
    @Query("select e from AllocationItem e where e.planRef.userId = :userId order by e.id")
    List<AllocationItem> findAllOwnedByUserId(@Param("userId") Long userId);

    @Query("select e from AllocationItem e where e.id = :id and e.planRef.userId = :userId")
    Optional<AllocationItem> findOwnedById(@Param("id") Long id, @Param("userId") Long userId);
}
