package com.won.payday.payday.service;

import com.won.payday.payday.dto.SalaryDtos.Recommendation;
import java.time.OffsetDateTime;

/** 신규·기존 급여 배분 가능 여부의 읽기 전용 업무 계약. 구현체는 고객 잠금 트랜잭션을 공유한다. */
public interface SalaryRecommendation {
    Recommendation evaluate(long owner, long depositId, long cap, OffsetDateTime creditedAt);
}
