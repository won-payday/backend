package com.won.payday.ai.service;

import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationContext;

/** 격리 통합 테스트 전용: 실제 금융 준비 서비스 호출, 모델/실행 호출 없음. */
public final class FinancialPreparationProbe {
    private FinancialPreparationProbe() {}

    public record Result(Map<String,Object> fact, Long shortfallKrw) {}

    public static Map<String,Object> prepare(ApplicationContext context, long owner, long deposit, long principal) {
        return inspect(context, owner, deposit, principal).fact();
    }

    public static Result inspect(ApplicationContext context, long owner, long deposit, long principal) {
        var lease = new AnalysisRunStore.Lease(owner, UUID.randomUUID(), 1L, 1L, UUID.randomUUID());
        var work = new AnalysisRunStore.Work(lease, deposit, principal, UUID.randomUUID(), null, null);
        var result = context.getBean(AnalysisFinancialInputs.class).load(work);
        var fact = result.prepared() == null ? null
                : V5RequestAssembler.object(result.prepared().analyze().payload().get("server_fact_pack"));
        return new Result(fact, result.shortfall() == null ? null : result.shortfall().amountKrw());
    }
}
