package com.won.payday.account.domain;

import com.won.payday.global.domain.FinanceEnums.CardBillStatus;
import com.won.payday.member.domain.PaydayUser;
import com.won.payday.mydata.domain.FinanceSync;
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
@Table(name = "card_bill", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"user_id", "institution_code", "source_bill_key"})
    }, indexes = {
        @Index(name = "ix_card_bill_due", columnList = "user_id, payment_due_date")
    })
@Check(name = "ck_card_bill_erd_v21", constraints =
    "(payment_day_of_month BETWEEN 1 AND 31)" + " AND " +
    "(period_end >= period_start)" + " AND " +
    "(paid_amount >= 0)" + " AND " +
    "(unpaid_amount >= 0)")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CardBill {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "sync_id", nullable = false)
    private Long syncId;

    @Column(name = "institution_code", nullable = false, length = 64)
    private String institutionCode;

    @Column(name = "source_bill_key", nullable = false, length = 128)
    private String sourceBillKey;

    @Column(name = "external_seqno", nullable = true, length = 64)
    private String externalSeqno;

    @Column(name = "settlement_account_id", nullable = true)
    private Long settlementAccountId;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "bill_month", nullable = false, length = 6, columnDefinition = "CHAR(6)")
    private String billMonth;

    @Column(name = "payment_day_of_month", nullable = true)
    private Integer paymentDayOfMonth;

    @Column(name = "payment_due_date", nullable = true)
    private LocalDate paymentDueDate;

    @Column(name = "period_start", nullable = true)
    private LocalDate periodStart;

    @Column(name = "period_end", nullable = true)
    private LocalDate periodEnd;

    @Column(name = "confirmed_amount", nullable = true)
    private Long confirmedAmount;

    @Column(name = "estimated_amount", nullable = true)
    private Long estimatedAmount;

    @Column(name = "principal_amount", nullable = true)
    private Long principalAmount;

    @Column(name = "fee_amount", nullable = true)
    private Long feeAmount;

    @Column(name = "paid_amount", nullable = true)
    private Long paidAmount;

    @Column(name = "unpaid_amount", nullable = true)
    private Long unpaidAmount;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 32)
    private CardBillStatus status;

    @Column(name = "as_of", nullable = false, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime asOf;

    @Column(name = "unpaid_in_confirmed_amount", nullable = true)
    private Boolean unpaidInConfirmedAmount;

    // 식별자 필드가 쓰기 원천이며 연관관계는 읽기 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, insertable = false, updatable = false)
    private PaydayUser userRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "sync_id", nullable = false, insertable = false, updatable = false)
    private FinanceSync syncRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "settlement_account_id", nullable = true, insertable = false, updatable = false)
    private BankAccount settlementAccountRef;
}
