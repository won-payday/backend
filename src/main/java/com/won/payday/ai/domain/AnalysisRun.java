package com.won.payday.ai.domain;

import com.won.payday.allocation.domain.AllocationPlan;
import com.won.payday.global.domain.CreatedTimeEntity;
import com.won.payday.global.domain.FinanceEnums.AnalysisArchitecture;
import com.won.payday.global.domain.FinanceEnums.AnalysisMode;
import com.won.payday.global.domain.FinanceEnums.RunStatus;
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
@Table(name = "analysis_run", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"plan_id", "revision"}),
        @UniqueConstraint(columnNames = {"plan_id", "id"})
    })
@Check(name = "ck_analysis_run_erd_v2", constraints =
    "(revision > 0)" + " AND " +
    "(mode IN ('INITIAL', 'REANALYSIS', 'USER_EDIT', 'EXECUTION_RECHECK'))" + " AND " +
    "(architecture IN ('SPECIALISTS', 'SINGLE', 'PERSONAS'))" + " AND " +
    "(validation_status = 'NOT_INDEPENDENTLY_VERIFIED')" + " AND " +
    "(status IN ('RUNNING', 'SUCCESS', 'NEEDS_INPUT', 'NEEDS_REANALYSIS', 'BLOCKED', 'FAILED'))" + " AND " +
    "(status NOT IN ('SUCCESS','NEEDS_INPUT','NEEDS_REANALYSIS') OR input_snapshot_json IS NOT NULL)")
@Getter
@Setter
@NoArgsConstructor
public class AnalysisRun extends CreatedTimeEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "plan_id", nullable = false)
    private Long planId;

    @Column(name = "revision", nullable = false)
    private Integer revision;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "mode", nullable = false, length = 32)
    private AnalysisMode mode;

    @Column(name = "parent_run_id", nullable = true)
    private Long parentRunId;

    @Column(name = "data_as_of", nullable = false, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime dataAsOf;

    @Column(name = "comparison_end_date", nullable = false)
    private LocalDate comparisonEndDate;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "input_snapshot_json", nullable = true, columnDefinition = "JSONB")
    private String inputSnapshotJson;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "user_edit_json", nullable = true, columnDefinition = "JSONB")
    private String userEditJson;

    @Column(name = "prompt_version", nullable = false, length = 64)
    private String promptVersion;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "architecture", nullable = false, length = 32)
    private AnalysisArchitecture architecture;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 32)
    private RunStatus status;

    @Column(name = "validation_status", nullable = false, length = 32)
    private String validationStatus;

    @Column(name = "is_current", nullable = false)
    private Boolean isCurrent;

    @Column(name = "completed_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime completedAt;

    // 식별자 필드는 쓰기 원천, 관계는 소유권 조회 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "plan_id", nullable = false, insertable = false, updatable = false)
    private AllocationPlan planRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "parent_run_id", nullable = true, insertable = false, updatable = false)
    private AnalysisRun parentRunRef;
}
