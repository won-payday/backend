package com.won.payday.account.domain;

import com.won.payday.global.domain.FinanceEnums.ContractStatus;
import com.won.payday.global.domain.FinanceEnums.LoanContractEventType;
import com.won.payday.global.domain.FinanceEnums.LoanExemptionRuleStatus;
import com.won.payday.global.domain.FinanceEnums.LoanInterestRateType;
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
@Table(name = "loan", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"user_id", "institution_code", "source_account_key"})
    })
@Check(name = "ck_loan_erd_v21", constraints =
    "(payment_day_of_month BETWEEN 1 AND 31)" + " AND " +
    "(exemption_period_end >= exemption_period_start)" + " AND " +
    "(maximum_partial_repayment >= minimum_partial_repayment)" + " AND " +
    "(original_loan_amount >= 0)" + " AND " +
    "(remaining_principal >= 0)" + " AND " +
    "(overdue_amount >= 0)" + " AND " +
    "(minimum_partial_repayment >= 0)" + " AND " +
    "(maximum_partial_repayment >= 0)" + " AND " +
    "(exemption_limit_total >= 0)" + " AND " +
    "(exemption_limit_used >= 0)" + " AND " +
    "(exemption_remaining_amount >= 0)" + " AND " +
    "(interest_rate_effective_to >= interest_rate_effective_from)" + " AND " +
    "(overdue_principal >= 0)" + " AND " +
    "(overdue_interest >= 0)" + " AND " +
    "(overdue_fee >= 0)" + " AND " +
    "(applied_terms_id IS NULL OR product_id IS NOT NULL)" + " AND " +
    "(interest_rate BETWEEN 0 AND 1)" + " AND " +
    "(prepayment_fee_rate BETWEEN 0 AND 1)")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Loan {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "repay_account_id", nullable = true)
    private Long repayAccountId;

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

    @Column(name = "original_loan_date", nullable = true)
    private LocalDate originalLoanDate;

    @Column(name = "reported_loan_principal", nullable = true)
    private Long reportedLoanPrincipal;

    @Column(name = "original_loan_amount", nullable = true)
    private Long originalLoanAmount;

    @Column(name = "renewed_at", nullable = true)
    private LocalDate renewedAt;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "contract_event_type", nullable = true, length = 32)
    private LoanContractEventType contractEventType;

    @Column(name = "fee_rate_reference_date", nullable = true)
    private LocalDate feeRateReferenceDate;

    @Column(name = "maturity_date", nullable = true)
    private LocalDate maturityDate;

    @Column(name = "reported_loan_balance", nullable = true)
    private Long reportedLoanBalance;

    @Column(name = "remaining_principal", nullable = true)
    private Long remainingPrincipal;

    @Column(name = "balance_as_of", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime balanceAsOf;

    @Column(name = "interest_rate", nullable = true, precision = 12, scale = 8)
    private BigDecimal interestRate;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "interest_rate_type", nullable = true, length = 32)
    private LoanInterestRateType interestRateType;

    @Column(name = "repayment_method", nullable = true, length = 64)
    private String repaymentMethod;

    @Column(name = "payment_day_of_month", nullable = true)
    private Integer paymentDayOfMonth;

    @Column(name = "next_interest_repay_date", nullable = true)
    private LocalDate nextInterestRepayDate;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "unredeemed_start_month", nullable = true, length = 6, columnDefinition = "CHAR(6)")
    private String unredeemedStartMonth;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "unredeemed_end_month", nullable = true, length = 6, columnDefinition = "CHAR(6)")
    private String unredeemedEndMonth;

    @Column(name = "overdue_amount", nullable = true)
    private Long overdueAmount;

    @Column(name = "partial_repayment_allowed", nullable = true)
    private Boolean partialRepaymentAllowed;

    @Column(name = "minimum_partial_repayment", nullable = true)
    private Long minimumPartialRepayment;

    @Column(name = "maximum_partial_repayment", nullable = true)
    private Long maximumPartialRepayment;

    @Column(name = "prepayment_fee_rate", nullable = true, precision = 12, scale = 8)
    private BigDecimal prepaymentFeeRate;

    @Column(name = "fee_exempt_date", nullable = true)
    private LocalDate feeExemptDate;

    @Column(name = "exemption_period_start", nullable = true)
    private LocalDate exemptionPeriodStart;

    @Column(name = "exemption_period_end", nullable = true)
    private LocalDate exemptionPeriodEnd;

    @Column(name = "exemption_limit_total", nullable = true)
    private Long exemptionLimitTotal;

    @Column(name = "exemption_limit_used", nullable = true)
    private Long exemptionLimitUsed;

    @Column(name = "exemption_remaining_amount", nullable = true)
    private Long exemptionRemainingAmount;

    @Column(name = "next_exemption_date", nullable = true)
    private LocalDate nextExemptionDate;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "exemption_rule_status", nullable = false, length = 32)
    private LoanExemptionRuleStatus exemptionRuleStatus;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 32)
    private ContractStatus status;

    @Column(name = "interest_rate_effective_from", nullable = true)
    private LocalDate interestRateEffectiveFrom;

    @Column(name = "interest_rate_effective_to", nullable = true)
    private LocalDate interestRateEffectiveTo;

    @Column(name = "overdue_principal", nullable = true)
    private Long overduePrincipal;

    @Column(name = "overdue_interest", nullable = true)
    private Long overdueInterest;

    @Column(name = "overdue_fee", nullable = true)
    private Long overdueFee;

    @Column(name = "overdue_in_scheduled_amount", nullable = true)
    private Boolean overdueInScheduledAmount;

    // 식별자 필드가 쓰기 원천이며 연관관계는 읽기 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, insertable = false, updatable = false)
    private PaydayUser userRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "repay_account_id", nullable = true, insertable = false, updatable = false)
    private BankAccount repayAccountRef;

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
