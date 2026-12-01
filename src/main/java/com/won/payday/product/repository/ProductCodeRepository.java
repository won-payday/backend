package com.won.payday.product.repository;

import com.won.payday.product.domain.ProductCode;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

/** 공개 상품 카탈로그 조회. */
public interface ProductCodeRepository extends JpaRepository<ProductCode, Long> {
    List<ProductCode> findAllByProductIdOrderByIdAsc(Long productId);
}
