package com.won.payday.notification.domain;

import jakarta.persistence.*;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.hibernate.annotations.Check;

/** ERD 매핑 및 제약. 상태 변경은 PushService의 소유권·DB 잠금 경계로만 수행한다. */
@Entity
@Table(name = "push_client", uniqueConstraints = {
    @UniqueConstraint(columnNames = {"device_id", "client_ref"})
})
@Check(name = "ck_push_client_erd_v21", constraints = "(sequence BETWEEN 1 AND 9007199254740991)")
public class PushClient {
    protected PushClient() {}

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "device_id", nullable = false)
    private Long deviceId;

    @Column(name = "client_ref", nullable = false)
    private UUID clientRef;

    @Column(name = "sequence", nullable = false)
    private Long sequence;

    @Column(name = "active", nullable = false)
    private Boolean active;

    @Column(name = "last_seen_at", nullable = false, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime lastSeenAt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "device_id", nullable = false, insertable = false, updatable = false)
    private PushDevice deviceIdRef;

}
