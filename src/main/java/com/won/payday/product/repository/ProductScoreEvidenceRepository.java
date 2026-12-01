package com.won.payday.product.repository;

import com.won.payday.product.domain.ProductScoreEvidence;
import org.springframework.data.jpa.repository.JpaRepository;

/** 고객 범위가 있는 데이터는 소유권 조건으로 조회한다. 실제 변경 트랜잭션은 별도 구현한다. */
public interface ProductScoreEvidenceRepository extends JpaRepository<ProductScoreEvidence, Long> {
}
