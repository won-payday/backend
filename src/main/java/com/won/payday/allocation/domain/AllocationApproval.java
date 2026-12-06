package com.won.payday.allocation.domain;

import jakarta.persistence.*;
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
@Table(name = "allocation_approval", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"approval_ref"}),
        @UniqueConstraint(columnNames = {"plan_id", "plan_version", "id"})
    })
@Check(name = "ck_allocation_approval_erd_v21", constraints =
    "(plan_version > 0)" + " AND " +
    "(jsonb_typeof(approved_snapshot_json) = 'object')" + " AND " +
    "((revoked_at IS NULL AND revocation_reason IS NULL) OR (revoked_at IS NOT NULL AND revocation_reason IS NOT NULL AND revoked_at >= approved_at))")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AllocationApproval {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "plan_id", nullable = false)
    private Long planId;

    @Column(name = "plan_version", nullable = false)
    private Long planVersion;

    @Column(name = "approval_ref", nullable = false, length = 128)
    private String approvalRef;

    @Column(name = "approved_at", nullable = false, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime approvedAt;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "approved_snapshot_json", nullable = false, columnDefinition = "JSONB")
    private String approvedSnapshotJson;

    @Column(name = "revoked_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime revokedAt;

    @Column(name = "revocation_reason", nullable = true, length = 64)
    private String revocationReason;

    public static AllocationApproval approve(AllocationPlan plan,String reference,OffsetDateTime time,String snapshot) {
        var a=new AllocationApproval();
        a.planId=plan.getId(); a.planVersion=plan.getPlanVersion(); a.approvalRef=reference;
        a.approvedAt=time; a.approvedSnapshotJson=snapshot;
        return a;
    }

    // 식별자 필드가 쓰기 원천이며 연관관계는 읽기 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "plan_id", nullable = false, insertable = false, updatable = false)
    private AllocationPlan planRef;
}
