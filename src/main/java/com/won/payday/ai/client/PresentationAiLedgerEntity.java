package com.won.payday.ai.client;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;

/** 행사별 운영 장부. 행 초기화는 승인된 운영 절차로 수행한다. */
@Entity
@Table(name = "presentation_ai_ledger")
public class PresentationAiLedgerEntity {
    @Id
    @Column(name = "event_id", nullable = false)
    private UUID eventId;

    @Column(name = "records", nullable = false, columnDefinition = "text")
    private String records;

    protected PresentationAiLedgerEntity() {}
}
