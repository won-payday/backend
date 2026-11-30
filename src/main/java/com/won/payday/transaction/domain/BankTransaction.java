package com.won.payday.transaction.domain;

import com.won.payday.account.domain.BankAccount;
import com.won.payday.expense.domain.ExpenseSchedule;
import com.won.payday.global.domain.FinanceEnums.ClassificationStatus;
import com.won.payday.global.domain.FinanceEnums.DedupStatus;
import com.won.payday.global.domain.FinanceEnums.TransactionCategory;
import com.won.payday.global.domain.FinanceEnums.TransactionDirection;
import com.won.payday.mydata.domain.FinanceSync;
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

/** ERD v2.0 검토안 매핑. API/AI에 Entity를 직접 노출하지 않는다. */
@Entity
@Table(name = "bank_transaction", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"account_id", "source_row_key"})
    }, indexes = {
        @Index(name = "ix_bank_txn_date", columnList = "account_id, trans_date")
    })
@Check(name = "ck_bank_transaction_erd_v2", constraints =
    "(amount >= 0)" + " AND " +
    "(direction IN ('IN', 'OUT', 'UNKNOWN'))" + " AND " +
    "(dedup_status IN ('CONFIRMED', 'AMBIGUOUS', 'DUPLICATE'))" + " AND " +
    "(classification_status IN ('CONFIRMED', 'CANDIDATE', 'NEEDS_CONFIRMATION', 'UNKNOWN'))" + " AND " +
    "(category IN ('SALARY', 'OTHER_INCOME', 'FIXED_LIVING', 'FIXED_SAVING', 'FIXED_DEBT', 'VARIABLE_INCLUDED', 'VARIABLE_EXCLUDED', 'TRANSFER_DUPLICATE', 'NEEDS_CONFIRMATION', 'UNKNOWN'))")
@Getter
@Setter
@NoArgsConstructor
public class BankTransaction {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "account_id", nullable = false)
    private Long accountId;

    @Column(name = "sync_id", nullable = false)
    private Long syncId;

    @Column(name = "external_txn_id", nullable = true, length = 64)
    private String externalTxnId;

    @Column(name = "source_row_key", nullable = false, length = 128)
    private String sourceRowKey;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "dedup_status", nullable = false, length = 32)
    private DedupStatus dedupStatus;

    @Column(name = "trans_date", nullable = false)
    private LocalDate transDate;

    @Column(name = "trans_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime transAt;

    @Column(name = "raw_trans_type", nullable = true, length = 64)
    private String rawTransType;

    @Column(name = "raw_trans_class", nullable = true, columnDefinition = "TEXT")
    private String rawTransClass;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "direction", nullable = false, length = 32)
    private TransactionDirection direction;

    @Column(name = "amount", nullable = false)
    private Long amount;

    @Column(name = "balance_after", nullable = true)
    private Long balanceAfter;

    @Column(name = "memo_masked", nullable = true, columnDefinition = "TEXT")
    private String memoMasked;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "category", nullable = false, length = 32)
    private TransactionCategory category;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "classification_status", nullable = false, length = 32)
    private ClassificationStatus classificationStatus;

    @Column(name = "consumption_included", nullable = true)
    private Boolean consumptionIncluded;

    @Column(name = "cashflow_included", nullable = true)
    private Boolean cashflowIncluded;

    @Column(name = "reversal_of_id", nullable = true)
    private Long reversalOfId;

    @Column(name = "expense_schedule_id", nullable = true)
    private Long expenseScheduleId;

    // 식별자 필드는 쓰기 원천, 관계는 소유권 조회 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id", nullable = false, insertable = false, updatable = false)
    private BankAccount accountRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "sync_id", nullable = false, insertable = false, updatable = false)
    private FinanceSync syncRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "reversal_of_id", nullable = true, insertable = false, updatable = false)
    private BankTransaction reversalOfRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "expense_schedule_id", nullable = true, insertable = false, updatable = false)
    private ExpenseSchedule expenseScheduleRef;
}
