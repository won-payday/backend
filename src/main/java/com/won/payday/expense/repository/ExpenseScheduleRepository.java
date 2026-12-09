package com.won.payday.expense.repository;

import com.won.payday.expense.domain.ExpenseSchedule;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 고객 데이터는 소유권 조건이 포함된 조회 메서드를 사용한다. */
public interface ExpenseScheduleRepository extends JpaRepository<ExpenseSchedule, Long> {
    @Query("select e from ExpenseSchedule e where e.userId = :userId order by e.id")
    List<ExpenseSchedule> findAllOwnedByUserId(@Param("userId") Long userId);

    @Query("select e from ExpenseSchedule e where e.id = :id and e.userId = :userId")
    Optional<ExpenseSchedule> findOwnedById(@Param("id") Long id, @Param("userId") Long userId);
}
