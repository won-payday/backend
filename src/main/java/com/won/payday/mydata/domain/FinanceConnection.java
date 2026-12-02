package com.won.payday.mydata.domain;

import com.won.payday.global.domain.FinanceEnums.FinanceConnectionStatus;
import com.won.payday.global.domain.UpdatedTimeEntity;
import com.won.payday.member.domain.PaydayUser;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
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
@Table(name = "finance_connection", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"user_id", "institution_code"})
    })
@Check(name = "ck_finance_connection_erd_v21", constraints =
    "(status IN ('CONNECTED','NOT_CONNECTED','REVOKED','UNKNOWN'))" + " AND " +
    "(status <> 'CONNECTED' OR consented_at IS NOT NULL)" + " AND " +
    "(status <> 'REVOKED' OR revoked_at IS NOT NULL)" + " AND " +
    "(consent_scopes IS NULL OR jsonb_typeof(consent_scopes) = 'array')" + " AND " +
    "(terms_version IS NULL OR btrim(terms_version) <> '')" + " AND " +
    "(consent_expires_at IS NULL OR (consented_at IS NOT NULL AND consent_expires_at > consented_at))" + " AND " +
    "(status <> 'CONNECTED' OR (consent_scopes IS NOT NULL AND consent_scopes <> '[]'::jsonb AND terms_version IS NOT NULL AND consent_expires_at IS NOT NULL AND revoked_at IS NULL))" + " AND " +
    "(revoked_at IS NULL OR consented_at IS NULL OR revoked_at >= consented_at)")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class FinanceConnection extends UpdatedTimeEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "institution_code", nullable = false, length = 64)
    private String institutionCode;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 32)
    private FinanceConnectionStatus status;

    @Column(name = "consented_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime consentedAt;

    @Column(name = "revoked_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime revokedAt;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "consent_scopes", nullable = true, columnDefinition = "JSONB")
    private String consentScopes;

    @Column(name = "terms_version", nullable = true, length = 128)
    private String termsVersion;

    @Column(name = "consent_expires_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime consentExpiresAt;

    public static FinanceConnection forCustomer(long userId, String institutionCode) {
        FinanceConnection connection = new FinanceConnection();
        connection.setUserId(userId);
        connection.setInstitutionCode(institutionCode);
        connection.setStatus(FinanceConnectionStatus.NOT_CONNECTED);
        return connection;
    }

    // 식별자 필드가 쓰기 원천이며 연관관계는 읽기 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, insertable = false, updatable = false)
    private PaydayUser userRef;
}
