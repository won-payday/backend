package com.won.payday.payday.dto;

import com.won.payday.global.validation.RequestFields;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.won.payday.global.domain.FinanceEnums.PaydayShiftRule;
import com.won.payday.payday.service.PayrollCalendar;
import io.swagger.v3.oas.annotations.media.Schema;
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
                                @Schema(allowableValues={"PREVIOUS_BUSINESS_DAY"}, defaultValue="PREVIOUS_BUSINESS_DAY",
                                        description="생략 시 직전 영업일 고정") PaydayShiftRule paydayShiftRule) {
        @JsonCreator(mode=JsonCreator.Mode.DELEGATING)
        public static SettingsInput fromJson(Map<String,Object> values) {
            if(!RequestFields.allowed(values, Set.of("salaryAccountRef","livingAccountRef","employer","payday","notifications"), Set.of("salaryAccountRef","livingAccountRef","employer","payday","notifications","paydayShiftRule"))
                    || !(values.get("salaryAccountRef") instanceof String salary)
                    || !(values.get("livingAccountRef") instanceof String living)
                    || !(values.get("employer") instanceof String employer)
                    || !(values.get("payday") instanceof Number payday)
                    || !(values.get("notifications") instanceof Boolean notifications)) throw invalid();
            try {
                var shift=values.containsKey("paydayShiftRule")
                    ? PaydayShiftRule.valueOf((String)values.get("paydayShiftRule")) : PayrollCalendar.RULE;
                if (shift != PayrollCalendar.RULE) throw invalid();
                return new SettingsInput(salary,living,employer,new BigDecimal(payday.toString()).intValueExact(),notifications,shift);
            } catch(RuntimeException invalid) { throw invalid(); }
        }
        @Override public String toString() { return "SettingsInput[redacted]"; }
    }

    public record Settings(String salaryAccountRef,String livingAccountRef,String employer,
                           int payday,boolean notifications,
                           @Schema(allowableValues={"PREVIOUS_BUSINESS_DAY"}) PaydayShiftRule paydayShiftRule) {
        @Override public String toString() { return "Settings[redacted]"; }
    }

    /** configured는 저장 행 존재 여부이며 최초 설정 완료 여부와 다르다. */
    public record SavedSettings(boolean configured, String salaryAccountRef, String livingAccountRef,
                                String employer, Integer payday, Boolean notifications,
                                PaydayShiftRule paydayShiftRule) {
        public static SavedSettings absent() {
            return new SavedSettings(false, null, null, null, null, null, null);
        }
        @Override public String toString() { return "SavedSettings[redacted]"; }
    }

    private static BusinessException invalid() { return new BusinessException(ErrorCode.INVALID_INPUT); }
}
