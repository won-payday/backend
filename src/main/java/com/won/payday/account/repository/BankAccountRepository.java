package com.won.payday.account.repository;

import com.won.payday.account.domain.BankAccount;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 고객 데이터는 소유권 조건이 포함된 조회 메서드를 사용한다. */
public interface BankAccountRepository extends JpaRepository<BankAccount, Long> {
    // 기관 인증 이벤트에서 모의 은행 원천 키로 고객을 찾는다. 중복 후보는 호출부에서 보류한다.
    List<BankAccount> findByInstitutionCodeAndSourceAccountKey(String institutionCode, String sourceAccountKey);

    @Query("select e from BankAccount e where e.userId = :userId order by e.id")
    List<BankAccount> findAllOwnedByUserId(@Param("userId") Long userId);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from BankAccount e where e.userId = :userId order by e.id")
    List<BankAccount> lockAllOwnedByUserId(@Param("userId") Long userId);

    @Query("select e from BankAccount e where e.id = :id and e.userId = :userId")
    Optional<BankAccount> findOwnedById(@Param("id") Long id, @Param("userId") Long userId);

    /** 관리자 지급 승인과 동일한 소유자별 입금 전 모의 약정 표지. 지급 이후에도 유지된다. */
    @Query(value = """
            SELECT EXISTS(SELECT 1 FROM public.product_terms t
                WHERE t.terms_version LIKE '%-PRECREDIT-V1-20261210'
                  AND t.rules_json->>'source'='MOCK_CONTRACT'
                  AND (EXISTS(SELECT 1 FROM public.loan l WHERE l.user_id=:owner AND l.applied_terms_id=t.id)
                    OR EXISTS(SELECT 1 FROM public.savings_contract s WHERE s.user_id=:owner AND s.applied_terms_id=t.id)))
            """, nativeQuery = true)
    boolean hasPresentationPreCreditTerms(@Param("owner") Long owner);
}
