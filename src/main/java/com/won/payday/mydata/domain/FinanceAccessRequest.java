package com.won.payday.mydata.domain;

import com.won.payday.member.domain.PaydayUser;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.OffsetDateTime;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Check;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** #16 추가 검토안: 금융 원천과 분리된 고객별 불변 동의/조회 요청 증빙. */
@Entity
@Table(name = "finance_access_request", uniqueConstraints = {
    @UniqueConstraint(columnNames = {"user_id", "operation", "request_key_hash"}),
    @UniqueConstraint(columnNames = {"request_ref"})
})
@Check(name = "ck_finance_access_request_erd_v21", constraints =
    "(operation IN ('CONSENT','SYNC','EXPENSE','ONBOARDING')) AND " +
    "((operation='CONSENT' AND institution_code IS NOT NULL) OR (operation IN ('SYNC','EXPENSE','ONBOARDING') AND institution_code IS NULL)) AND " +
    "(request_key_hash ~ '^[0-9a-f]{64}$') AND " +
    "(request_fingerprint ~ '^[0-9a-f]{64}$') AND " +
    "(jsonb_typeof(payload_json) = 'object')")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class FinanceAccessRequest {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    private Long id;
    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;
    @Column(name = "operation", nullable = false, length = 16, updatable = false)
    private String operation;
    @Column(name = "institution_code", length = 64, updatable = false)
    private String institutionCode;
    @Column(name = "request_key_hash", nullable = false, length = 64, updatable = false)
    private String requestKeyHash;
    @Column(name = "request_fingerprint", nullable = false, length = 64, updatable = false)
    private String requestFingerprint;
    @Column(name = "request_ref", nullable = false, updatable = false)
    private UUID requestRef;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "payload_json", nullable = false, columnDefinition = "JSONB", updatable = false)
    private String payloadJson;
    @Column(name = "created_at", nullable = false, columnDefinition = "TIMESTAMPTZ", updatable = false)
    private OffsetDateTime createdAt;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, insertable = false, updatable = false)
    @Getter(AccessLevel.NONE)
    private PaydayUser userRef;

    public static FinanceAccessRequest create(long owner, String operation, String institutionCode,
            String keyHash, String fingerprint, UUID ref, String payload, OffsetDateTime now) {
        var row = new FinanceAccessRequest();
        row.userId = owner;
        row.operation = operation;
        row.institutionCode = institutionCode;
        row.requestKeyHash = keyHash;
        row.requestFingerprint = fingerprint;
        row.requestRef = ref;
        row.payloadJson = payload;
        row.createdAt = now;
        return row;
    }
}
