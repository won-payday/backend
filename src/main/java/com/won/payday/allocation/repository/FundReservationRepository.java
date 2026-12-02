package com.won.payday.allocation.repository;

import com.won.payday.allocation.domain.FundReservation;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.JpaRepository;

/** 고객 범위가 있는 데이터는 소유권 조건으로 조회한다. 실제 변경 트랜잭션은 별도 구현한다. */
public interface FundReservationRepository extends JpaRepository<FundReservation, Long> {
    List<FundReservation> findByUserIdAndAccountId(long userId, long accountId);

    @Query("select e from FundReservation e where e.userId = :userId order by e.id")
    List<FundReservation> findAllOwnedByUserId(@Param("userId") Long userId);

    @Query("select e from FundReservation e where e.id = :id and e.userId = :userId")
    Optional<FundReservation> findOwnedById(@Param("id") Long id, @Param("userId") Long userId);
}
