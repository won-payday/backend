package com.won.payday.notification.domain;

import com.won.payday.global.domain.CreatedTimeEntity;
import com.won.payday.global.domain.FinanceEnums.NotificationStatus;
import com.won.payday.member.domain.PaydayUser;
import com.won.payday.transaction.domain.BankTransaction;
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
@Table(name = "payday_notification", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"deposit_txn_id"})
    })
@Check(name = "ck_payday_notification_erd_v21", constraints =
    "(status IN ('PENDING','SENT','FAILED','SUPPRESSED'))" + " AND " +
    "(status <> 'SENT' OR sent_at IS NOT NULL)")
@Getter
@Setter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PaydayNotification extends CreatedTimeEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "deposit_txn_id", nullable = false)
    private Long depositTxnId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 32)
    private NotificationStatus status;

    @Column(name = "sent_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime sentAt;

    // 식별자 필드가 쓰기 원천이며 연관관계는 읽기 및 FK 매핑에만 사용한다.
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, insertable = false, updatable = false)
    private PaydayUser userRef;

    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "deposit_txn_id", nullable = false, insertable = false, updatable = false)
    private BankTransaction depositTxnRef;
}
