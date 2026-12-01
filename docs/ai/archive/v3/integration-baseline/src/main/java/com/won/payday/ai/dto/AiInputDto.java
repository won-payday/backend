package com.won.payday.ai.dto;

import com.won.payday.global.domain.FinanceEnums.AgentType;
import java.util.*;
import java.util.stream.Collectors;

/** 역할별 JSON 계약의 전송 DTO. Entity와 DB ID 역매핑은 포함하지 않는다. */
public record AiInputDto(AgentType agentType, Map<String, Object> payload) {
    public AiInputDto {
        Objects.requireNonNull(agentType);
        payload = immutableObject(payload);
    }

    public String schemaName() {
        return switch (agentType) {
            case CASHFLOW -> "cashflow-input";
            case DEBT -> "debt-input";
            case SAVING_INVESTMENT -> "saving-investment-input";
            case SUPERVISOR -> "supervisor-input";
            default -> throw new IllegalArgumentException("현재 분야별 계약에서 지원하지 않는 AI 역할입니다.");
        };
    }

    /** JSON null을 유지하고 중첩 자료까지 복사한다. */
    public static Map<String, Object> immutableObject(Map<String, Object> input) {
        var out = new LinkedHashMap<String, Object>();
        input.forEach((k, v) -> out.put(k, freeze(v)));
        return Collections.unmodifiableMap(out);
    }

    private static Object freeze(Object v) {
        if (v instanceof Map<?, ?> m) {
            var out = new LinkedHashMap<String, Object>();
            m.forEach((k, value) -> out.put((String) k, freeze(value)));
            return Collections.unmodifiableMap(out);
        }
        if (v instanceof List<?> list) {
            return list.stream().map(AiInputDto::freeze).collect(Collectors.toUnmodifiableList());
        }
        return v;
    }

    @Override
    public String toString() { return "AiInputDto[" + agentType + ", redacted]"; }
}

