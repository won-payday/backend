package com.won.payday.allocation.domain;

import com.won.payday.account.domain.BankAccount;
import com.won.payday.expense.domain.PlannedCashflow;
import com.won.payday.global.domain.FinanceEnums.ReservationPurpose;
import com.won.payday.global.domain.FinanceEnums.ReservationSource;
import com.won.payday.global.domain.FinanceEnums.ReservationStatus;
import com.won.payday.member.domain.PaydayUser;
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
@Table(name = "fund_reservation", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"user_id", "reservation_key"})
    })
@Check(name = "ck_fund_reservation_erd_v21", constraints =
    "(reserved_amount >= 0)" + " AND " +
    "(remaining_amount BETWEEN 0 AND reserved_amount)" + " AND " +
    "(purpose IN ('LIVING','EXTRA_CASH','DEBT','SAVING','OTHER'))" + " AND " +
    "(status IN ('ACTIVE','RELEASED','USED','UNKNOWN'))" + " AND " +
    "(source_type IN ('CUSTOMER_CONFIRMED','MOCK_BANK','UNKNOWN'))" + " AND " +
    "(status <> 'ACTIVE' OR remaining_amount IS NOT NULL)")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class FundReservation {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "account_id", nullable = false)
    private Long accountId;

    @Column(name = "planned_cashflow_id", nullable = true)
    private Long plannedCashflowId;

    @Column(name = "reservation_key", nullable = false, length = 128)
    private String reservationKey;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "purpose", nullable = false, length = 32)
    private ReservationPurpose purpose;

    @Column(name = "reserved_amount", nullable = false)
    private Long reservedAmount;

    @Column(name = "remaining_amount", nullable = true)
    private Long remainingAmount;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 32)
    private ReservationStatus status;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "source_type", nullable = false, length = 32)
    private ReservationSource sourceType;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "evidence_json", nullable = true, columnDefinition = "JSONB")
    private String evidenceJson;

    @Column(name = "as_of", nullable = false, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime asOf;

    // 식별자 필드가 쓰기 원천이며 연관관계는 읽기 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, insertable = false, updatable = false)
    private PaydayUser userRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id", nullable = false, insertable = false, updatable = false)
    private BankAccount accountRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "planned_cashflow_id", nullable = true, insertable = false, updatable = false)
    private PlannedCashflow plannedCashflowRef;
}
