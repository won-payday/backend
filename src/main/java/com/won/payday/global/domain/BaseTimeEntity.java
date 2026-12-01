package com.won.payday.global.domain;

import jakarta.persistence.Column;
import jakarta.persistence.MappedSuperclass;
import java.time.OffsetDateTime;
import lombok.Getter;
import org.springframework.data.annotation.LastModifiedDate;

/** 생성·수정 시각을 Auditing으로 관리하는 테이블에 사용한다(현재 allocation_plan). */
@Getter
@MappedSuperclass
public abstract class BaseTimeEntity extends CreatedTimeEntity {
    @LastModifiedDate
    @Column(name = "updated_at", nullable = false, columnDefinition = "TIMESTAMPTZ")
    private OffsetDateTime updatedAt;
}
