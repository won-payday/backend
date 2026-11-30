package com.won.payday.payday.domain;

import com.won.payday.account.domain.BankAccount;
import com.won.payday.global.domain.FinanceEnums.PaydayShiftRule;
import com.won.payday.global.domain.UpdatedTimeEntity;
import com.won.payday.member.domain.PaydayUser;
import jakarta.persistence.*;
import java.math.BigDecimal;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Check;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** ERD v2.0 검토안 매핑. API/AI에 Entity를 직접 노출하지 않는다. */
@Entity
@Table(name = "payday_setting", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"user_id"})
    })
@Check(name = "ck_payday_setting_erd_v2", constraints =
    "(payday_day_of_month BETWEEN 1 AND 31)" + " AND " +
    "((target_stable_ratio IS NULL AND target_risk_ratio IS NULL) OR (target_stable_ratio IS NOT NULL AND target_risk_ratio IS NOT NULL AND target_stable_ratio BETWEEN 0 AND 1 AND target_risk_ratio BETWEEN 0 AND 1 AND target_stable_ratio + target_risk_ratio = 1))" + " AND " +
    "(payday_shift_rule IN ('PREVIOUS_BUSINESS_DAY', 'NEXT_BUSINESS_DAY', 'CALENDAR_DAY', 'UNKNOWN'))")
@Getter
@Setter
@NoArgsConstructor
public class PaydaySetting extends UpdatedTimeEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "salary_account_id", nullable = false)
    private Long salaryAccountId;

    @Column(name = "company_match_token", nullable = true, length = 128)
    private String companyMatchToken;

    @Column(name = "payday_day_of_month", nullable = false)
    private Integer paydayDayOfMonth;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "payday_shift_rule", nullable = false, length = 32)
    private PaydayShiftRule paydayShiftRule;

    @Column(name = "target_stable_ratio", nullable = true, precision = 12, scale = 8)
    private BigDecimal targetStableRatio;

    @Column(name = "target_risk_ratio", nullable = true, precision = 12, scale = 8)
    private BigDecimal targetRiskRatio;

    // 식별자 필드는 쓰기 원천, 관계는 소유권 조회 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, insertable = false, updatable = false)
    private PaydayUser userRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "salary_account_id", nullable = false, insertable = false, updatable = false)
    private BankAccount salaryAccountRef;
}
