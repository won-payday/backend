package com.won.payday.account.repository;

import com.won.payday.account.domain.SavingsBenefitProgress;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 고객 데이터는 소유권 조건이 포함된 조회 메서드를 사용한다. */
public interface SavingsBenefitProgressRepository extends JpaRepository<SavingsBenefitProgress, Long> {
    @Query("select e from SavingsBenefitProgress e where e.contractRef.userId = :userId order by e.id")
    List<SavingsBenefitProgress> findAllOwnedByUserId(@Param("userId") Long userId);

    @Query("select e from SavingsBenefitProgress e where e.id = :id and e.contractRef.userId = :userId")
    Optional<SavingsBenefitProgress> findOwnedById(@Param("id") Long id, @Param("userId") Long userId);
}
