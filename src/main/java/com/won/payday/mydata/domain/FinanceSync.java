package com.won.payday.mydata.domain;

import com.won.payday.global.domain.FinanceEnums.LookupStatus;
import com.won.payday.member.domain.PaydayUser;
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
@Table(name = "finance_sync", indexes = {
        @Index(name = "ix_sync_scope", columnList = "user_id, scope, scope_key, requested_at DESC")
    })
@Check(name = "ck_finance_sync_erd_v21", constraints =
    "(lookup_status IN ('SUCCESS', 'PARTIAL', 'FAILED', 'NOT_CONNECTED'))" + " AND " +
    "(result_count >= 0)" + " AND " +
    "(lookup_status <> 'SUCCESS' OR (all_pages_fetched AND result_count IS NOT NULL))" + " AND " +
    "(range_end >= range_start)" + " AND " +
    "(lookup_status <> 'FAILED' OR result_count IS NULL)")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class FinanceSync {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "institution_code", nullable = false, length = 64)
    private String institutionCode;

    @Column(name = "scope", nullable = false, length = 32)
    private String scope;

    @Column(name = "scope_key", nullable = false, length = 128)
    private String scopeKey;

    @Column(name = "source_system", nullable = false, length = 64)
    private String sourceSystem;

    @Column(name = "endpoint_code", nullable = false, length = 64)
    private String endpointCode;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "lookup_status", nullable = false, length = 32)
    private LookupStatus lookupStatus;

    @Column(name = "requested_at", nullable = false, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime requestedAt;

    @Column(name = "data_as_of", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime dataAsOf;

    @Column(name = "range_start", nullable = true)
    private LocalDate rangeStart;

    @Column(name = "range_end", nullable = true)
    private LocalDate rangeEnd;

    @Column(name = "result_count", nullable = true)
    private Integer resultCount;

    @Column(name = "all_pages_fetched", nullable = false)
    private Boolean allPagesFetched;

    @Column(name = "response_code", nullable = true, length = 64)
    private String responseCode;

    @Column(name = "error_code", nullable = true, length = 64)
    private String errorCode;

    // 식별자 필드가 쓰기 원천이며 연관관계는 읽기 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, insertable = false, updatable = false)
    private PaydayUser userRef;
}
