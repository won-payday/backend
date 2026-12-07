package com.won.payday.payday.domain;

import com.won.payday.account.domain.BankAccount;
import com.won.payday.global.domain.FinanceEnums.PaydayShiftRule;
import com.won.payday.global.domain.UpdatedTimeEntity;
import com.won.payday.member.domain.PaydayUser;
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
@Table(name = "payday_setting", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"user_id"})
    })
@Check(name = "ck_payday_setting_erd_v21", constraints =
    "(payday_day_of_month BETWEEN 1 AND 31)" + " AND " +
    "(payday_shift_rule IN ('PREVIOUS_BUSINESS_DAY', 'NEXT_BUSINESS_DAY', 'CALENDAR_DAY', 'UNKNOWN'))")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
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

    /** 고객이 확인한 표시용 회사명. 매칭·AI 입력에는 사용하지 않는다. */
    @Column(name = "company_display_name", length = 100)
    private String companyDisplayName;

    @Column(name = "payday_day_of_month", nullable = false)
    private Integer paydayDayOfMonth;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "payday_shift_rule", nullable = false, length = 32)
    private PaydayShiftRule paydayShiftRule;

    @Column(name = "salary_notification_enabled", nullable = true)
    private Boolean salaryNotificationEnabled;

    @Column(name = "living_account_id", nullable = true)
    private Long livingAccountId;

    public static PaydaySetting forCustomer(long userId) {
        PaydaySetting setting = new PaydaySetting();
        setting.setUserId(userId);
        return setting;
    }

    // 식별자 필드가 쓰기 원천이며 연관관계는 읽기 및 FK 매핑에만 사용한다.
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

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "living_account_id", nullable = true, insertable = false, updatable = false)
    private BankAccount livingAccountRef;
}
