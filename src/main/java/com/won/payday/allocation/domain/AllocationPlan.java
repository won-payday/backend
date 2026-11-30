package com.won.payday.allocation.domain;

import com.won.payday.ai.domain.AnalysisRun;
import com.won.payday.global.domain.BaseTimeEntity;
import com.won.payday.global.domain.FinanceEnums.PlanStatus;
import com.won.payday.member.domain.PaydayUser;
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

/** ERD v2.0 검토안 매핑. API/AI에 Entity를 직접 노출하지 않는다. */
@Entity
@Table(name = "allocation_plan", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"deposit_txn_id"})
    })
@Check(name = "ck_allocation_plan_erd_v2", constraints =
    "(deposit_amount > 0 AND principal_amount > 0 AND principal_amount <= deposit_amount)" + " AND " +
    "(next_payday > this_payday)" + " AND " +
    "(lock_version >= 0)" + " AND " +
    "(status NOT IN ('CONFIRMED','PARTIALLY_EXECUTED','COMPLETED') OR (confirmed_run_id IS NOT NULL AND confirmed_at IS NOT NULL))" + " AND " +
    "(status IN ('DRAFT', 'NEEDS_INPUT', 'READY_FOR_CONFIRMATION', 'INSUFFICIENT_FUNDS', 'BLOCKED', 'CONFIRMED', 'PARTIALLY_EXECUTED', 'COMPLETED', 'CANCELLED'))")
@Getter
@Setter
@NoArgsConstructor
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

    @Column(name = "confirmed_run_id", nullable = true)
    private Long confirmedRunId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "initial_proposal_json", nullable = true, columnDefinition = "JSONB")
    private String initialProposalJson;

    @Column(name = "confirmed_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime confirmedAt;

    @Column(name = "lock_version", nullable = false)
    private Integer lockVersion;

    // 식별자 필드는 쓰기 원천, 관계는 소유권 조회 및 FK 매핑에만 사용한다.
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

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "confirmed_run_id", nullable = true, insertable = false, updatable = false)
    private AnalysisRun confirmedRunRef;
}
