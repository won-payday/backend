package com.won.payday.mydata.repository;

import com.won.payday.mydata.domain.FinanceAccessRequest;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** 요청/조회 ID는 인증 고객과 작업 종류를 반드시 함께 조회한다. */
public interface FinanceAccessRequestRepository extends JpaRepository<FinanceAccessRequest, Long> {
    Optional<FinanceAccessRequest> findByUserIdAndOperationAndRequestKeyHash(Long userId, String operation, String keyHash);
    Optional<FinanceAccessRequest> findByUserIdAndOperationAndRequestRef(Long userId, String operation, UUID ref);
    Optional<FinanceAccessRequest> findFirstByUserIdAndOperationAndInstitutionCodeOrderByIdDesc(
            Long userId, String operation, String institutionCode);
    Optional<FinanceAccessRequest> findFirstByUserIdAndOperationOrderByIdDesc(Long userId, String operation);
}
