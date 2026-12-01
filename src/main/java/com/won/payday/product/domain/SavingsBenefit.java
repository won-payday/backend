package com.won.payday.product.domain;

import com.won.payday.global.domain.FinanceEnums.SavingsConditionType;
import com.won.payday.global.domain.FinanceEnums.VerificationStatus;
import jakarta.persistence.*;
import java.math.BigDecimal;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Check;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** ERD v2.1 검토안 매핑. Entity를 REST/AI에 직접 반환하지 않는다. */
@Entity
@Table(name = "savings_benefit", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"terms_id", "condition_code"}),
        @UniqueConstraint(columnNames = {"terms_id", "id"})
    })
@Check(name = "ck_savings_benefit_erd_v21", constraints =
    "(threshold_amount >= 0)" + " AND " +
    "(threshold_count >= 0)" + " AND " +
    "(minimum_eligible_amount >= 0)" + " AND " +
    "(bonus_rate BETWEEN 0 AND 1)" + " AND " +
    "(group_bonus_cap >= 0)" + " AND " +
    "(total_bonus_cap >= 0)" + " AND " +
    "(verification_status IN ('VERIFIED','PARTIAL','UNKNOWN'))" + " AND " +
    "(condition_type IN ('AMOUNT','COUNT','SALARY','CARD','TRANSFER','NEW_CUSTOMER','OTHER'))")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SavingsBenefit {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "terms_id", nullable = false)
    private Long termsId;

    @Column(name = "condition_code", nullable = false, length = 64)
    private String conditionCode;

    @Column(name = "condition_name", nullable = false, length = 100)
    private String conditionName;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "condition_type", nullable = false, length = 32)
    private SavingsConditionType conditionType;

    @Column(name = "threshold_amount", nullable = true)
    private Long thresholdAmount;

    @Column(name = "threshold_count", nullable = true)
    private Integer thresholdCount;

    @Column(name = "minimum_eligible_amount", nullable = true)
    private Long minimumEligibleAmount;

    @Column(name = "bonus_rate", nullable = true, precision = 12, scale = 8)
    private BigDecimal bonusRate;

    @Column(name = "bonus_group_code", nullable = true, length = 64)
    private String bonusGroupCode;

    @Column(name = "group_bonus_cap", nullable = true, precision = 12, scale = 8)
    private BigDecimal groupBonusCap;

    @Column(name = "total_bonus_cap", nullable = true, precision = 12, scale = 8)
    private BigDecimal totalBonusCap;

    @Column(name = "performance_period_rule", nullable = true, columnDefinition = "TEXT")
    private String performancePeriodRule;

    @Column(name = "assessment_date_rule", nullable = true, columnDefinition = "TEXT")
    private String assessmentDateRule;

    @Column(name = "bonus_principal_scope", nullable = true, columnDefinition = "TEXT")
    private String bonusPrincipalScope;

    @Column(name = "bonus_interest_period_rule", nullable = true, columnDefinition = "TEXT")
    private String bonusInterestPeriodRule;

    @Column(name = "maturity_required", nullable = true)
    private Boolean maturityRequired;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "verification_status", nullable = false, length = 32)
    private VerificationStatus verificationStatus;

    @Column(name = "source_clause", nullable = true, columnDefinition = "TEXT")
    private String sourceClause;

    // 식별자 필드가 쓰기 원천이며 연관관계는 읽기 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "terms_id", nullable = false, insertable = false, updatable = false)
    private ProductTerms termsRef;
}
