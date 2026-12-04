package com.won.payday.account.repository;

import com.won.payday.account.domain.LoanRepaymentQuote;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 고객 데이터는 소유권 조건이 포함된 조회 메서드를 사용한다. */
public interface LoanRepaymentQuoteRepository extends JpaRepository<LoanRepaymentQuote, Long> {
    @Query("select e from LoanRepaymentQuote e where e.loanRef.userId = :userId order by e.id")
    List<LoanRepaymentQuote> findAllOwnedByUserId(@Param("userId") Long userId);

    @Query("select e from LoanRepaymentQuote e where e.loanRef.userId = :owner and e.loanId = :loanId order by e.id")
    List<LoanRepaymentQuote> findOwnedByLoanId(@Param("owner") long owner, @Param("loanId") long loanId);

    @Query("select e from LoanRepaymentQuote e where e.id = :id and e.loanRef.userId = :userId")
    Optional<LoanRepaymentQuote> findOwnedById(@Param("id") Long id, @Param("userId") Long userId);
}
