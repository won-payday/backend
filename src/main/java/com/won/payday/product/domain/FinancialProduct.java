package com.won.payday.product.domain;

import com.won.payday.global.domain.FinanceEnums.ProductSaleStatus;
import com.won.payday.global.domain.FinanceEnums.ProductType;
import com.won.payday.global.domain.FinanceEnums.VerificationStatus;
import jakarta.persistence.*;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Check;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** ERD v2.1 검토안 매핑. Entity를 REST/AI에 직접 반환하지 않는다. */
@Entity
@Table(name = "financial_product")
@Check(name = "ck_financial_product_erd_v21", constraints =
    "(product_type IN ('DEPOSIT','SAVINGS','LOAN','FUND','ETF','STOCK','BOND','OTHER'))" + " AND " +
    "(verification_status IN ('VERIFIED','PARTIAL','UNKNOWN'))" + " AND " +
    "(sale_status IN ('ON_SALE','CLOSED','UNKNOWN'))")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class FinancialProduct {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "institution_code", nullable = false, length = 64)
    private String institutionCode;

    @Column(name = "product_name", nullable = false, length = 100)
    private String productName;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "product_type", nullable = false, length = 32)
    private ProductType productType;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "sale_status", nullable = false, length = 32)
    private ProductSaleStatus saleStatus;

    @Column(name = "source_url", nullable = true, columnDefinition = "TEXT")
    private String sourceUrl;

    @Column(name = "fetched_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime fetchedAt;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "verification_status", nullable = false, length = 32)
    private VerificationStatus verificationStatus;
}
