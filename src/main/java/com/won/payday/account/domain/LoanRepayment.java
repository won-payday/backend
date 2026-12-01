package com.won.payday.account.domain;

import com.won.payday.global.domain.FinanceEnums.FinancialTransactionStatus;
import com.won.payday.global.domain.FinanceEnums.LoanRepaymentType;
import com.won.payday.mydata.domain.FinanceSync;
import com.won.payday.transaction.domain.BankTransaction;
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
@Table(name = "loan_repayment", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"loan_id", "source_row_key"})
    })
@Check(name = "ck_loan_repayment_erd_v21", constraints =
    "(amount >= 0)" + " AND " +
    "(principal_amount >= 0)" + " AND " +
    "(interest_amount >= 0)" + " AND " +
    "(prepayment_fee_amount >= 0)" + " AND " +
    "(exempt_principal_amount >= 0)")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class LoanRepayment {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "loan_id", nullable = false)
    private Long loanId;

    @Column(name = "schedule_id", nullable = true)
    private Long scheduleId;

    @Column(name = "sync_id", nullable = true)
    private Long syncId;

    @Column(name = "source_row_key", nullable = false, length = 128)
    private String sourceRowKey;

    @Column(name = "external_txn_id", nullable = true, length = 64)
    private String externalTxnId;

    @Column(name = "bank_transaction_id", nullable = true)
    private Long bankTransactionId;

    @Column(name = "trans_date", nullable = false)
    private LocalDate transDate;

    @Column(name = "trans_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime transAt;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "transaction_type", nullable = false, length = 32)
    private LoanRepaymentType transactionType;

    @Column(name = "amount", nullable = false)
    private Long amount;

    @Column(name = "principal_amount", nullable = true)
    private Long principalAmount;

    @Column(name = "interest_amount", nullable = true)
    private Long interestAmount;

    @Column(name = "refunded_interest_amount", nullable = true)
    private Long refundedInterestAmount;

    @Column(name = "prepayment_fee_amount", nullable = true)
    private Long prepaymentFeeAmount;

    @Column(name = "exempt_principal_amount", nullable = true)
    private Long exemptPrincipalAmount;

    @Column(name = "balance_after", nullable = true)
    private Long balanceAfter;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "interest_details", nullable = true, columnDefinition = "JSONB")
    private String interestDetails;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 32)
    private FinancialTransactionStatus status;

    @Column(name = "reversal_of_id", nullable = true)
    private Long reversalOfId;

    // 식별자 필드가 쓰기 원천이며 연관관계는 읽기 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "loan_id", nullable = false, insertable = false, updatable = false)
    private Loan loanRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "schedule_id", nullable = true, insertable = false, updatable = false)
    private LoanSchedule scheduleRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "sync_id", nullable = true, insertable = false, updatable = false)
    private FinanceSync syncRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "bank_transaction_id", nullable = true, insertable = false, updatable = false)
    private BankTransaction bankTransactionRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "reversal_of_id", nullable = true, insertable = false, updatable = false)
    private LoanRepayment reversalOfRef;
}
