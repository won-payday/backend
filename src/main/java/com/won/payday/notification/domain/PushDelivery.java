package com.won.payday.notification.domain;

import jakarta.persistence.*;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.hibernate.annotations.Check;

/** ERD 매핑 및 제약. 상태 변경은 PushService의 소유권·DB 잠금 경계로만 수행한다. */
@Entity
@Table(name = "push_delivery", uniqueConstraints = {
    @UniqueConstraint(columnNames = {"notification_id", "device_id"}),
    @UniqueConstraint(columnNames = {"public_id"})
}, indexes = {
    @Index(name = "idx_push_delivery_device_state", columnList = "device_id, state")
})
@Check(name = "ck_push_delivery_erd_v21", constraints = "(state IN ('PENDING','OFFERED','ACKNOWLEDGED','CLAIMED','SENDING','SENT','FAILED','UNKNOWN','SUPPRESSED')) AND (state NOT IN ('CLAIMED','SENDING','SENT','FAILED','UNKNOWN') OR claimed_at IS NOT NULL) AND (((state IN ('ACKNOWLEDGED','SENT','FAILED','UNKNOWN','SUPPRESSED') AND finished_at IS NOT NULL) OR (state IN ('PENDING','OFFERED','CLAIMED','SENDING') AND finished_at IS NULL))) AND (state NOT IN ('OFFERED','ACKNOWLEDGED') OR offered_client_ref IS NOT NULL)")
public class PushDelivery {
    protected PushDelivery() {}

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "notification_id", nullable = false)
    private Long notificationId;

    @Column(name = "device_id", nullable = false)
    private Long deviceId;

    @Column(name = "public_id", nullable = false)
    private UUID publicId;

    @Column(name = "state", nullable = false, length = 32)
    private String state;

    @Column(name = "created_at", nullable = false, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime createdAt;

    @Column(name = "offered_client_ref", nullable = true)
    private UUID offeredClientRef;

    @Column(name = "claimed_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime claimedAt;

    @Column(name = "finished_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime finishedAt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "notification_id", nullable = false, insertable = false, updatable = false)
    private PaydayNotification notificationIdRef;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "device_id", nullable = false, insertable = false, updatable = false)
    private PushDevice deviceIdRef;

}
