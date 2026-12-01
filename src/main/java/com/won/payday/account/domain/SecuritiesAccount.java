package com.won.payday.account.domain;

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
@Table(name = "securities_account", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"user_id", "institution_code", "source_account_key"})
    })
@Check(name = "ck_securities_account_erd_v21", constraints =
    "(currency_code = 'KRW')")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SecuritiesAccount {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "sync_id", nullable = true)
    private Long syncId;

    @Column(name = "institution_code", nullable = false, length = 64)
    private String institutionCode;

    @Column(name = "source_account_key", nullable = false, length = 128)
    private String sourceAccountKey;

    @Column(name = "account_type", nullable = true, length = 64)
    private String accountType;

    @Column(name = "is_cma", nullable = true)
    private Boolean isCma;

    @Column(name = "is_account_link", nullable = true)
    private Boolean isAccountLink;

    @Column(name = "linked_bank_account_id", nullable = true)
    private Long linkedBankAccountId;

    @Column(name = "cash_balance", nullable = true)
    private Long cashBalance;

    @Column(name = "withdrawable_amount", nullable = true)
    private Long withdrawableAmount;

    @Column(name = "credit_loan_amount", nullable = true)
    private Long creditLoanAmount;

    @Column(name = "mortgage_amount", nullable = true)
    private Long mortgageAmount;

    @Column(name = "base_date", nullable = true)
    private LocalDate baseDate;

    @Column(name = "valuation_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime valuationAt;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "currency_code", nullable = false, length = 3, columnDefinition = "CHAR(3)")
    private String currencyCode;

    // 식별자 필드가 쓰기 원천이며 연관관계는 읽기 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, insertable = false, updatable = false)
    private PaydayUser userRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "sync_id", nullable = true, insertable = false, updatable = false)
    private FinanceSync syncRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "linked_bank_account_id", nullable = true, insertable = false, updatable = false)
    private BankAccount linkedBankAccountRef;
}
