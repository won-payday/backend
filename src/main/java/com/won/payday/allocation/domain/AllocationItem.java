package com.won.payday.allocation.domain;

import com.won.payday.account.domain.BankAccount;
import com.won.payday.account.domain.Loan;
import com.won.payday.account.domain.LoanRepaymentQuote;
import com.won.payday.account.domain.SavingsContract;
import com.won.payday.account.domain.SecuritiesAccount;
import com.won.payday.expense.domain.PlannedCashflow;
import com.won.payday.global.domain.CreatedTimeEntity;
import com.won.payday.global.domain.FinanceEnums.AllocationCategory;
import com.won.payday.global.domain.FinanceEnums.AllocationPurpose;
import com.won.payday.global.domain.FinanceEnums.EffectStatus;
import com.won.payday.global.domain.FinanceEnums.ExecutionTiming;
import com.won.payday.global.domain.FinanceEnums.ItemStatus;
import jakarta.persistence.*;
import java.time.LocalDate;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Check;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** ERD v2.1 검토안 매핑. Entity를 REST/AI에 직접 반환하지 않는다. */
@Entity
@Table(name = "allocation_item", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"plan_id", "plan_version", "id"})
    })
@Check(name = "ck_allocation_item_erd_v21", constraints =
    "(reserved_amount >= 0)" + " AND " +
    "(released_amount >= 0)" + " AND " +
    "(reserved_amount + released_amount <= planned_amount)" + " AND " +
    "(category IN ('LIVING','DEBT','SAVING','INVESTMENT','CASH_HOLD','CASH_BUFFER'))" + " AND " +
    "(purpose <> 'EXTRA_REPAYMENT' OR (loan_id IS NOT NULL AND quote_id IS NOT NULL AND savings_contract_id IS NULL))" + " AND " +
    "(purpose <> 'SAVING_DEPOSIT' OR savings_contract_id IS NOT NULL)" + " AND " +
    "(purpose <> 'REQUIRED_PAYMENT' OR planned_cashflow_id IS NOT NULL)" + " AND " +
    "(num_nonnulls(loan_id,savings_contract_id) <= 1)" + " AND " +
    "(status IN ('PENDING', 'PARTIALLY_EXECUTED', 'EXECUTED', 'DEFERRED', 'FAILED', 'CANCELLED'))" + " AND " +
    "(execution_timing IN ('KEEP', 'WAIT', 'NOW'))" + " AND " +
    "(quote_id IS NULL OR loan_id IS NOT NULL)" + " AND " +
    "(execution_total_amount = planned_amount)" + " AND " +
    "(purpose <> 'EXTRA_CASH_RESERVE' OR (category = 'CASH_BUFFER' AND payment_account_id IS NOT NULL AND execution_timing = 'KEEP'))" + " AND " +
    "(purpose <> 'SECURITIES_DEPOSIT' OR (category = 'INVESTMENT' AND securities_account_id IS NOT NULL AND loan_id IS NULL AND savings_contract_id IS NULL AND quote_id IS NULL))" + " AND " +
    "(planned_amount > 0)" + " AND " +
    "(execution_total_amount > 0)" + " AND " +
    "(purpose IN ('LIVING_RESERVE','REQUIRED_PAYMENT','EXTRA_REPAYMENT','SAVING_DEPOSIT','EXTRA_CASH_RESERVE','SECURITIES_DEPOSIT','CASH_HOLD'))" + " AND " +
    "(purpose NOT IN ('LIVING_RESERVE','EXTRA_CASH_RESERVE','CASH_HOLD') OR (execution_timing = 'KEEP' AND scheduled_date IS NULL))" + " AND " +
    "(purpose NOT IN ('REQUIRED_PAYMENT','EXTRA_REPAYMENT','SAVING_DEPOSIT','SECURITIES_DEPOSIT') OR (scheduled_date IS NOT NULL AND (execution_timing IN ('WAIT','NOW') OR (execution_timing = 'KEEP' AND purpose IN ('REQUIRED_PAYMENT','SAVING_DEPOSIT','SECURITIES_DEPOSIT') AND planned_cashflow_id IS NOT NULL))))" + " AND " +
    "(plan_version > 0)")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AllocationItem extends CreatedTimeEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "plan_id", nullable = false)
    private Long planId;

    @Column(name = "payment_account_id", nullable = false)
    private Long paymentAccountId;

    @Column(name = "planned_cashflow_id", nullable = true)
    private Long plannedCashflowId;

    @Column(name = "loan_id", nullable = true)
    private Long loanId;

    @Column(name = "savings_contract_id", nullable = true)
    private Long savingsContractId;

    @Column(name = "securities_account_id", nullable = true)
    private Long securitiesAccountId;

    @Column(name = "quote_id", nullable = true)
    private Long quoteId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "category", nullable = false, length = 32)
    private AllocationCategory category;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "purpose", nullable = false, length = 32)
    private AllocationPurpose purpose;

    @Column(name = "planned_amount", nullable = false)
    private Long plannedAmount;

    @Column(name = "reserved_amount", nullable = false)
    private Long reservedAmount;

    @Column(name = "released_amount", nullable = false)
    private Long releasedAmount;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "execution_timing", nullable = false, length = 32)
    private ExecutionTiming executionTiming;

    @Column(name = "scheduled_date", nullable = true)
    private LocalDate scheduledDate;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 32)
    private ItemStatus status;

    @Column(name = "reason", nullable = true, columnDefinition = "TEXT")
    private String reason;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "effect_status", nullable = false, length = 32)
    private EffectStatus effectStatus;

    @Column(name = "execution_total_amount", nullable = false)
    private Long executionTotalAmount;

    @Column(name = "plan_version", nullable = false)
    private Long planVersion;

    public static AllocationItem forPlan(AllocationPlan plan) {
        var item = new AllocationItem();
        item.planId = plan.getId();
        item.planVersion = plan.getPlanVersion();
        item.status = ItemStatus.PENDING;
        item.releasedAmount = 0L;
        return item;
    }

    // 식별자 필드가 쓰기 원천이며 연관관계는 읽기 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "plan_id", nullable = false, insertable = false, updatable = false)
    private AllocationPlan planRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "payment_account_id", nullable = false, insertable = false, updatable = false)
    private BankAccount paymentAccountRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "planned_cashflow_id", nullable = true, insertable = false, updatable = false)
    private PlannedCashflow plannedCashflowRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "loan_id", nullable = true, insertable = false, updatable = false)
    private Loan loanRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "savings_contract_id", nullable = true, insertable = false, updatable = false)
    private SavingsContract savingsContractRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "securities_account_id", nullable = true, insertable = false, updatable = false)
    private SecuritiesAccount securitiesAccountRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "quote_id", nullable = true, insertable = false, updatable = false)
    private LoanRepaymentQuote quoteRef;
}
