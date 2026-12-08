package com.won.payday.presentation.domain;

import jakarta.persistence.*;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.hibernate.annotations.Check;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** 익명 행사 전용 한 행. 고객/금융 FK 없음. JDBC 잠금 경계에서만 변경한다. */
@Entity
@Table(name="presentation_state")
@Check(name="ck_presentation_state_erd_v21",constraints="(id = 1) AND (jsonb_typeof(state_json) = 'object')")
public class PresentationState {
    protected PresentationState() {}
    @Id @Column(name="id",nullable=false)
    private Long id;
    @Column(name="event_id",nullable=false)
    private UUID eventId;
    @Column(name="expires_at",nullable=false,columnDefinition="TIMESTAMPTZ")
    private OffsetDateTime expiresAt;
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name="state_json",nullable=false,columnDefinition="JSONB")
    private String stateJson;
}
