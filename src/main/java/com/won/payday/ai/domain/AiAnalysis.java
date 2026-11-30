package com.won.payday.ai.domain;

import com.won.payday.global.domain.CreatedTimeEntity;
import com.won.payday.global.domain.FinanceEnums.AgentAnalysisStatus;
import com.won.payday.global.domain.FinanceEnums.AgentType;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Check;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** ERD v2.0 검토안 매핑. API/AI에 Entity를 직접 노출하지 않는다. */
@Entity
@Table(name = "ai_analysis", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"run_id", "agent_type", "attempt_no"})
    })
@Check(name = "ck_ai_analysis_erd_v2", constraints =
    "(attempt_no > 0)" + " AND " +
    "(status IN ('SUCCESS', 'NOT_APPLICABLE', 'NEEDS_INPUT', 'NEEDS_REANALYSIS', 'BLOCKED', 'FAILED'))")
@Getter
@Setter
@NoArgsConstructor
public class AiAnalysis extends CreatedTimeEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "run_id", nullable = false)
    private Long runId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "agent_type", nullable = false, length = 32)
    private AgentType agentType;

    @Column(name = "attempt_no", nullable = false)
    private Integer attemptNo;

    @Column(name = "model_name", nullable = true, length = 100)
    private String modelName;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 32)
    private AgentAnalysisStatus status;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "result_json", nullable = true, columnDefinition = "JSONB")
    private String resultJson;

    @Column(name = "error_code", nullable = true, length = 64)
    private String errorCode;

    @Column(name = "one_line_reason", nullable = true, columnDefinition = "TEXT")
    private String oneLineReason;

    // 식별자 필드는 쓰기 원천, 관계는 소유권 조회 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "run_id", nullable = false, insertable = false, updatable = false)
    private AnalysisRun runRef;
}
