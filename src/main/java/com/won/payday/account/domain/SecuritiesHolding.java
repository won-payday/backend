package com.won.payday.account.domain;

import com.won.payday.global.domain.FinanceEnums.AssetClass;
import com.won.payday.mydata.domain.FinanceSync;
import com.won.payday.product.domain.ProductTerms;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Check;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** ERD v2.0 검토안 매핑. API/AI에 Entity를 직접 노출하지 않는다. */
@Entity
@Table(name = "securities_holding", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"account_id", "source_holding_key"})
    })
@Check(name = "ck_securities_holding_erd_v2", constraints =
    "(asset_class IN ('STABLE', 'RISK', 'UNKNOWN'))")
@Getter
@Setter
@NoArgsConstructor
public class SecuritiesHolding {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "account_id", nullable = false)
    private Long accountId;

    @Column(name = "sync_id", nullable = false)
    private Long syncId;

    @Column(name = "applied_terms_id", nullable = true)
    private Long appliedTermsId;

    @Column(name = "source_holding_key", nullable = false, length = 128)
    private String sourceHoldingKey;

    @Column(name = "product_code", nullable = false, length = 64)
    private String productCode;

    @Column(name = "product_name", nullable = false, length = 100)
    private String productName;

    @Column(name = "product_type", nullable = false, length = 64)
    private String productType;

    @Column(name = "product_type_detail", nullable = true, length = 100)
    private String productTypeDetail;

    @Column(name = "exchange_code", nullable = true, length = 64)
    private String exchangeCode;

    @Column(name = "credit_type", nullable = true, length = 64)
    private String creditType;

    @Column(name = "position_type", nullable = true, length = 64)
    private String positionType;

    @Column(name = "holding_quantity", nullable = true, precision = 30, scale = 8)
    private BigDecimal holdingQuantity;

    @Column(name = "quantity_unit", nullable = true, length = 100)
    private String quantityUnit;

    @Column(name = "acquisition_amount", nullable = true)
    private Long acquisitionAmount;

    @Column(name = "valuation_amount", nullable = true)
    private Long valuationAmount;

    @Column(name = "base_date", nullable = false)
    private LocalDate baseDate;

    @Column(name = "valuation_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime valuationAt;

    @Column(name = "is_execution", nullable = true)
    private Boolean isExecution;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "asset_class", nullable = false, length = 32)
    private AssetClass assetClass;

    @Column(name = "classification_policy_version", nullable = true, length = 64)
    private String classificationPolicyVersion;

    @Column(name = "risk_grade", nullable = true)
    private Integer riskGrade;

    @Column(name = "risk_grade_source", nullable = true, length = 100)
    private String riskGradeSource;

    @Column(name = "principal_guaranteed", nullable = true)
    private Boolean principalGuaranteed;

    // 식별자 필드는 쓰기 원천, 관계는 소유권 조회 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id", nullable = false, insertable = false, updatable = false)
    private SecuritiesAccount accountRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "sync_id", nullable = false, insertable = false, updatable = false)
    private FinanceSync syncRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "applied_terms_id", nullable = true, insertable = false, updatable = false)
    private ProductTerms appliedTermsRef;
}
