package com.won.payday.notification.domain;

import jakarta.persistence.*;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.hibernate.annotations.Check;
import com.won.payday.member.domain.PaydayUser;

/** ERD 매핑 및 제약. 상태 변경은 PushService의 소유권·DB 잠금 경계로만 수행한다. */
@Entity
@Table(name = "push_device", uniqueConstraints = {
    @UniqueConstraint(columnNames = {"device_ref"}),
    @UniqueConstraint(columnNames = {"endpoint_hash"})
}, indexes = {
    @Index(name = "idx_push_device_user", columnList = "user_id")
})
@Check(name = "ck_push_device_erd_v21", constraints = "(((endpoint_hash IS NULL AND sealed_subscription IS NULL AND subscribed_at IS NULL AND expires_at IS NULL) OR (endpoint_hash IS NOT NULL AND sealed_subscription IS NOT NULL AND subscribed_at IS NOT NULL)))")
public class PushDevice {
    protected PushDevice() {}

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "device_ref", nullable = false)
    private UUID deviceRef;

    @Column(name = "created_at", nullable = false, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime createdAt;

    @Column(name = "endpoint_hash", nullable = true, length = 43)
    private String endpointHash;

    @Column(name = "sealed_subscription", nullable = true, length = 4096)
    private String sealedSubscription;

    @Column(name = "subscribed_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime subscribedAt;

    @Column(name = "expires_at", nullable = true, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime expiresAt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, insertable = false, updatable = false)
    private PaydayUser userIdRef;

}
