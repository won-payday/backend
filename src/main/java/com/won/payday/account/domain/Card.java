package com.won.payday.account.domain;

import com.won.payday.global.domain.FinanceEnums.CardType;
import com.won.payday.member.domain.PaydayUser;
import com.won.payday.mydata.domain.FinanceSync;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Check;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** ERD v2.1 검토안 매핑. Entity를 REST/AI에 직접 반환하지 않는다. */
@Entity
@Table(name = "card", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"user_id", "institution_code", "source_card_key"})
    })
@Check(name = "ck_card_erd_v21", constraints =
    "(payment_day_of_month BETWEEN 1 AND 31)" + " AND " +
    "(billing_cutoff_day BETWEEN 1 AND 31)")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Card {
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

    @Column(name = "source_card_key", nullable = false, length = 128)
    private String sourceCardKey;

    @Column(name = "card_number_masked", nullable = true, length = 100)
    private String cardNumberMasked;

    @Column(name = "card_name", nullable = true, length = 100)
    private String cardName;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "card_type", nullable = false, length = 32)
    private CardType cardType;

    @Column(name = "raw_card_status", nullable = true, length = 64)
    private String rawCardStatus;

    @Column(name = "settlement_account_id", nullable = true)
    private Long settlementAccountId;

    @Column(name = "check_account_id", nullable = true)
    private Long checkAccountId;

    @Column(name = "payment_day_of_month", nullable = true)
    private Integer paymentDayOfMonth;

    @Column(name = "billing_cutoff_day", nullable = true)
    private Integer billingCutoffDay;

    @Column(name = "is_dormant", nullable = true)
    private Boolean isDormant;

    @Column(name = "is_valid", nullable = true)
    private Boolean isValid;

    @Column(name = "third_party_payment_account", nullable = true)
    private Boolean thirdPartyPaymentAccount;

    @Column(name = "overdue_flag", nullable = true)
    private Boolean overdueFlag;

    @Column(name = "excluded_credit_features", nullable = true)
    private Boolean excludedCreditFeatures;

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
    @JoinColumn(name = "settlement_account_id", nullable = true, insertable = false, updatable = false)
    private BankAccount settlementAccountRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "check_account_id", nullable = true, insertable = false, updatable = false)
    private BankAccount checkAccountRef;
}
