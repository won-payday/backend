package com.won.payday.product.repository;

import com.won.payday.product.domain.FinancialProduct;
import org.springframework.data.jpa.repository.JpaRepository;

/** 공개 상품 카탈로그 조회. */
public interface FinancialProductRepository extends JpaRepository<FinancialProduct, Long> {}
