package com.won.payday.account.domain;

import com.won.payday.global.domain.FinanceEnums.AccumulationType;
import com.won.payday.global.domain.FinanceEnums.ContractStatus;
import com.won.payday.global.domain.FinanceEnums.MaturityHandling;
import com.won.payday.global.domain.FinanceEnums.SavingsProductType;
import com.won.payday.member.domain.PaydayUser;
import com.won.payday.mydata.domain.FinanceSync;
import com.won.payday.product.domain.FinancialProduct;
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

/** ERD v2.1 검토안 매핑. Entity를 REST/AI에 직접 반환하지 않는다. */
@Entity
@Table(name = "savings_contract", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"user_id", "institution_code", "source_account_key"}),
        @UniqueConstraint(columnNames = {"id", "applied_terms_id"})
    })
@Check(name = "ck_savings_contract_erd_v21", constraints =
    "(maturity_date >= subscribed_at)" + " AND " +
    "(balance >= 0)" + " AND " +
    "(required_monthly_amount >= 0)" + " AND " +
    "(planned_monthly_amount >= 0)" + " AND " +
    "(monthly_deposit_limit >= 0)" + " AND " +
    "(last_paid_in_count >= 0)" + " AND " +
    "(missed_count >= 0)" + " AND " +
    "(maturity_payout_amount >= 0)" + " AND " +
    "(maturity_payout_status IN ('CONFIRMED','CONDITIONAL','UNKNOWN'))" + " AND " +
    "(maturity_payout_status IS DISTINCT FROM 'CONFIRMED' OR (maturity_payout_amount IS NOT NULL AND maturity_payout_date IS NOT NULL))" + " AND " +
    "(applied_terms_id IS NULL OR product_id IS NOT NULL)" + " AND " +
    "(applied_base_rate BETWEEN 0 AND 1)" + " AND " +
    "(tax_rate BETWEEN 0 AND 1)")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SavingsContract {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "payment_account_id", nullable = true)
    private Long paymentAccountId;

    @Column(name = "sync_id", nullable = true)
    private Long syncId;

    @Column(name = "applied_terms_id", nullable = true)
    private Long appliedTermsId;

    @Column(name = "product_id", nullable = true)
    private Long productId;

    @Column(name = "institution_code", nullable = false, length = 64)
    private String institutionCode;

    @Column(name = "source_account_key", nullable = false, length = 128)
    private String sourceAccountKey;

    @Column(name = "product_name", nullable = false, length = 100)
    private String productName;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "product_type", nullable = false, length = 32)
    private SavingsProductType productType;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "accumulation_type", nullable = false, length = 32)
    private AccumulationType accumulationType;

    @Column(name = "subscribed_at", nullable = true)
    private LocalDate subscribedAt;

    @Column(name = "maturity_date", nullable = true)
    private LocalDate maturityDate;

    @Column(name = "balance", nullable = true)
    private Long balance;

    @Column(name = "withdrawable_amount", nullable = true)
    private Long withdrawableAmount;

    @Column(name = "balance_as_of", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime balanceAsOf;

    @Column(name = "applied_base_rate", nullable = true, precision = 12, scale = 8)
    private BigDecimal appliedBaseRate;

    @Column(name = "reported_offered_rate", nullable = true, precision = 12, scale = 8)
    private BigDecimal reportedOfferedRate;

    @Column(name = "reported_commit_amount", nullable = true)
    private Long reportedCommitAmount;

    @Column(name = "reported_monthly_amount", nullable = true)
    private Long reportedMonthlyAmount;

    @Column(name = "required_monthly_amount", nullable = true)
    private Long requiredMonthlyAmount;

    @Column(name = "planned_monthly_amount", nullable = true)
    private Long plannedMonthlyAmount;

    @Column(name = "monthly_deposit_limit", nullable = true)
    private Long monthlyDepositLimit;

    @Column(name = "additional_deposit_allowed", nullable = true)
    private Boolean additionalDepositAllowed;

    @Column(name = "catch_up_allowed", nullable = true)
    private Boolean catchUpAllowed;

    @Column(name = "last_paid_in_count", nullable = true)
    private Integer lastPaidInCount;

    @Column(name = "missed_count", nullable = true)
    private Integer missedCount;

    @Column(name = "tax_type", nullable = true, length = 32)
    private String taxType;

    @Column(name = "tax_rate", nullable = true, precision = 12, scale = 8)
    private BigDecimal taxRate;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "maturity_handling", nullable = true, length = 32)
    private MaturityHandling maturityHandling;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 32)
    private ContractStatus status;

    @Column(name = "maturity_payout_amount", nullable = true)
    private Long maturityPayoutAmount;

    @Column(name = "maturity_payout_date", nullable = true)
    private LocalDate maturityPayoutDate;

    @Column(name = "maturity_payout_status", nullable = true, length = 32)
    private String maturityPayoutStatus;

    // 식별자 필드가 쓰기 원천이며 연관관계는 읽기 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, insertable = false, updatable = false)
    private PaydayUser userRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "payment_account_id", nullable = true, insertable = false, updatable = false)
    private BankAccount paymentAccountRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "sync_id", nullable = true, insertable = false, updatable = false)
    private FinanceSync syncRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "applied_terms_id", nullable = true, insertable = false, updatable = false)
    private ProductTerms appliedTermsRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "product_id", nullable = true, insertable = false, updatable = false)
    private FinancialProduct productRef;
}
