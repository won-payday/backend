package com.won.payday.transaction.repository;

import com.won.payday.transaction.domain.AutoTransfer;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 고객 데이터는 소유권 조건이 포함된 조회 메서드를 사용한다. */
public interface AutoTransferRepository extends JpaRepository<AutoTransfer, Long> {
    @Query("select e from AutoTransfer e where e.sourceAccountRef.userId = :userId order by e.id")
    List<AutoTransfer> findAllOwnedByUserId(@Param("userId") Long userId);

    @Query("select e from AutoTransfer e where e.id = :id and e.sourceAccountRef.userId = :userId")
    Optional<AutoTransfer> findOwnedById(@Param("id") Long id, @Param("userId") Long userId);
}
