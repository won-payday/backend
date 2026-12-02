package com.won.payday.payday.domain;

import com.won.payday.payday.dto.SalaryDtos.Match;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Check;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 단일 모의 은행의 이벤트 중복 검사 증빙. 회사명이나 원본 이벤트는 저장하지 않는다. */
@Entity
@Table(name = "payroll_event_receipt", uniqueConstraints = @UniqueConstraint(columnNames = "event_key_hash"))
@Check(name = "ck_payroll_event_receipt_erd_v21", constraints =
        "(event_key_hash ~ '^[0-9a-f]{64}$') AND " +
        "(request_fingerprint ~ '^[0-9a-f]{64}$') AND " +
        "(match_state IN ('MATCHED','IGNORED','UNCONFIRMED')) AND " +
        "((match_state = 'MATCHED') = (salary_ref IS NOT NULL))")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PayrollEventReceipt {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false, updatable = false)
    private Long id;

    @Column(name = "event_key_hash", nullable = false, length = 64, updatable = false)
    private String eventKeyHash;

    @Column(name = "request_fingerprint", nullable = false, length = 64, updatable = false)
    private String requestFingerprint;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "match_state", nullable = false, length = 32, updatable = false)
    private Match matchState;

    @Column(name = "salary_ref", length = 128, updatable = false)
    private String salaryRef;

    @Column(name = "created_at", nullable = false, columnDefinition = "TIMESTAMPTZ", updatable = false)
    private OffsetDateTime createdAt;
}
