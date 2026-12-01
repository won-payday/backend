package com.won.payday.account.domain;

import com.won.payday.global.domain.FinanceEnums.SavingsBenefitProgressSourceType;
import com.won.payday.global.domain.FinanceEnums.SavingsBenefitProgressStatus;
import com.won.payday.product.domain.ProductTerms;
import com.won.payday.product.domain.SavingsBenefit;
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

/** ERD v2.1 검토안 매핑. Entity를 REST/AI에 직접 반환하지 않는다. */
@Entity
@Table(name = "savings_benefit_progress", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"contract_id", "benefit_id"})
    })
@Check(name = "ck_savings_benefit_progress_erd_v21", constraints =
    "(recognition_end_date >= recognition_start_date)" + " AND " +
    "(recognized_amount >= 0)" + " AND " +
    "(recognized_count >= 0)" + " AND " +
    "(status IN ('MET', 'NOT_MET', 'CONDITIONAL', 'UNKNOWN'))")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SavingsBenefitProgress {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "contract_id", nullable = false)
    private Long contractId;

    @Column(name = "terms_id", nullable = false)
    private Long termsId;

    @Column(name = "benefit_id", nullable = false)
    private Long benefitId;

    @Column(name = "recognition_start_date", nullable = true)
    private LocalDate recognitionStartDate;

    @Column(name = "recognition_end_date", nullable = true)
    private LocalDate recognitionEndDate;

    @Column(name = "deadline", nullable = true)
    private LocalDate deadline;

    @Column(name = "assessment_date", nullable = true)
    private LocalDate assessmentDate;

    @Column(name = "recognized_amount", nullable = true)
    private Long recognizedAmount;

    @Column(name = "recognized_count", nullable = true)
    private Integer recognizedCount;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 32)
    private SavingsBenefitProgressStatus status;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "evidence_json", nullable = true, columnDefinition = "JSONB")
    private String evidenceJson;

    @Column(name = "evaluated_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime evaluatedAt;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "source_type", nullable = false, length = 32)
    private SavingsBenefitProgressSourceType sourceType;

    // 식별자 필드가 쓰기 원천이며 연관관계는 읽기 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "contract_id", nullable = false, insertable = false, updatable = false)
    private SavingsContract contractRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "terms_id", nullable = false, insertable = false, updatable = false)
    private ProductTerms termsRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "benefit_id", nullable = false, insertable = false, updatable = false)
    private SavingsBenefit benefitRef;
}
