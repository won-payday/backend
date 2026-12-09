package com.won.payday.product.domain;

import com.won.payday.global.domain.FinanceEnums.AccumulationType;
import jakarta.persistence.*;
import java.math.BigDecimal;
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
@Table(name = "product_rate_option", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"product_id", "source_system", "disclosure_month", "source_option_key"})
    })
@Check(name = "ck_product_rate_option_erd_v21", constraints =
    "(term_months > 0)" + " AND " +
    "(disclosure_month ~ '^[0-9]{4}(0[1-9]|1[0-2])$')")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ProductRateOption {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "product_id", nullable = false)
    private Long productId;

    @Column(name = "source_system", nullable = false, length = 64)
    private String sourceSystem;

    @Column(name = "source_option_key", nullable = false, length = 128)
    private String sourceOptionKey;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "disclosure_month", nullable = false, length = 6, columnDefinition = "CHAR(6)")
    private String disclosureMonth;

    @Column(name = "term_months", nullable = true)
    private Integer termMonths;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "accumulation_type", nullable = true, length = 32)
    private AccumulationType accumulationType;

    @Column(name = "rate_type", nullable = true, length = 64)
    private String rateType;

    @Column(name = "repayment_type", nullable = true, length = 64)
    private String repaymentType;

    @Column(name = "base_rate", nullable = true, precision = 12, scale = 8)
    private BigDecimal baseRate;

    @Column(name = "max_rate", nullable = true, precision = 12, scale = 8)
    private BigDecimal maxRate;

    @Column(name = "min_loan_rate", nullable = true, precision = 12, scale = 8)
    private BigDecimal minLoanRate;

    @Column(name = "max_loan_rate", nullable = true, precision = 12, scale = 8)
    private BigDecimal maxLoanRate;

    @Column(name = "source_url", nullable = true, columnDefinition = "TEXT")
    private String sourceUrl;

    @Column(name = "fetched_at", nullable = false, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime fetchedAt;

    // 식별자 필드가 쓰기 원천이며 연관관계는 읽기 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id", nullable = false, insertable = false, updatable = false)
    private FinancialProduct productRef;
}
