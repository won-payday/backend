package com.won.payday.payday.controller;

import jakarta.validation.Validation;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DemoPayrollDepositRequestValidationTest {

    @Test
    @DisplayName("선택적 입금 참조는 생략 가능하고 허용된 문자와 길이만 통과한다")
    void validatesOptionalDepositRef() {
        LocalDate day = LocalDate.of(2026, 12, 7);
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            var validator = factory.getValidator();
            assertTrue(validator.validate(new DemoPayrollDepositController.Request(day, null)).isEmpty());
            for (String valid : List.of("A", "demo-payroll_P02-2026-12-07", "a".repeat(128))) {
                assertTrue(validator.validate(new DemoPayrollDepositController.Request(day, valid)).isEmpty());
            }
            for (String invalid : List.of("", " ", "a b", "a/b", "한글", "a\n", "a".repeat(129))) {
                var errors = validator.validate(new DemoPayrollDepositController.Request(day, invalid));
                assertEquals(1, errors.size());
                assertEquals("depositRef", errors.iterator().next().getPropertyPath().toString());
            }
            var errors = validator.validate(new DemoPayrollDepositController.Request(null, null));
            assertEquals(1, errors.size());
            assertEquals("demoDate", errors.iterator().next().getPropertyPath().toString());
        }
    }
}
