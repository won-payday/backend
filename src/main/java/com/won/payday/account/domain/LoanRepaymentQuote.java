package com.won.payday.account.domain;

import com.won.payday.global.domain.FinanceEnums.QuoteVerificationStatus;
import jakarta.persistence.*;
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
@Table(name = "loan_repayment_quote", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"loan_id", "quote_key"})
    }, indexes = {
        @Index(name = "ix_quote_candidates", columnList = "loan_id, execution_date, principal_amount, quote_as_of DESC")
    })
@Check(name = "ck_loan_repayment_quote_erd_v21", constraints =
    "(principal_amount > 0)" + " AND " +
    "(prepayment_fee_amount >= 0)" + " AND " +
    "(accrued_interest_amount >= 0)" + " AND " +
    "(settlement_interest_amount >= 0)" + " AND " +
    "(other_settlement_amount >= 0)" + " AND " +
    "(total_debit_amount >= 0)" + " AND " +
    "(comparison_interest_amount >= 0)" + " AND " +
    "(comparison_end_date >= execution_date)" + " AND " +
    "(quote_valid_until >= quote_as_of)" + " AND " +
    "(quote_source = 'MOCK_BANK')" + " AND " +
    "(verification_status <> 'MOCK_CONFIRMED' OR (prepayment_fee_amount IS NOT NULL AND settlement_interest_amount IS NOT NULL AND other_settlement_amount IS NOT NULL AND total_debit_amount IS NOT NULL AND total_debit_amount = principal_amount + prepayment_fee_amount + settlement_interest_amount + other_settlement_amount))" + " AND " +
    "(verification_status IN ('MOCK_CONFIRMED', 'PARTIAL', 'UNKNOWN'))")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class LoanRepaymentQuote {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "loan_id", nullable = false)
    private Long loanId;

    @Column(name = "quote_key", nullable = false, length = 128)
    private String quoteKey;

    @Column(name = "execution_date", nullable = false)
    private LocalDate executionDate;

    @Column(name = "principal_amount", nullable = false)
    private Long principalAmount;

    @Column(name = "prepayment_fee_amount", nullable = true)
    private Long prepaymentFeeAmount;

    @Column(name = "accrued_interest_amount", nullable = true)
    private Long accruedInterestAmount;

    @Column(name = "settlement_interest_amount", nullable = true)
    private Long settlementInterestAmount;

    @Column(name = "other_settlement_amount", nullable = true)
    private Long otherSettlementAmount;

    @Column(name = "total_debit_amount", nullable = true)
    private Long totalDebitAmount;

    @Column(name = "comparison_end_date", nullable = true)
    private LocalDate comparisonEndDate;

    @Column(name = "comparison_interest_amount", nullable = true)
    private Long comparisonInterestAmount;

    @Column(name = "quote_as_of", nullable = false, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime quoteAsOf;

    @Column(name = "quote_valid_until", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime quoteValidUntil;

    @Column(name = "quote_source", nullable = false, length = 32)
    private String quoteSource;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "verification_status", nullable = false, length = 32)
    private QuoteVerificationStatus verificationStatus;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "assumptions_json", nullable = true, columnDefinition = "JSONB")
    private String assumptionsJson;

    // 식별자 필드가 쓰기 원천이며 연관관계는 읽기 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "loan_id", nullable = false, insertable = false, updatable = false)
    private Loan loanRef;
}
