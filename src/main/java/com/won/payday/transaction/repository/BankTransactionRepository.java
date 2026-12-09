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

    /** 해당 계좌에서 기준 거래보다 앞선 확정 월급을 최신순으로 조회한다. 첫 건이 직전 확정 월급이다. */
    @Query("""
            select e from BankTransaction e
            where e.accountRef.userId = :owner and e.accountId = :accountId and e.id <> :excludeId
              and e.transDate < :before
              and e.category = com.won.payday.global.domain.FinanceEnums.TransactionCategory.SALARY
              and e.classificationStatus = com.won.payday.global.domain.FinanceEnums.ClassificationStatus.CONFIRMED
              and e.direction = com.won.payday.global.domain.FinanceEnums.TransactionDirection.IN
              and e.dedupStatus = com.won.payday.global.domain.FinanceEnums.DedupStatus.CONFIRMED
              and e.reversalOfId is null
            order by e.transDate desc, e.id desc
            """)
    List<BankTransaction> findPreviousConfirmedSalaries(@Param("owner") long owner,
            @Param("accountId") long accountId, @Param("excludeId") long excludeId,
            @Param("before") java.time.LocalDate before, org.springframework.data.domain.Pageable page);

    @Query("select e from BankTransaction e where e.accountRef.userId = :userId order by e.id")
    List<BankTransaction> findAllOwnedByUserId(@Param("userId") Long userId);

    @Query("select e from BankTransaction e where e.accountRef.userId = :owner and e.id in :ids")
    List<BankTransaction> findOwnedByIds(@Param("owner") long owner, @Param("ids") Collection<Long> ids);

    @Query("select e from BankTransaction e where e.id = :id and e.accountRef.userId = :userId")
    Optional<BankTransaction> findOwnedById(@Param("id") Long id, @Param("userId") Long userId);
}
