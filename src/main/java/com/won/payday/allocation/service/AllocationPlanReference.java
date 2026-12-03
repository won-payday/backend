package com.won.payday.allocation.service;

import com.won.payday.allocation.domain.AllocationPlan;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** 영구 계획 API들이 공유하는 불투명 참조. 조회 시 고객 소유권은 별도로 검증한다. */
public final class AllocationPlanReference {
    private AllocationPlanReference() {}

    public static String of(AllocationPlan plan) {
        String stableKey = "allocation-plan:v1:" + plan.getId() + ":" + plan.getDepositTxnId();
        return UUID.nameUUIDFromBytes(stableKey.getBytes(StandardCharsets.UTF_8)).toString();
    }
}
