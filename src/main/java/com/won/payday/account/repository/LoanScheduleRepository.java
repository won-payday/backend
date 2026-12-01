package com.won.payday.account.repository;

import com.won.payday.account.domain.LoanSchedule;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 고객 데이터는 소유권 조건이 포함된 조회 메서드를 사용한다. */
public interface LoanScheduleRepository extends JpaRepository<LoanSchedule, Long> {
    @Query("select e from LoanSchedule e where e.loanRef.userId = :userId order by e.id")
    List<LoanSchedule> findAllOwnedByUserId(@Param("userId") Long userId);

    @Query("select e from LoanSchedule e where e.id = :id and e.loanRef.userId = :userId")
    Optional<LoanSchedule> findOwnedById(@Param("id") Long id, @Param("userId") Long userId);
}
