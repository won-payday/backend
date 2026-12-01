package com.won.payday.global.domain;

import java.util.Objects;
import static com.won.payday.global.domain.FinanceEnums.*;

/** REST/AI/DB 상태 경계. 성공 및 미확인 상태를 임의로 확정하지 않는다. */
public final class FinanceEnumMapper {
    private FinanceEnumMapper() {}

    public static String toWireRole(PersonaRole role) {
        return switch (Objects.requireNonNull(role)) {
            case PUDDING -> "pudding";
            case WIBEE -> "wibee";
            case DOOJI -> "dooji";
        };
    }
    public static PersonaRole fromWireRole(String value) {
        return switch (Objects.requireNonNull(value)) {
            case "pudding" -> PersonaRole.PUDDING;
            case "wibee" -> PersonaRole.WIBEE;
            case "dooji" -> PersonaRole.DOOJI;
            default -> throw new IllegalArgumentException("지원하지 않는 AI 역할입니다.");
        };
    }
    public static String toRestPlanStatus(PlanStatus value) {
        return switch (Objects.requireNonNull(value)) {
            case CONFIRMED -> "APPROVED";
            default -> value.name();
        };
    }
    public static String toRestExecutionStatus(ExecutionStatus value) {
        return switch (Objects.requireNonNull(value)) {
            case EXECUTED -> "SUCCEEDED";
            case PARTIALLY_EXECUTED -> "PARTIALLY_SUCCEEDED";
            default -> value.name();
        };
    }
    public static AccumulationType fromFssAccumulation(String rawCode) {
        if (rawCode == null) return AccumulationType.UNKNOWN;
        return switch (rawCode) {
            case "S" -> AccumulationType.FIXED;
            case "F" -> AccumulationType.FLEXIBLE;
            default -> AccumulationType.UNKNOWN;
        };
    }
}
