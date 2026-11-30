package com.won.payday.ai.dto;

import com.won.payday.global.domain.FinanceEnums.AgentType;
import java.util.Map;

/** 한 번의 분야별 분석에 필요한 입력과 서버 전용 참조표. 전체 객체를 모델에 전달하지 않는다. */
public record PreparedAnalysisInputs(
        AiInputDto cashflow,
        AiInputDto debt,
        AiInputDto savingInvestment,
        Map<String, Object> supervisorBase,
        Map<String, SourceReference> references,
        boolean loanAnalysisRequired
) {
    public record SourceReference(String kind, long databaseId) {}

    public PreparedAnalysisInputs {
        supervisorBase = AiInputDto.immutableObject(supervisorBase);
        references = Map.copyOf(references);
    }

    public AiInputDto inputFor(AgentType agent) {
        return switch (agent) {
            case CASHFLOW -> cashflow;
            case DEBT -> debt;
            case SAVING_INVESTMENT -> savingInvestment;
            default -> throw new IllegalArgumentException("전문 AI 입력이 아닙니다.");
        };
    }

    @Override
    public String toString() { return "PreparedAnalysisInputs[redacted]"; }
}

