package com.won.payday.execution.domain;

import com.won.payday.account.domain.LoanRepaymentQuote;
import com.won.payday.allocation.domain.AllocationApproval;
import com.won.payday.allocation.domain.AllocationItem;
import com.won.payday.allocation.domain.AllocationPlan;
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
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** ERD v2.1 검토안 매핑. Entity를 REST/AI에 직접 반환하지 않는다. */
@Entity
@Table(name = "allocation_execution", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"idempotency_key"}),
        @UniqueConstraint(columnNames = {"mock_result_key"}),
        @UniqueConstraint(columnNames = {"item_id", "mock_transaction_id"}),
        @UniqueConstraint(columnNames = {"check_ref"})
    }, indexes = {
        @Index(name = "ix_execution_item", columnList = "item_id, status"),
        @Index(name = "ix_execution_plan_status", columnList = "plan_id, status")
    })
@Check(name = "ck_allocation_execution_erd_v21", constraints =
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
    "(execution_kind <> 'OBSERVED_SETTLEMENT' OR mock_transaction_id IS NOT NULL)" + " AND " +
    "(execution_kind <> 'MOCK_APPROVED' OR (request_fingerprint IS NOT NULL AND request_fingerprint ~ '^[0-9a-f]{64}$'))" + " AND " +
    "(execution_kind <> 'MOCK_APPROVED' OR status IN ('EXECUTED','PARTIALLY_EXECUTED') OR (mock_transaction_id IS NULL AND mock_result_key IS NULL AND executed_at IS NULL))" + " AND " +
    "(execution_kind <> 'MOCK_APPROVED' OR status NOT IN ('FAILED','DEFERRED') OR failure_code IS NOT NULL)" + " AND " +
    "(execution_kind <> 'MOCK_APPROVED' OR status <> 'PENDING' OR failure_code IS NULL)" + " AND " +
    "(plan_version > 0)" + " AND " +
    "(execution_kind <> 'MOCK_APPROVED' OR (approval_id IS NOT NULL AND check_ref IS NOT NULL AND accepted_snapshot_json IS NOT NULL AND jsonb_typeof(accepted_snapshot_json) = 'object'))" + " AND " +
    "(execution_kind <> 'OBSERVED_SETTLEMENT' OR (approval_id IS NULL AND check_ref IS NULL AND accepted_snapshot_json IS NULL))")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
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

    @Column(name = "quote_id", nullable = true)
    private Long quoteId;

    @Column(name = "idempotency_key", nullable = false, length = 128)
    private String idempotencyKey;

    @Column(name = "request_fingerprint", nullable = true, length = 64)
    private String requestFingerprint;

    @ColumnDefault("CURRENT_TIMESTAMP")
    @Column(name = "accepted_at", nullable = false, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime acceptedAt;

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

    @Column(name = "plan_id", nullable = false)
    private Long planId;

    @Column(name = "plan_version", nullable = false)
    private Long planVersion;

    @Column(name = "approval_id", nullable = true)
    private Long approvalId;

    @Column(name = "check_ref", nullable = true, length = 128)
    private String checkRef;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "accepted_snapshot_json", nullable = true, columnDefinition = "JSONB")
    private String acceptedSnapshotJson;

    public static AllocationExecution pending(long plan,long version,long item,long approval,Long quote,
            String keyHash,String fingerprint,String checkId,String snapshot,OffsetDateTime accepted,
            OffsetDateTime approved,OffsetDateTime checked,long requested,long available) {
        var e=new AllocationExecution();
        e.planId=plan; e.planVersion=version; e.itemId=item; e.approvalId=approval; e.quoteId=quote;
        e.executionKind=ExecutionKind.MOCK_APPROVED; e.status=ExecutionStatus.PENDING;
        e.idempotencyKey=keyHash; e.requestFingerprint=fingerprint; e.checkRef=checkId;
        e.acceptedSnapshotJson=snapshot; e.acceptedAt=accepted; e.approvedAt=approved; e.checkedAt=checked;
        e.requestedAmount=requested; e.availableAmountAtCheck=available;
        return e;
    }

    // 식별자 필드가 쓰기 원천이며 연관관계는 읽기 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "item_id", nullable = false, insertable = false, updatable = false)
    private AllocationItem itemRef;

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

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "plan_id", nullable = false, insertable = false, updatable = false)
    private AllocationPlan planRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "approval_id", nullable = true, insertable = false, updatable = false)
    private AllocationApproval approvalRef;
}
