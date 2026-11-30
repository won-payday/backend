package com.won.payday.global.domain;

import jakarta.persistence.Column;
import jakarta.persistence.MappedSuperclass;
import java.time.OffsetDateTime;
import lombok.Getter;
import org.springframework.data.annotation.LastModifiedDate;

/** Only for tables with both audit columns (currently allocation_plan). */
@Getter
@MappedSuperclass
public abstract class BaseTimeEntity extends CreatedTimeEntity {
    @LastModifiedDate
    @Column(name = "updated_at", nullable = false, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime updatedAt;
}
