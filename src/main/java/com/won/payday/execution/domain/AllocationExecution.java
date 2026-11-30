package com.won.payday.execution.domain;

import com.won.payday.account.domain.LoanRepaymentQuote;
import com.won.payday.ai.domain.AnalysisRun;
import com.won.payday.allocation.domain.AllocationItem;
import com.won.payday.global.domain.FinanceEnums.ExecutionKind;
import com.won.payday.global.domain.FinanceEnums.ExecutionStatus;
import com.won.payday.transaction.domain.BankTransaction;
import jakarta.persistence.*;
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
@Table(name = "allocation_execution", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"idempotency_key"}),
        @UniqueConstraint(columnNames = {"mock_result_key"}),
        @UniqueConstraint(columnNames = {"item_id", "mock_transaction_id"})
    }, indexes = {
        @Index(name = "ix_execution_item", columnList = "item_id, status")
    })
@Check(name = "ck_allocation_execution_erd_v2", constraints =
    "(requested_amount > 0)" + " AND " +
    "(available_amount_at_check >= 0)" + " AND " +
    "(executed_amount >= 0)" + " AND " +
    "(principal_amount >= 0)" + " AND " +
    "(fee_amount >= 0)" + " AND " +
    "(settlement_interest_amount >= 0)" + " AND " +
    "(other_settlement_amount >= 0)" + " AND " +
    "(executed_amount <= requested_amount)" + " AND " +
    "(execution_kind = 'OBSERVED_SETTLEMENT' OR executed_amount <= available_amount_at_check)" + " AND " +
    "((status IN ('EXECUTED','PARTIALLY_EXECUTED') AND executed_amount IS NOT NULL AND executed_amount > 0 AND executed_at IS NOT NULL AND (execution_kind = 'OBSERVED_SETTLEMENT' OR (checked_at IS NOT NULL AND available_amount_at_check IS NOT NULL)) AND mock_result_key IS NOT NULL) OR (status IN ('PENDING','DEFERRED','FAILED') AND executed_amount IS NULL))" + " AND " +
    "(status <> 'EXECUTED' OR executed_amount = requested_amount)" + " AND " +
    "(status <> 'PARTIALLY_EXECUTED' OR executed_amount < requested_amount)" + " AND " +
    "(execution_kind IN ('MOCK_APPROVED', 'OBSERVED_SETTLEMENT'))" + " AND " +
    "(execution_kind <> 'MOCK_APPROVED' OR approved_at IS NOT NULL)" + " AND " +
    "(execution_kind <> 'OBSERVED_SETTLEMENT' OR mock_transaction_id IS NOT NULL)")
@Getter
@Setter
@NoArgsConstructor
public class AllocationExecution {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "item_id", nullable = false)
    private Long itemId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "execution_kind", nullable = false, length = 32)
    private ExecutionKind executionKind;

    @Column(name = "recheck_run_id", nullable = true)
    private Long recheckRunId;

    @Column(name = "quote_id", nullable = true)
    private Long quoteId;

    @Column(name = "idempotency_key", nullable = false, length = 128)
    private String idempotencyKey;

    @Column(name = "requested_amount", nullable = false)
    private Long requestedAmount;

    @Column(name = "available_amount_at_check", nullable = true)
    private Long availableAmountAtCheck;

    @Column(name = "executed_amount", nullable = true)
    private Long executedAmount;

    @Column(name = "principal_amount", nullable = true)
    private Long principalAmount;

    @Column(name = "fee_amount", nullable = true)
    private Long feeAmount;

    @Column(name = "settlement_interest_amount", nullable = true)
    private Long settlementInterestAmount;

    @Column(name = "other_settlement_amount", nullable = true)
    private Long otherSettlementAmount;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 32)
    private ExecutionStatus status;

    @Column(name = "mock_transaction_id", nullable = true)
    private Long mockTransactionId;

    @Column(name = "mock_result_key", nullable = true, length = 128)
    private String mockResultKey;

    @Column(name = "approved_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime approvedAt;

    @Column(name = "checked_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime checkedAt;

    @Column(name = "executed_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime executedAt;

    @Column(name = "failure_code", nullable = true, length = 64)
    private String failureCode;

    // 식별자 필드는 쓰기 원천, 관계는 소유권 조회 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "item_id", nullable = false, insertable = false, updatable = false)
    private AllocationItem itemRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "recheck_run_id", nullable = true, insertable = false, updatable = false)
    private AnalysisRun recheckRunRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "quote_id", nullable = true, insertable = false, updatable = false)
    private LoanRepaymentQuote quoteRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "mock_transaction_id", nullable = true, insertable = false, updatable = false)
    private BankTransaction mockTransactionRef;
}
