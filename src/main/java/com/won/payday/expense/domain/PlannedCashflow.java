package com.won.payday.expense.domain;

import com.won.payday.account.domain.BankAccount;
import com.won.payday.account.domain.CardBill;
import com.won.payday.account.domain.LoanSchedule;
import com.won.payday.account.domain.SavingsContract;
import com.won.payday.global.domain.FinanceEnums.CashflowSourceKind;
import com.won.payday.global.domain.FinanceEnums.Certainty;
import com.won.payday.global.domain.FinanceEnums.PlannedCashflowDirection;
import com.won.payday.global.domain.FinanceEnums.PlannedCashflowSourceType;
import com.won.payday.global.domain.FinanceEnums.PlannedCashflowStatus;
import com.won.payday.member.domain.PaydayUser;
import com.won.payday.transaction.domain.AutoTransfer;
import com.won.payday.transaction.domain.BankTransaction;
import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Check;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** ERD v2.1 검토안 매핑. Entity를 REST/AI에 직접 반환하지 않는다. */
@Entity
@Table(name = "planned_cashflow", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"user_id", "occurrence_key"})
    }, indexes = {
        @Index(name = "ix_cashflow_due", columnList = "user_id, expected_processing_date, scheduled_date")
    })
@Check(name = "ck_planned_cashflow_erd_v21", constraints =
    "(amount >= 0)" + " AND " +
    "(num_nonnulls(expense_schedule_id, auto_transfer_id, loan_schedule_id, card_bill_id) <= 1)" + " AND " +
    "(source_kind IN ('EXPENSE','AUTO_TRANSFER','LOAN','CARD','SAVINGS','SAVINGS_MATURITY','OTHER'))" + " AND " +
    "((source_kind = 'EXPENSE' AND expense_schedule_id IS NOT NULL) OR (source_kind = 'AUTO_TRANSFER' AND auto_transfer_id IS NOT NULL) OR (source_kind = 'LOAN' AND loan_schedule_id IS NOT NULL) OR (source_kind = 'CARD' AND card_bill_id IS NOT NULL) OR (source_kind IN ('SAVINGS','SAVINGS_MATURITY') AND savings_contract_id IS NOT NULL) OR source_kind = 'OTHER')" + " AND " +
    "(direction IN ('IN','OUT'))" + " AND " +
    "(source_kind <> 'SAVINGS_MATURITY' OR direction = 'IN')" + " AND " +
    "(savings_contract_id IS NULL OR source_kind IN ('SAVINGS','SAVINGS_MATURITY','AUTO_TRANSFER'))" + " AND " +
    "(source_kind NOT IN ('SAVINGS','SAVINGS_MATURITY') OR num_nonnulls(expense_schedule_id, auto_transfer_id, loan_schedule_id, card_bill_id) = 0)" + " AND " +
    "(source_kind <> 'OTHER' OR num_nonnulls(expense_schedule_id, auto_transfer_id, loan_schedule_id, card_bill_id, savings_contract_id) = 0)" + " AND " +
    "(direction <> 'IN' OR (certainty = 'CONFIRMED' AND amount IS NOT NULL))" + " AND " +
    "(source_kind <> 'EXPENSE' OR direction = 'OUT')")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PlannedCashflow {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "payment_account_id", nullable = true)
    private Long paymentAccountId;

    @Column(name = "expense_schedule_id", nullable = true)
    private Long expenseScheduleId;

    @Column(name = "auto_transfer_id", nullable = true)
    private Long autoTransferId;

    @Column(name = "loan_schedule_id", nullable = true)
    private Long loanScheduleId;

    @Column(name = "card_bill_id", nullable = true)
    private Long cardBillId;

    @Column(name = "savings_contract_id", nullable = true)
    private Long savingsContractId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "source_kind", nullable = false, length = 32)
    private CashflowSourceKind sourceKind;

    @Column(name = "occurrence_key", nullable = false, length = 128)
    private String occurrenceKey;

    @Column(name = "scheduled_date", nullable = false)
    private LocalDate scheduledDate;

    @Column(name = "expected_processing_date", nullable = true)
    private LocalDate expectedProcessingDate;

    @Column(name = "processed_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime processedAt;

    @Column(name = "change_deadline", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime changeDeadline;

    @Column(name = "amount", nullable = true)
    private Long amount;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 32)
    private PlannedCashflowStatus status;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "certainty", nullable = false, length = 32)
    private Certainty certainty;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "source_type", nullable = false, length = 32)
    private PlannedCashflowSourceType sourceType;

    @Column(name = "matched_transaction_id", nullable = true)
    private Long matchedTransactionId;

    @Column(name = "retry_status", nullable = true, length = 32)
    private String retryStatus;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @ColumnDefault("'OUT'")
    @Column(name = "direction", nullable = false, length = 8)
    private PlannedCashflowDirection direction = PlannedCashflowDirection.OUT;

    public static PlannedCashflow forExpense(long owner,long scheduleId,String occurrenceKey) {
        var flow=new PlannedCashflow();
        flow.setUserId(owner);
        flow.setExpenseScheduleId(scheduleId);
        flow.setSourceKind(CashflowSourceKind.EXPENSE);
        flow.setOccurrenceKey(occurrenceKey);
        return flow;
    }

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
    @JoinColumn(name = "expense_schedule_id", nullable = true, insertable = false, updatable = false)
    private ExpenseSchedule expenseScheduleRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "auto_transfer_id", nullable = true, insertable = false, updatable = false)
    private AutoTransfer autoTransferRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "loan_schedule_id", nullable = true, insertable = false, updatable = false)
    private LoanSchedule loanScheduleRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "card_bill_id", nullable = true, insertable = false, updatable = false)
    private CardBill cardBillRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "savings_contract_id", nullable = true, insertable = false, updatable = false)
    private SavingsContract savingsContractRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "matched_transaction_id", nullable = true, insertable = false, updatable = false)
    private BankTransaction matchedTransactionRef;
}
