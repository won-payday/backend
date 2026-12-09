package com.won.payday.transaction.domain;

import com.won.payday.account.domain.BankAccount;
import com.won.payday.global.domain.FinanceEnums.AutoTransferRuleStatus;
import com.won.payday.global.domain.FinanceEnums.AutoTransferStatus;
import com.won.payday.mydata.domain.FinanceSync;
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
@Table(name = "auto_transfer", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"source_account_id", "source_key"})
    })
@Check(name = "ck_auto_transfer_erd_v21", constraints =
    "(amount >= 0)")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AutoTransfer {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "source_account_id", nullable = false)
    private Long sourceAccountId;

    @Column(name = "sync_id", nullable = false)
    private Long syncId;

    @Column(name = "source_key", nullable = false, length = 128)
    private String sourceKey;

    @Column(name = "scheduled_org_code", nullable = true, length = 64)
    private String scheduledOrgCode;

    @Column(name = "destination_account_key", nullable = true, length = 128)
    private String destinationAccountKey;

    @Column(name = "destination_bank_account_id", nullable = true)
    private Long destinationBankAccountId;

    @Column(name = "amount", nullable = false)
    private Long amount;

    @Column(name = "cycle_code", nullable = false, length = 64)
    private String cycleCode;

    @Column(name = "cycle_detail_code", nullable = true, length = 64)
    private String cycleDetailCode;

    @Column(name = "memo_masked", nullable = true, columnDefinition = "TEXT")
    private String memoMasked;

    @Column(name = "start_date", nullable = true)
    private LocalDate startDate;

    @Column(name = "end_date", nullable = true)
    private LocalDate endDate;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 32)
    private AutoTransferStatus status;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "rule_status", nullable = false, length = 32)
    private AutoTransferRuleStatus ruleStatus;

    // 식별자 필드가 쓰기 원천이며 연관관계는 읽기 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "source_account_id", nullable = false, insertable = false, updatable = false)
    private BankAccount sourceAccountRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "sync_id", nullable = false, insertable = false, updatable = false)
    private FinanceSync syncRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "destination_bank_account_id", nullable = true, insertable = false, updatable = false)
    private BankAccount destinationBankAccountRef;
}
