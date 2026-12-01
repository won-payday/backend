package com.won.payday.account.domain;

import com.won.payday.global.domain.FinanceEnums.FinancialTransactionStatus;
import com.won.payday.mydata.domain.FinanceSync;
import com.won.payday.transaction.domain.BankTransaction;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** ERD v2.1 검토안 매핑. Entity를 REST/AI에 직접 반환하지 않는다. */
@Entity
@Table(name = "securities_transaction", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"account_id", "source_row_key"})
    })
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SecuritiesTransaction {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "account_id", nullable = false)
    private Long accountId;

    @Column(name = "sync_id", nullable = false)
    private Long syncId;

    @Column(name = "source_row_key", nullable = false, length = 128)
    private String sourceRowKey;

    @Column(name = "external_txn_id", nullable = true, length = 64)
    private String externalTxnId;

    @Column(name = "bank_transaction_id", nullable = true)
    private Long bankTransactionId;

    @Column(name = "product_code", nullable = true, length = 64)
    private String productCode;

    @Column(name = "trans_date", nullable = false)
    private LocalDate transDate;

    @Column(name = "trans_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime transAt;

    @Column(name = "trans_type", nullable = false, length = 64)
    private String transType;

    @Column(name = "trans_type_detail", nullable = true, length = 100)
    private String transTypeDetail;

    @Column(name = "quantity", nullable = true, precision = 30, scale = 8)
    private BigDecimal quantity;

    @Column(name = "quantity_unit", nullable = true, length = 100)
    private String quantityUnit;

    @Column(name = "unit_price", nullable = true, precision = 30, scale = 8)
    private BigDecimal unitPrice;

    @Column(name = "amount", nullable = true)
    private Long amount;

    @Column(name = "settlement_amount", nullable = true)
    private Long settlementAmount;

    @Column(name = "balance_after", nullable = true)
    private Long balanceAfter;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 32)
    private FinancialTransactionStatus status;

    // 식별자 필드가 쓰기 원천이며 연관관계는 읽기 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id", nullable = false, insertable = false, updatable = false)
    private SecuritiesAccount accountRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "sync_id", nullable = false, insertable = false, updatable = false)
    private FinanceSync syncRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "bank_transaction_id", nullable = true, insertable = false, updatable = false)
    private BankTransaction bankTransactionRef;
}
