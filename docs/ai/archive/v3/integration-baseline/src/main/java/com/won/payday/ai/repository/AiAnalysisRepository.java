package com.won.payday.ai.repository;

import com.won.payday.ai.domain.AiAnalysis;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 고객 데이터는 소유권 조건이 포함된 조회 메서드를 사용한다. */
public interface AiAnalysisRepository extends JpaRepository<AiAnalysis, Long> {
    @Query("select e from AiAnalysis e where e.runRef.planRef.userId = :userId order by e.id")
    List<AiAnalysis> findAllOwnedByUserId(@Param("userId") Long userId);

    @Query("select e from AiAnalysis e where e.id = :id and e.runRef.planRef.userId = :userId")
    Optional<AiAnalysis> findOwnedById(@Param("id") Long id, @Param("userId") Long userId);
}
