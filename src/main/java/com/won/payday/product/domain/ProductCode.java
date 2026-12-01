package com.won.payday.product.domain;

import com.won.payday.global.domain.FinanceEnums.ProductCodeKind;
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
@Table(name = "product_code", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"source_system", "source_institution_code", "source_product_code", "code_kind"})
    })
@Check(name = "ck_product_code_erd_v21", constraints =
    "(code_kind IN ('FSS_PRODUCT','BANK_PRODUCT','FUND_CLASS','STANDARD_FUND','OTHER'))")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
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

    // 식별자 필드가 쓰기 원천이며 연관관계는 읽기 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id", nullable = false, insertable = false, updatable = false)
    private FinancialProduct productRef;
}
