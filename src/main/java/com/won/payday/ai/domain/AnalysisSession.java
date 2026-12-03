package com.won.payday.ai.domain;

import com.won.payday.global.domain.FinanceEnums.AnalysisSessionStatus;
import com.won.payday.member.domain.PaydayUser;
import com.won.payday.transaction.domain.BankTransaction;
import jakarta.persistence.*;
import java.time.OffsetDateTime;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Check;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * ERD v2.1 임시 분석 세션. 생성·갱신·만료·작업권 시각은 서비스에서 함께 관리한다.
 * 조회만으로 유휴 만료를 연장하지 않도록 일반 Auditing 상속을 사용하지 않는다.
 * Entity를 REST/AI에 직접 반환하지 않는다.
 */
@Entity
@Table(name = "analysis_session", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"deposit_txn_id"})
    }, indexes = {
        @Index(name = "ix_analysis_session_expiry", columnList = "expires_at")
    })
@Check(name = "ck_analysis_session_erd_v21", constraints =
    "(principal_amount > 0)" + " AND " +
    "(data_version > 0 AND schema_version > 0 AND lock_version >= 0)" + " AND " +
    "(status IN ('RUNNING','NEEDS_INPUT','READY','BLOCKED','FAILED'))" + " AND " +
    "(jsonb_typeof(session_data) = 'object')" + " AND " +
    "(created_at <= updated_at AND updated_at < expires_at AND expires_at <= absolute_expires_at)" + " AND " +
    "((work_token IS NULL AND work_expires_at IS NULL) OR (work_token IS NOT NULL AND work_expires_at IS NOT NULL AND status = 'RUNNING' AND work_expires_at <= expires_at))")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AnalysisSession {
    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "deposit_txn_id", nullable = false)
    private Long depositTxnId;

    @Column(name = "principal_amount", nullable = false)
    private Long principalAmount;

    @ColumnDefault("1")
    @Column(name = "data_version", nullable = false)
    private Long dataVersion = 1L;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 32)
    private AnalysisSessionStatus status;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "session_data", nullable = false, columnDefinition = "JSONB")
    private String sessionData;

    @ColumnDefault("1")
    @Column(name = "schema_version", nullable = false)
    private Integer schemaVersion = 1;

    // 생성 및 유효한 상태 변경 시 서비스가 DB 기준 시각과 TTL을 함께 검증·반영한다.
    @Column(name = "created_at", nullable = false, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime updatedAt;

    @Column(name = "expires_at", nullable = false, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime expiresAt;

    @Column(name = "absolute_expires_at", nullable = false, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime absoluteExpiresAt;

    @Version
    @Setter(AccessLevel.NONE)
    @ColumnDefault("0")
    @Column(name = "lock_version", nullable = false)
    private Long lockVersion;

    @Column(name = "work_token", nullable = true)
    private UUID workToken;

    @Column(name = "work_expires_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime workExpiresAt;

    // 식별자 필드가 쓰기 원천이며 연관관계는 읽기 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, insertable = false, updatable = false)
    private PaydayUser userRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "deposit_txn_id", nullable = false, insertable = false, updatable = false)
    private BankTransaction depositTxnRef;

    public static AnalysisSession create(long owner, long deposit, long principal, OffsetDateTime now,
                                         OffsetDateTime expires, OffsetDateTime absoluteExpiry) {
        var session = new AnalysisSession();
        session.id = UUID.randomUUID();
        session.userId = owner;
        session.depositTxnId = deposit;
        session.principalAmount = principal;
        session.status = AnalysisSessionStatus.RUNNING;
        session.createdAt = now;
        session.updatedAt = now;
        session.expiresAt = expires;
        session.absoluteExpiresAt = absoluteExpiry;
        return session;
    }
}
