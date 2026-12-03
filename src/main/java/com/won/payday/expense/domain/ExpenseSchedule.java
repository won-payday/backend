package com.won.payday.expense.domain;

import com.won.payday.account.domain.BankAccount;
import com.won.payday.account.domain.Card;
import com.won.payday.global.domain.FinanceEnums.ExpenseConfirmationStatus;
import com.won.payday.global.domain.FinanceEnums.ExpenseItemType;
import com.won.payday.global.domain.FinanceEnums.ExpenseScheduleType;
import com.won.payday.global.domain.FinanceEnums.ExpensePurpose;
import com.won.payday.global.domain.FinanceEnums.ExpenseSourceType;
import com.won.payday.global.domain.FinanceEnums.PaymentMethod;
import com.won.payday.member.domain.PaydayUser;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.LocalDate;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Check;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** ERD v2.1 검토안 매핑. Entity를 REST/AI에 직접 반환하지 않는다. */
@Entity
@Table(name = "expense_schedule", uniqueConstraints = @UniqueConstraint(columnNames = {"origin_cashflow_id"}))
@Check(name = "ck_expense_schedule_erd_v21", constraints =
    "(amount >= 0)" + " AND " +
    "(schedule_type IN ('RECURRING', 'ONE_TIME'))" + " AND " +
    "((schedule_type = 'RECURRING' AND day_of_month IS NOT NULL AND day_of_month BETWEEN 1 AND 31 AND expense_date IS NULL) OR (schedule_type = 'ONE_TIME' AND day_of_month IS NULL AND expense_date IS NOT NULL))" + " AND " +
    "(end_date >= start_date)" + " AND " +
    "(purpose IN ('LIVING','SAVING_INVESTMENT','DEBT','CARD','OTHER'))" + " AND " +
    "(origin_cashflow_id IS NULL OR schedule_type = 'RECURRING')")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ExpenseSchedule {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "payment_account_id", nullable = true)
    private Long paymentAccountId;

    @Column(name = "payment_card_id", nullable = true)
    private Long paymentCardId;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "amount", nullable = true)
    private Long amount;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "schedule_type", nullable = false, length = 32)
    private ExpenseScheduleType scheduleType;

    @Column(name = "day_of_month", nullable = true)
    private Integer dayOfMonth;

    @Column(name = "expense_date", nullable = true)
    private LocalDate expenseDate;

    @Column(name = "start_date", nullable = true)
    private LocalDate startDate;

    @Column(name = "end_date", nullable = true)
    private LocalDate endDate;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "payment_method", nullable = false, length = 32)
    private PaymentMethod paymentMethod;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "source_type", nullable = false, length = 32)
    private ExpenseSourceType sourceType;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "confirmation_status", nullable = false, length = 32)
    private ExpenseConfirmationStatus confirmationStatus;

    // 기존 생활비 시드와 호환. 금융기관 원천 약정이 아닌 고객의 지출 계획 목적이다.
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @ColumnDefault("'LIVING'")
    @Column(name = "purpose", nullable = false, length = 32)
    private ExpensePurpose purpose = ExpensePurpose.LIVING;

    // 금융기관 원천 예정 출금의 고객 수정안은 이 참조를 통해 한 번만 연결한다.
    @Column(name = "origin_cashflow_id")
    private Long originCashflowId;

    @Getter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "origin_cashflow_id", insertable = false, updatable = false)
    private PlannedCashflow originCashflowRef;

    // 화면의 세부 항목(월세·통신비·적금 자동납입 등). 기존 데이터는 NULL(세부 항목 미지정)로 둔다.
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "item_type", length = 32)
    private ExpenseItemType itemType;

    // 받는 분·거래처 표시명. 고객 화면 전용이며 AI 입력에 넣지 않는다. name은 항목명이다.
    @Column(name = "counterparty_label", length = 100)
    private String counterpartyLabel;

    @Column(name = "active", nullable = false)
    private Boolean active;

    public static ExpenseSchedule forRecurring(long owner) {
        var schedule = new ExpenseSchedule();
        schedule.userId = owner;
        schedule.scheduleType = ExpenseScheduleType.RECURRING;
        return schedule;
    }

    public void rename(String name, ExpenseItemType type, String counterparty) {
        this.name = name;
        this.itemType = type;
        this.counterpartyLabel = counterparty;
    }

    public void confirmRecurring(long amount, int day, Long accountId, PaymentMethod method,
                                 ExpensePurpose purpose, boolean active, LocalDate anchor) {
        this.amount = amount;
        this.dayOfMonth = day;
        this.paymentAccountId = accountId;
        this.paymentMethod = method;
        this.purpose = purpose;
        this.sourceType = ExpenseSourceType.USER_INPUT;
        this.confirmationStatus = ExpenseConfirmationStatus.CONFIRMED;
        this.active = active;
        if (startDate == null) {
            startDate = anchor;
        }
    }

    // 식별자 필드가 쓰기 원천이며 연관관계는 읽기 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, insertable = false, updatable = false)
    private PaydayUser userRef;

    @Getter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "payment_account_id", nullable = true, insertable = false, updatable = false)
    private BankAccount paymentAccountRef;

    @Getter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "payment_card_id", nullable = true, insertable = false, updatable = false)
    private Card paymentCardRef;
}
