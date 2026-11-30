package com.won.payday.account.domain;

import com.won.payday.global.domain.FinanceEnums.CardUsageStatus;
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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** ERD v2.0 검토안 매핑. API/AI에 Entity를 직접 노출하지 않는다. */
@Entity
@Table(name = "card_usage", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"card_id", "source_row_key"})
    })
@Check(name = "ck_card_usage_erd_v2", constraints =
    "(amount >= 0)" + " AND " +
    "(installment_count >= 0)")
@Getter
@Setter
@NoArgsConstructor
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

    @Column(name = "consumption_included", nullable = true)
    private Boolean consumptionIncluded;

    @Column(name = "reversal_of_id", nullable = true)
    private Long reversalOfId;

    // 식별자 필드는 쓰기 원천, 관계는 소유권 조회 및 FK 매핑에만 사용한다.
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
