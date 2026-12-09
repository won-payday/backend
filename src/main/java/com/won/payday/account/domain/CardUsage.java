package com.won.payday.account.domain;

import com.won.payday.global.domain.FinanceEnums.CardUsageStatus;
import com.won.payday.global.domain.FinanceEnums.ClassificationSource;
import com.won.payday.global.domain.FinanceEnums.ClassificationStatus;
import com.won.payday.global.domain.FinanceEnums.DedupStatus;
import com.won.payday.global.domain.FinanceEnums.TransactionCategory;
import com.won.payday.mydata.domain.FinanceSync;
import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Check;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** ERD v2.1 검토안 매핑. Entity를 REST/AI에 직접 반환하지 않는다. */
@Entity
@Table(name = "card_usage", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"card_id", "source_row_key"})
    })
@Check(name = "ck_card_usage_erd_v21", constraints =
    "(amount >= 0)" + " AND " +
    "(installment_count >= 0)" + " AND " +
    "(unbilled_amount >= 0)" + " AND " +
    "(classification_source IN ('SOURCE', 'RULE', 'PATTERN', 'CUSTOMER'))")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CardUsage {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "card_id", nullable = false)
    private Long cardId;

    @Column(name = "sync_id", nullable = false)
    private Long syncId;

    @Column(name = "source_row_key", nullable = false, length = 128)
    private String sourceRowKey;

    @Column(name = "external_txn_id", nullable = true, length = 64)
    private String externalTxnId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "dedup_status", nullable = false, length = 32)
    private DedupStatus dedupStatus;

    @Column(name = "approval_date", nullable = false)
    private LocalDate approvalDate;

    @Column(name = "approval_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime approvalAt;

    @Column(name = "canceled_date", nullable = true)
    private LocalDate canceledDate;

    @Column(name = "canceled_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime canceledAt;

    @Column(name = "amount", nullable = false)
    private Long amount;

    @Column(name = "raw_sales_type", nullable = true, length = 64)
    private String rawSalesType;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 32)
    private CardUsageStatus status;

    @Column(name = "installment_count", nullable = true)
    private Integer installmentCount;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "category", nullable = false, length = 32)
    private TransactionCategory category;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "classification_status", nullable = false, length = 32)
    private ClassificationStatus classificationStatus;

    // 분류 출처. 기존 행과 기관 원천은 SOURCE이며 mydata 동기화 digest에는 포함하지 않는다.
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @ColumnDefault("'SOURCE'")
    @Column(name = "classification_source", nullable = false, length = 32)
    private ClassificationSource classificationSource = ClassificationSource.SOURCE;

    @Column(name = "consumption_included", nullable = true)
    private Boolean consumptionIncluded;

    @Column(name = "reversal_of_id", nullable = true)
    private Long reversalOfId;

    @Column(name = "merchant_token", nullable = true, length = 128)
    private String merchantToken;

    @Column(name = "unbilled_amount", nullable = true)
    private Long unbilledAmount;

    @Column(name = "expected_payment_date", nullable = true)
    private LocalDate expectedPaymentDate;

    // 식별자 필드가 쓰기 원천이며 연관관계는 읽기 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "card_id", nullable = false, insertable = false, updatable = false)
    private Card cardRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "sync_id", nullable = false, insertable = false, updatable = false)
    private FinanceSync syncRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "reversal_of_id", nullable = true, insertable = false, updatable = false)
    private CardUsage reversalOfRef;
}
