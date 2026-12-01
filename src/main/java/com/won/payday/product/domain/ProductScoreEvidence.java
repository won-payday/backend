package com.won.payday.product.domain;

import com.won.payday.global.domain.CreatedTimeEntity;
import jakarta.persistence.*;
import java.time.LocalDate;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Check;

/** ERD v2.1 검토안 매핑. Entity를 REST/AI에 직접 반환하지 않는다. */
@Entity
@Table(name = "product_score_evidence", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"product_id", "policy_version", "evidence_key"}),
        @UniqueConstraint(columnNames = {"product_id", "id"})
    })
@Check(name = "ck_product_score_evidence_erd_v21", constraints =
    "(instrument_kind IN ('DEPOSIT_CASH','FUND_ETF','DOMESTIC_STOCK','FOREIGN_STOCK','DOMESTIC_BOND','GOVERNMENT_BOND','OTHER'))" + " AND " +
    "(rating_status IN ('RATED','OFFICIALLY_UNRATED','NOT_FOUND','NOT_APPLICABLE','UNKNOWN'))" + " AND " +
    "(basis_type IN ('OFFICIAL','SERVICE_ASSUMPTION','UNKNOWN'))" + " AND " +
    "(official_risk_grade BETWEEN 1 AND 6)" + " AND " +
    "(internal_score BETWEEN 1 AND 6)" + " AND " +
    "((score_status = 'CLASSIFIED' AND internal_score IS NOT NULL AND basis_type <> 'UNKNOWN') OR (score_status = 'UNCLASSIFIED' AND internal_score IS NULL))" + " AND " +
    "(instrument_kind <> 'FUND_ETF' OR score_status <> 'CLASSIFIED' OR (official_risk_grade IS NOT NULL AND internal_score = 7 - official_risk_grade))" + " AND " +
    "(rating_status <> 'RATED' OR credit_rating IS NOT NULL)" + " AND " +
    "(rating_status <> 'OFFICIALLY_UNRATED' OR credit_rating IS NULL)" + " AND " +
    "(instrument_kind <> 'DOMESTIC_BOND' OR score_status <> 'CLASSIFIED' OR (isin IS NOT NULL AND bond_issue_no IS NOT NULL AND source_as_of IS NOT NULL AND source_url IS NOT NULL AND ((rating_status = 'RATED' AND rating_agency IS NOT NULL) OR rating_status = 'OFFICIALLY_UNRATED')))")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ProductScoreEvidence extends CreatedTimeEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "product_id", nullable = false)
    private Long productId;

    @Column(name = "policy_version", nullable = false, length = 64)
    private String policyVersion;

    @Column(name = "instrument_kind", nullable = false, length = 32)
    private String instrumentKind;

    @Column(name = "isin", nullable = true, length = 64)
    private String isin;

    @Column(name = "bond_issue_no", nullable = true, length = 64)
    private String bondIssueNo;

    @Column(name = "official_risk_grade", nullable = true)
    private Integer officialRiskGrade;

    @Column(name = "credit_rating", nullable = true, length = 32)
    private String creditRating;

    @Column(name = "rating_agency", nullable = true, length = 100)
    private String ratingAgency;

    @Column(name = "rating_status", nullable = false, length = 32)
    private String ratingStatus;

    @Column(name = "internal_score", nullable = true)
    private Short internalScore;

    @Column(name = "score_status", nullable = false, length = 32)
    private String scoreStatus;

    @Column(name = "basis_type", nullable = false, length = 32)
    private String basisType;

    @Column(name = "source_url", nullable = true, columnDefinition = "TEXT")
    private String sourceUrl;

    @Column(name = "source_as_of", nullable = true)
    private LocalDate sourceAsOf;

    @Column(name = "evidence_key", nullable = false, length = 128)
    private String evidenceKey;

    // 식별자 필드가 쓰기 원천이며 연관관계는 읽기 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id", nullable = false, insertable = false, updatable = false)
    private FinancialProduct productRef;
}
