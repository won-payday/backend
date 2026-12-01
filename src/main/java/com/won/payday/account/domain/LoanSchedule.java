package com.won.payday.account.domain;

import com.won.payday.global.domain.FinanceEnums.LoanScheduleSourceType;
import com.won.payday.global.domain.FinanceEnums.LoanScheduleStatus;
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
@Table(name = "loan_schedule", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"loan_id", "installment_no"})
    }, indexes = {
        @Index(name = "ix_loan_schedule_due", columnList = "loan_id, due_date")
    })
@Check(name = "ck_loan_schedule_erd_v21", constraints =
    "(installment_no > 0)" + " AND " +
    "(principal_due >= 0)" + " AND " +
    "(interest_due >= 0)" + " AND " +
    "(other_due >= 0)")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class LoanSchedule {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "loan_id", nullable = false)
    private Long loanId;

    @Column(name = "installment_no", nullable = false)
    private Integer installmentNo;

    @Column(name = "due_date", nullable = false)
    private LocalDate dueDate;

    @Column(name = "principal_due", nullable = true)
    private Long principalDue;

    @Column(name = "interest_due", nullable = true)
    private Long interestDue;

    @Column(name = "other_due", nullable = true)
    private Long otherDue;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 32)
    private LoanScheduleStatus status;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "source_type", nullable = false, length = 32)
    private LoanScheduleSourceType sourceType;

    @Column(name = "as_of", nullable = false, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime asOf;

    // 식별자 필드가 쓰기 원천이며 연관관계는 읽기 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "loan_id", nullable = false, insertable = false, updatable = false)
    private Loan loanRef;
}
