package com.won.payday.product.domain;

import com.won.payday.global.domain.FinanceEnums.ProductCodeKind;
import jakarta.persistence.*;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** ERD v2.0 검토안 매핑. API/AI에 Entity를 직접 노출하지 않는다. */
@Entity
@Table(name = "product_code", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"source_system", "source_institution_code", "source_product_code", "code_kind"})
    })
@Getter
@Setter
@NoArgsConstructor
public class ProductCode {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "product_id", nullable = false)
    private Long productId;

    @Column(name = "source_system", nullable = false, length = 64)
    private String sourceSystem;

    @Column(name = "source_institution_code", nullable = false, length = 64)
    private String sourceInstitutionCode;

    @Column(name = "source_product_code", nullable = false, length = 128)
    private String sourceProductCode;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "code_kind", nullable = false, length = 32)
    private ProductCodeKind codeKind;

    @Column(name = "verified_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime verifiedAt;

    // 식별자 필드는 쓰기 원천, 관계는 소유권 조회 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id", nullable = false, insertable = false, updatable = false)
    private FinancialProduct productRef;
}
