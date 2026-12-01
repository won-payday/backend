package com.won.payday.product.domain;

import com.won.payday.global.domain.FinanceEnums.VerificationStatus;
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
@Table(name = "product_terms", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"product_id", "terms_version"}),
        @UniqueConstraint(columnNames = {"product_id", "id"})
    })
@Check(name = "ck_product_terms_erd_v21", constraints =
    "(effective_to >= effective_from)" + " AND " +
    "(verification_status IN ('VERIFIED','PARTIAL','UNKNOWN'))" + " AND " +
    "(jsonb_typeof(rules_json) = 'object')")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ProductTerms {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "product_id", nullable = false)
    private Long productId;

    @Column(name = "terms_version", nullable = false, length = 64)
    private String termsVersion;

    @Column(name = "effective_from", nullable = true)
    private LocalDate effectiveFrom;

    @Column(name = "effective_to", nullable = true)
    private LocalDate effectiveTo;

    @Column(name = "applies_to_existing", nullable = true)
    private Boolean appliesToExisting;

    @Column(name = "existing_customer_rule", nullable = true, columnDefinition = "TEXT")
    private String existingCustomerRule;

    @Column(name = "source_url", nullable = true, columnDefinition = "TEXT")
    private String sourceUrl;

    @Column(name = "source_document", nullable = true, length = 100)
    private String sourceDocument;

    @Column(name = "source_clause", nullable = true, length = 100)
    private String sourceClause;

    @Column(name = "verified_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime verifiedAt;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "verification_status", nullable = false, length = 32)
    private VerificationStatus verificationStatus;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "rules_json", nullable = false, columnDefinition = "JSONB")
    private String rulesJson;

    // 식별자 필드가 쓰기 원천이며 연관관계는 읽기 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id", nullable = false, insertable = false, updatable = false)
    private FinancialProduct productRef;
}
