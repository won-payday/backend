package com.won.payday.payday.dto;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import com.won.payday.global.domain.FinanceEnums.PaydayShiftRule;
import com.won.payday.global.exception.BusinessException;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PayrollDtosTest {
    private static Map<String,Object> input() {
        return new HashMap<>(Map.of("salaryAccountRef","a","livingAccountRef","a","employer","company",
                "payday",31,"notifications",false));
    }

    @Test
    @DisplayName("급여일 규칙 생략과 명시는 같은 고정 직전 영업일 값")
    void defaultRule() {
        var input = input();
        assertEquals(PaydayShiftRule.PREVIOUS_BUSINESS_DAY, PayrollDtos.SettingsInput.fromJson(input).paydayShiftRule());
        input.put("paydayShiftRule","PREVIOUS_BUSINESS_DAY");
        assertEquals(PaydayShiftRule.PREVIOUS_BUSINESS_DAY, PayrollDtos.SettingsInput.fromJson(input).paydayShiftRule());
    }

    @Test
    @DisplayName("지원하지 않는 휴일 규칙과 명시 null은 잘못된 요청")
    void rejectsOtherRules() {
        for (String rule : new String[]{"CALENDAR_DAY","NEXT_BUSINESS_DAY","UNKNOWN","invalid",null}) {
            var input = input();
            input.put("paydayShiftRule",rule);
            assertThrows(BusinessException.class, () -> PayrollDtos.SettingsInput.fromJson(input));
        }
    }
}
