package com.won.payday.transaction.repository;

import com.won.payday.transaction.domain.BankTransaction;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 고객 데이터는 소유권 조건이 포함된 조회 메서드를 사용한다. */
public interface BankTransactionRepository extends JpaRepository<BankTransaction, Long> {
    @Query("""
            select e from BankTransaction e
            where e.accountRef.userId = :owner and (e.sourceRowKey = :ref or e.externalTxnId = :ref)
            """)
    List<BankTransaction> findOwnedByReference(@Param("owner") long owner, @Param("ref") String ref);

    @Query("""
            select count(e) > 0 from BankTransaction e
            where e.accountRef.userId = :owner and e.reversalOfId = :txnId
              and (e.dedupStatus is null or e.dedupStatus <> com.won.payday.global.domain.FinanceEnums.DedupStatus.DUPLICATE)
            """)
    boolean hasRelatedReversal(@Param("owner") long owner, @Param("txnId") long txnId);

    @Query("select e from BankTransaction e where e.accountRef.userId = :userId order by e.id")
    List<BankTransaction> findAllOwnedByUserId(@Param("userId") Long userId);

    @Query("select e from BankTransaction e where e.accountRef.userId = :owner and e.id in :ids")
    List<BankTransaction> findOwnedByIds(@Param("owner") long owner, @Param("ids") Collection<Long> ids);

    @Query("select e from BankTransaction e where e.id = :id and e.accountRef.userId = :userId")
    Optional<BankTransaction> findOwnedById(@Param("id") Long id, @Param("userId") Long userId);
}
