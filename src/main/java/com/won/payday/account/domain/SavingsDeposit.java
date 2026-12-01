package com.won.payday.account.domain;

import com.won.payday.global.domain.FinanceEnums.FinancialTransactionStatus;
import com.won.payday.global.domain.FinanceEnums.SavingsTransactionType;
import com.won.payday.global.domain.FinanceEnums.SavingsTransferMethod;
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
@Table(name = "savings_deposit", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"contract_id", "source_row_key"})
    }, indexes = {
        @Index(name = "ix_saving_deposit_date", columnList = "contract_id, transaction_date")
    })
@Check(name = "ck_savings_deposit_erd_v21", constraints =
    "(amount >= 0)" + " AND " +
    "(paid_in_count >= 0)")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SavingsDeposit {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "contract_id", nullable = false)
    private Long contractId;

    @Column(name = "sync_id", nullable = true)
    private Long syncId;

    @Column(name = "source_row_key", nullable = false, length = 128)
    private String sourceRowKey;

    @Column(name = "external_txn_id", nullable = true, length = 64)
    private String externalTxnId;

    @Column(name = "bank_transaction_id", nullable = true)
    private Long bankTransactionId;

    @Column(name = "transaction_date", nullable = false)
    private LocalDate transactionDate;

    @Column(name = "transaction_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime transactionAt;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "transaction_type", nullable = false, length = 32)
    private SavingsTransactionType transactionType;

    @Column(name = "amount", nullable = false)
    private Long amount;

    @Column(name = "balance_after", nullable = true)
    private Long balanceAfter;

    @Column(name = "paid_in_count", nullable = true)
    private Integer paidInCount;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "transfer_method", nullable = false, length = 32)
    private SavingsTransferMethod transferMethod;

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
    @JoinColumn(name = "contract_id", nullable = false, insertable = false, updatable = false)
    private SavingsContract contractRef;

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
    private SavingsDeposit reversalOfRef;
}
