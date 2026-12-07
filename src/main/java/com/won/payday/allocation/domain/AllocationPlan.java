package com.won.payday.allocation.domain;

import com.won.payday.global.domain.BaseTimeEntity;
import com.won.payday.global.domain.FinanceEnums.PlanStatus;
import com.won.payday.member.domain.PaydayUser;
import com.won.payday.transaction.domain.BankTransaction;
import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;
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
@Table(name = "allocation_plan", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"deposit_txn_id"}),
        @UniqueConstraint(columnNames = {"applied_session_id"})
    })
@Check(name = "ck_allocation_plan_erd_v21", constraints =
    "(deposit_amount > 0 AND principal_amount > 0 AND principal_amount <= deposit_amount)" + " AND " +
    "(next_payday > this_payday)" + " AND " +
    "(lock_version >= 0)" + " AND " +
    "(status IN ('READY_FOR_CONFIRMATION','CONFIRMED','PARTIALLY_EXECUTED','COMPLETED','CANCELLED'))" + " AND " +
    "(status NOT IN ('CONFIRMED','PARTIALLY_EXECUTED','COMPLETED') OR confirmed_at IS NOT NULL)" + " AND " +
    "(status <> 'READY_FOR_CONFIRMATION' OR confirmed_at IS NULL)" + " AND " +
    "(plan_version > 0 AND applied_data_version > 0)" + " AND " +
    "(selected_role IN ('pudding','wibee','dooji'))" + " AND " +
    "(applied_at >= selected_at)" + " AND " +
    "(confirmed_at IS NULL OR confirmed_at >= applied_at)" + " AND " +
    "(apply_request_fingerprint ~ '^[0-9a-f]{64}
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AllocationPlan extends BaseTimeEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "deposit_txn_id", nullable = false)
    private Long depositTxnId;

    @Column(name = "deposit_amount", nullable = false)
    private Long depositAmount;

    @Column(name = "principal_amount", nullable = false)
    private Long principalAmount;

    @Column(name = "this_payday", nullable = false)
    private LocalDate thisPayday;

    @Column(name = "next_payday", nullable = false)
    private LocalDate nextPayday;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 32)
    private PlanStatus status;

    @Column(name = "confirmed_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime confirmedAt;

    @Version
    @Setter(AccessLevel.NONE)
    @Column(name = "lock_version", nullable = false)
    private Integer lockVersion;

    @Column(name = "selected_at", nullable = false, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime selectedAt;

    @ColumnDefault("1")
    @Column(name = "plan_version", nullable = false)
    private Long planVersion = 1L;

    @Column(name = "selected_role", nullable = false, length = 32)
    private String selectedRole;

    @Column(name = "applied_at", nullable = false, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime appliedAt;

    @Column(name = "applied_data_version", nullable = false)
    private Long appliedDataVersion;

    @Column(name = "calculation_policy_version", nullable = false, length = 128)
    private String calculationPolicyVersion;

    @Column(name = "score_policy_version", nullable = false, length = 128)
    private String scorePolicyVersion;

    @Column(name = "applied_session_id", nullable = false)
    private UUID appliedSessionId;

    @Column(name = "apply_request_fingerprint", nullable = false, length = 64)
    private String applyRequestFingerprint;

    /** 적용 시 검증한 금융 원천 시각. 기존 계획은 확인 불가하면 null로 유지한다. */
    @Column(name = "applied_source_as_of", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime appliedSourceAsOf;

    /** 신규 계획에만 기록하는 적용 당시 미배분액. 기존 계획은 NULL 그대로 보존. */
    @Column(name = "unallocated_amount")
    private Long unallocatedAmount;

    public long appliedUnallocatedKrw() {
        return unallocatedAmount == null ? depositAmount - principalAmount : unallocatedAmount;
    }

    public static AllocationPlan firstApplication(long owner, long depositTxnId, long depositAmount,
            long principalAmount, long unallocatedAmount, LocalDate thisPayday, LocalDate nextPayday, String selectedRole,
            OffsetDateTime appliedAt, OffsetDateTime sourceAsOf, long dataVersion,
            String calculationPolicy, String scorePolicy, UUID sessionId, String fingerprint) {
        if (depositAmount <= 0 || principalAmount <= 0 || principalAmount > depositAmount
                || unallocatedAmount < 0 || unallocatedAmount > depositAmount - principalAmount)
            throw new IllegalArgumentException("잘못된 적용 원금 또는 미배분액");
        var plan = new AllocationPlan();
        plan.userId = owner;
        plan.depositTxnId = depositTxnId;
        plan.depositAmount = depositAmount;
        plan.principalAmount = principalAmount;
        plan.unallocatedAmount = unallocatedAmount;
        plan.thisPayday = thisPayday;
        plan.nextPayday = nextPayday;
        plan.selectedRole = selectedRole;
        plan.status = PlanStatus.READY_FOR_CONFIRMATION;
        // 최종 확정 요청에서 선택을 수락한 시각이며, 최초 UI 클릭 시각으로 해석하지 않는다.
        plan.selectedAt = appliedAt;
        plan.appliedAt = appliedAt;
        plan.appliedSourceAsOf = java.util.Objects.requireNonNull(sourceAsOf);
        plan.appliedDataVersion = dataVersion;
        plan.calculationPolicyVersion = calculationPolicy;
        plan.scorePolicyVersion = scorePolicy;
        plan.appliedSessionId = sessionId;
        plan.applyRequestFingerprint = fingerprint;
        return plan;
    }

    // 식별자 필드가 쓰기 원천이며 연관관계는 읽기 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, insertable = false, updatable = false)
    private PaydayUser userRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "deposit_txn_id", nullable = false, insertable = false, updatable = false)
    private BankTransaction depositTxnRef;
}
)" + " AND " +
    "(unallocated_amount IS NULL OR (unallocated_amount >= 0 AND unallocated_amount <= deposit_amount - principal_amount))")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AllocationPlan extends BaseTimeEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "deposit_txn_id", nullable = false)
    private Long depositTxnId;

    @Column(name = "deposit_amount", nullable = false)
    private Long depositAmount;

    @Column(name = "principal_amount", nullable = false)
    private Long principalAmount;

    @Column(name = "this_payday", nullable = false)
    private LocalDate thisPayday;

    @Column(name = "next_payday", nullable = false)
    private LocalDate nextPayday;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 32)
    private PlanStatus status;

    @Column(name = "confirmed_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime confirmedAt;

    @Version
    @Setter(AccessLevel.NONE)
    @Column(name = "lock_version", nullable = false)
    private Integer lockVersion;

    @Column(name = "selected_at", nullable = false, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime selectedAt;

    @ColumnDefault("1")
    @Column(name = "plan_version", nullable = false)
    private Long planVersion = 1L;

    @Column(name = "selected_role", nullable = false, length = 32)
    private String selectedRole;

    @Column(name = "applied_at", nullable = false, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime appliedAt;

    @Column(name = "applied_data_version", nullable = false)
    private Long appliedDataVersion;

    @Column(name = "calculation_policy_version", nullable = false, length = 128)
    private String calculationPolicyVersion;

    @Column(name = "score_policy_version", nullable = false, length = 128)
    private String scorePolicyVersion;

    @Column(name = "applied_session_id", nullable = false)
    private UUID appliedSessionId;

    @Column(name = "apply_request_fingerprint", nullable = false, length = 64)
    private String applyRequestFingerprint;

    /** 적용 시 검증한 금융 원천 시각. 기존 계획은 확인 불가하면 null로 유지한다. */
    @Column(name = "applied_source_as_of", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime appliedSourceAsOf;

    public static AllocationPlan firstApplication(long owner, long depositTxnId, long depositAmount,
            long principalAmount, LocalDate thisPayday, LocalDate nextPayday, String selectedRole,
            OffsetDateTime appliedAt, OffsetDateTime sourceAsOf, long dataVersion,
            String calculationPolicy, String scorePolicy, UUID sessionId, String fingerprint) {
        var plan = new AllocationPlan();
        plan.userId = owner;
        plan.depositTxnId = depositTxnId;
        plan.depositAmount = depositAmount;
        plan.principalAmount = principalAmount;
        plan.thisPayday = thisPayday;
        plan.nextPayday = nextPayday;
        plan.selectedRole = selectedRole;
        plan.status = PlanStatus.READY_FOR_CONFIRMATION;
        // 최종 확정 요청에서 선택을 수락한 시각이며, 최초 UI 클릭 시각으로 해석하지 않는다.
        plan.selectedAt = appliedAt;
        plan.appliedAt = appliedAt;
        plan.appliedSourceAsOf = java.util.Objects.requireNonNull(sourceAsOf);
        plan.appliedDataVersion = dataVersion;
        plan.calculationPolicyVersion = calculationPolicy;
        plan.scorePolicyVersion = scorePolicy;
        plan.appliedSessionId = sessionId;
        plan.applyRequestFingerprint = fingerprint;
        return plan;
    }

    // 식별자 필드가 쓰기 원천이며 연관관계는 읽기 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, insertable = false, updatable = false)
    private PaydayUser userRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "deposit_txn_id", nullable = false, insertable = false, updatable = false)
    private BankTransaction depositTxnRef;
}
