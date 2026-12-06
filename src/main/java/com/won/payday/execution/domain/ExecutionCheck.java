package com.won.payday.execution.domain;

import com.won.payday.allocation.domain.AllocationApproval;
import com.won.payday.allocation.domain.AllocationItem;
import com.won.payday.allocation.domain.AllocationPlan;
import jakarta.persistence.*;
import java.time.OffsetDateTime;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Check;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** ERD v2.1 검토안 매핑. Entity를 REST/AI에 직접 반환하지 않는다. */
@Entity
@Table(name = "execution_check", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"item_id"}),
        @UniqueConstraint(columnNames = {"token_hash"})
    }, indexes = {
        @Index(name = "ix_execution_check_expiry", columnList = "expires_at")
    })
@Check(name = "ck_execution_check_erd_v21", constraints =
    "(token_hash ~ '^[0-9a-f]{64}$')" + " AND " +
    "(plan_version > 0 AND requested_amount > 0)" + " AND " +
    "(expires_at > issued_at)" + " AND " +
    "(jsonb_typeof(checked_snapshot_json) = 'object')")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ExecutionCheck {
    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @Column(name = "plan_id", nullable = false)
    private Long planId;

    @Column(name = "plan_version", nullable = false)
    private Long planVersion;

    @Column(name = "item_id", nullable = false)
    private Long itemId;

    @Column(name = "approval_id", nullable = false)
    private Long approvalId;

    @Getter(AccessLevel.NONE)
    @Column(name = "token_hash", nullable = false, length = 64)
    private String tokenHash;

    @Column(name = "requested_amount", nullable = false)
    private Long requestedAmount;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "checked_snapshot_json", nullable = false, columnDefinition = "JSONB")
    private String checkedSnapshotJson;

    @Column(name = "issued_at", nullable = false, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime issuedAt;

    @Column(name = "expires_at", nullable = false, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime expiresAt;

    public static ExecutionCheck issue(AllocationPlan plan,AllocationItem item,AllocationApproval approval,String tokenHash,
                                       long amount,String snapshot,OffsetDateTime issued,OffsetDateTime expires) {
        var check=new ExecutionCheck();
        check.id=UUID.randomUUID(); check.planId=plan.getId(); check.planVersion=plan.getPlanVersion();
        check.itemId=item.getId(); check.approvalId=approval.getId(); check.tokenHash=tokenHash;
        check.requestedAmount=amount; check.checkedSnapshotJson=snapshot; check.issuedAt=issued; check.expiresAt=expires;
        return check;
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
    @JoinColumn(name = "item_id", nullable = false, insertable = false, updatable = false)
    private AllocationItem itemRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "approval_id", nullable = false, insertable = false, updatable = false)
    private AllocationApproval approvalRef;

    /** 서버 토큰 검증 전용. 응답 또는 로그에 노출하지 않는다. */
    public String tokenHashForVerification() { return tokenHash; }
}
