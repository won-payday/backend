package com.won.payday.account.domain;

import com.won.payday.global.domain.FinanceEnums.CardBillLineMatchStatus;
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
@Table(name = "card_bill_line", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"bill_id", "source_row_key"})
    })
@Check(name = "ck_card_bill_line_erd_v21", constraints =
    "(installment_total > 0)" + " AND " +
    "(installment_current > 0)" + " AND " +
    "(installment_current <= installment_total)" + " AND " +
    "(remaining_principal >= 0)")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CardBillLine {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "bill_id", nullable = false)
    private Long billId;

    @Column(name = "card_id", nullable = false)
    private Long cardId;

    @Column(name = "card_usage_id", nullable = true)
    private Long cardUsageId;

    @Column(name = "source_row_key", nullable = false, length = 128)
    private String sourceRowKey;

    @Column(name = "external_txn_id", nullable = true, length = 64)
    private String externalTxnId;

    @Column(name = "used_date", nullable = true)
    private LocalDate usedDate;

    @Column(name = "used_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime usedAt;

    @Column(name = "reported_paid_amount", nullable = true)
    private Long reportedPaidAmount;

    @Column(name = "credit_fee_amount", nullable = true)
    private Long creditFeeAmount;

    @Column(name = "billed_principal_amount", nullable = true)
    private Long billedPrincipalAmount;

    @Column(name = "billed_total_amount", nullable = true)
    private Long billedTotalAmount;

    @Column(name = "product_type_code", nullable = false, length = 64)
    private String productTypeCode;

    @Column(name = "installment_total", nullable = true)
    private Integer installmentTotal;

    @Column(name = "installment_current", nullable = true)
    private Integer installmentCurrent;

    @Column(name = "remaining_principal", nullable = true)
    private Long remainingPrincipal;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "match_status", nullable = false, length = 32)
    private CardBillLineMatchStatus matchStatus;

    @Column(name = "excluded_from_strategy", nullable = false)
    private Boolean excludedFromStrategy;

    // 식별자 필드가 쓰기 원천이며 연관관계는 읽기 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "bill_id", nullable = false, insertable = false, updatable = false)
    private CardBill billRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "card_id", nullable = false, insertable = false, updatable = false)
    private Card cardRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "card_usage_id", nullable = true, insertable = false, updatable = false)
    private CardUsage cardUsageRef;
}
