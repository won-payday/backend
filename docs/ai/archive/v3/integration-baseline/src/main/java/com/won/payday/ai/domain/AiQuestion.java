package com.won.payday.ai.domain;

import com.won.payday.allocation.domain.AllocationPlan;
import com.won.payday.global.domain.FinanceEnums.QuestionStatus;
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
@Table(name = "ai_question", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"plan_id", "question_key"})
    })
@Check(name = "ck_ai_question_erd_v2", constraints =
    "(status IN ('OPEN', 'ANSWERED', 'SKIPPED', 'UNKNOWN'))")
@Getter
@Setter
@NoArgsConstructor
public class AiQuestion {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "run_id", nullable = false)
    private Long runId;

    @Column(name = "plan_id", nullable = false)
    private Long planId;

    @Column(name = "asked_by", nullable = false, length = 32)
    private String askedBy;

    @Column(name = "question_key", nullable = false, length = 128)
    private String questionKey;

    @Column(name = "question_text", nullable = false, columnDefinition = "TEXT")
    private String questionText;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "answer_json", nullable = true, columnDefinition = "JSONB")
    private String answerJson;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 32)
    private QuestionStatus status;

    @Column(name = "asked_at", nullable = false, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime askedAt;

    @Column(name = "answered_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime answeredAt;

    // 식별자 필드는 쓰기 원천, 관계는 소유권 조회 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "run_id", nullable = false, insertable = false, updatable = false)
    private AnalysisRun runRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "plan_id", nullable = false, insertable = false, updatable = false)
    private AllocationPlan planRef;
}
