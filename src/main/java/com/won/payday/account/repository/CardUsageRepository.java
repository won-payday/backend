package com.won.payday.account.repository;

import com.won.payday.account.domain.CardUsage;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 고객 데이터는 소유권 조건이 포함된 조회 메서드를 사용한다. */
public interface CardUsageRepository extends JpaRepository<CardUsage, Long> {
    @Query("select e from CardUsage e where e.cardRef.userId = :userId order by e.id")
    List<CardUsage> findAllOwnedByUserId(@Param("userId") Long userId);

    @Query("select e from CardUsage e where e.id = :id and e.cardRef.userId = :userId")
    Optional<CardUsage> findOwnedById(@Param("id") Long id, @Param("userId") Long userId);
}
