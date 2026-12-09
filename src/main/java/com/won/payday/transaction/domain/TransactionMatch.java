package com.won.payday.transaction.domain;

import com.won.payday.account.domain.CardBill;
import com.won.payday.account.domain.CardUsage;
import com.won.payday.account.domain.LoanRepayment;
import com.won.payday.account.domain.SavingsDeposit;
import com.won.payday.account.domain.SecuritiesTransaction;
import com.won.payday.expense.domain.PlannedCashflow;
import com.won.payday.global.domain.FinanceEnums.TransactionMatchStatus;
import com.won.payday.global.domain.FinanceEnums.TransactionMatchType;
import com.won.payday.transaction.classify.MatchProposal;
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
@Table(name = "transaction_match")
@Check(name = "ck_transaction_match_erd_v21", constraints =
    "(num_nonnulls(other_bank_transaction_id,card_usage_id,card_bill_id,loan_repayment_id,savings_deposit_id,securities_transaction_id,planned_cashflow_id) = 1)" + " AND " +
    "(other_bank_transaction_id <> bank_transaction_id)" + " AND " +
    "(matched_amount >= 0)" + " AND " +
    "((match_type = 'INTERNAL_TRANSFER' AND other_bank_transaction_id IS NOT NULL) OR (match_type = 'CARD_SETTLEMENT' AND card_bill_id IS NOT NULL) OR (match_type = 'DEBIT_CARD' AND card_usage_id IS NOT NULL) OR (match_type = 'LOAN_PAYMENT' AND loan_repayment_id IS NOT NULL) OR (match_type = 'SAVING_PAYMENT' AND savings_deposit_id IS NOT NULL) OR (match_type = 'SECURITIES_TRANSFER' AND securities_transaction_id IS NOT NULL) OR (match_type = 'SCHEDULE_PAYMENT' AND planned_cashflow_id IS NOT NULL))")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TransactionMatch {
    /** 제안을 저장용 행으로 바꾼다. match_type에 맞는 상대 원천 FK 하나만 채운다. */
    public static TransactionMatch proposed(MatchProposal p, OffsetDateTime at) {
        if (p.targetId() == null) throw new IllegalArgumentException("연결 대상 ID가 없습니다.");
        var m = new TransactionMatch();
        m.bankTransactionId = p.bankTransactionId();
        m.matchType = p.type();
        m.matchedAmount = p.amount();
        m.matchStatus = p.status();
        m.matchedAt = at;
        switch (p.type()) {
            case INTERNAL_TRANSFER -> m.otherBankTransactionId = p.targetId();
            case CARD_SETTLEMENT -> m.cardBillId = p.targetId();
            case DEBIT_CARD -> m.cardUsageId = p.targetId();
            case LOAN_PAYMENT -> m.loanRepaymentId = p.targetId();
            case SAVING_PAYMENT -> m.savingsDepositId = p.targetId();
            case SECURITIES_TRANSFER -> m.securitiesTransactionId = p.targetId();
            case SCHEDULE_PAYMENT -> m.plannedCashflowId = p.targetId();
        }
        return m;
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "bank_transaction_id", nullable = false)
    private Long bankTransactionId;

    @Column(name = "other_bank_transaction_id", nullable = true)
    private Long otherBankTransactionId;

    @Column(name = "card_usage_id", nullable = true)
    private Long cardUsageId;

    @Column(name = "card_bill_id", nullable = true)
    private Long cardBillId;

    @Column(name = "loan_repayment_id", nullable = true)
    private Long loanRepaymentId;

    @Column(name = "savings_deposit_id", nullable = true)
    private Long savingsDepositId;

    @Column(name = "securities_transaction_id", nullable = true)
    private Long securitiesTransactionId;

    @Column(name = "planned_cashflow_id", nullable = true)
    private Long plannedCashflowId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "match_type", nullable = false, length = 32)
    private TransactionMatchType matchType;

    @Column(name = "matched_amount", nullable = true)
    private Long matchedAmount;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "match_status", nullable = false, length = 32)
    private TransactionMatchStatus matchStatus;

    @Column(name = "matched_at", nullable = false, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime matchedAt;

    // 식별자 필드가 쓰기 원천이며 연관관계는 읽기 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "bank_transaction_id", nullable = false, insertable = false, updatable = false)
    private BankTransaction bankTransactionRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "other_bank_transaction_id", nullable = true, insertable = false, updatable = false)
    private BankTransaction otherBankTransactionRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "card_usage_id", nullable = true, insertable = false, updatable = false)
    private CardUsage cardUsageRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "card_bill_id", nullable = true, insertable = false, updatable = false)
    private CardBill cardBillRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "loan_repayment_id", nullable = true, insertable = false, updatable = false)
    private LoanRepayment loanRepaymentRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "savings_deposit_id", nullable = true, insertable = false, updatable = false)
    private SavingsDeposit savingsDepositRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "securities_transaction_id", nullable = true, insertable = false, updatable = false)
    private SecuritiesTransaction securitiesTransactionRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "planned_cashflow_id", nullable = true, insertable = false, updatable = false)
    private PlannedCashflow plannedCashflowRef;
}
