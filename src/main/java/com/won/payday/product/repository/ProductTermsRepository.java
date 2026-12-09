package com.won.payday.product.repository;

import com.won.payday.product.domain.ProductTerms;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

/** 공개 상품 카탈로그 조회. */
public interface ProductTermsRepository extends JpaRepository<ProductTerms, Long> {
    List<ProductTerms> findAllByProductIdOrderByIdAsc(Long productId);
}
