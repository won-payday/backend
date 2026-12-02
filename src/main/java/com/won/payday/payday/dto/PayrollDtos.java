package com.won.payday.payday.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.won.payday.global.domain.FinanceEnums.PaydayShiftRule;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.Map;
import java.util.Set;

public final class PayrollDtos {
    private PayrollDtos() {}

    public record SettingsInput(@NotBlank @Size(max=128) String salaryAccountRef,
                                @NotBlank @Size(max=128) String livingAccountRef,
                                @NotBlank @Size(max=100) String employer,
                                @NotNull @Min(1) @Max(31) Integer payday,
                                @NotNull Boolean notifications,
                                PaydayShiftRule paydayShiftRule) {
        @JsonCreator(mode=JsonCreator.Mode.DELEGATING)
        public static SettingsInput fromJson(Map<String,Object> values) {
            if(values==null || !values.keySet().containsAll(Set.of("salaryAccountRef","livingAccountRef","employer","payday","notifications"))
                    || !Set.of("salaryAccountRef","livingAccountRef","employer","payday","notifications","paydayShiftRule").containsAll(values.keySet())
                    || !(values.get("salaryAccountRef") instanceof String salary)
                    || !(values.get("livingAccountRef") instanceof String living)
                    || !(values.get("employer") instanceof String employer)
                    || !(values.get("payday") instanceof Number payday)
                    || !(values.get("notifications") instanceof Boolean notifications)) throw invalid();
            try {
                var shift=values.containsKey("paydayShiftRule")
                    ? PaydayShiftRule.valueOf((String)values.get("paydayShiftRule")) : PaydayShiftRule.UNKNOWN;
                return new SettingsInput(salary,living,employer,new BigDecimal(payday.toString()).intValueExact(),notifications,shift);
            } catch(RuntimeException invalid) { throw invalid(); }
        }
        @Override public String toString() { return "SettingsInput[redacted]"; }
    }

    public record Settings(String salaryAccountRef,String livingAccountRef,String employer,
                           int payday,boolean notifications,PaydayShiftRule paydayShiftRule) {
        @Override public String toString() { return "Settings[redacted]"; }
    }

    private static BusinessException invalid() { return new BusinessException(ErrorCode.INVALID_INPUT); }
}
