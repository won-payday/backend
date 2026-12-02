package com.won.payday.expense.domain;

import com.won.payday.account.domain.BankAccount;
import com.won.payday.account.domain.Card;
import com.won.payday.global.domain.FinanceEnums.ExpenseConfirmationStatus;
import com.won.payday.global.domain.FinanceEnums.ExpenseScheduleType;
import com.won.payday.global.domain.FinanceEnums.ExpenseSourceType;
import com.won.payday.global.domain.FinanceEnums.PaymentMethod;
import com.won.payday.member.domain.PaydayUser;
import jakarta.persistence.*;
import java.time.LocalDate;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Check;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** ERD v2.1 검토안 매핑. Entity를 REST/AI에 직접 반환하지 않는다. */
@Entity
@Table(name = "expense_schedule")
@Check(name = "ck_expense_schedule_erd_v21", constraints =
    "(amount >= 0)" + " AND " +
    "(schedule_type IN ('RECURRING', 'ONE_TIME'))" + " AND " +
    "((schedule_type = 'RECURRING' AND day_of_month IS NOT NULL AND day_of_month BETWEEN 1 AND 31 AND expense_date IS NULL) OR (schedule_type = 'ONE_TIME' AND day_of_month IS NULL AND expense_date IS NOT NULL))" + " AND " +
    "(end_date >= start_date)")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ExpenseSchedule {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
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

    @Column(name = "active", nullable = false)
    private Boolean active;

    public static ExpenseSchedule forRecurring(long owner) {
        var schedule=new ExpenseSchedule();
        schedule.setUserId(owner);
        schedule.setScheduleType(ExpenseScheduleType.RECURRING);
        return schedule;
    }

    // 식별자 필드가 쓰기 원천이며 연관관계는 읽기 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, insertable = false, updatable = false)
    private PaydayUser userRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "payment_account_id", nullable = true, insertable = false, updatable = false)
    private BankAccount paymentAccountRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "payment_card_id", nullable = true, insertable = false, updatable = false)
    private Card paymentCardRef;
}
