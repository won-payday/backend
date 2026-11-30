package com.won.payday.ai.service;

import com.won.payday.global.exception.BusinessException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AiJsonSchemaValidatorTest {
    private final AiJsonSchemaValidator validator = new AiJsonSchemaValidator();

    @Test
    @DisplayName("기존 정상 JSON 형식 예시 14개를 각 계약으로 검증한다")
    void validatesShapeFixtures() throws Exception {
        for (String name : List.of("common-input", "common-output", "cashflow-input", "cashflow-output",
                "debt-input", "debt-output", "saving-investment-input", "saving-investment-output",
                "supervisor-input", "supervisor-output", "customer-question", "daily-cashflow",
                "modification-comparison", "reanalysis-request")) {
            var data = fixture("shape/" + name + ".json");
            assertDoesNotThrow(() -> validator.validate(name, data), name);
        }
    }

    @Test
    @DisplayName("기존 비정상 JSON 예시 6개를 거부한다")
    void rejectsInvalidFixtures() throws Exception {
        for (var e : Map.of("negative-money", "common-input", "wrong-type", "common-input",
                "unknown-enum", "cashflow-output", "extra-field", "debt-output",
                "missing-required", "supervisor-output", "claimed-verified", "common-output").entrySet()) {
            var data = fixture("invalid/" + e.getKey() + ".json");
            assertThrows(BusinessException.class, () -> validator.validate(e.getValue(), data), e.getKey());
        }
    }

    @Test
    @DisplayName("동일 JSON 키 중복 및 뒤에 덧붙은 JSON을 거절한다")
    void rejectsAmbiguousJson() {
        assertThrows(BusinessException.class, () -> validator.readObject("{\"amount\":1,\"amount\":2}"));
        assertThrows(BusinessException.class, () -> validator.readObject("{} {}"));
    }

    private Map<String, Object> fixture(String path) throws Exception {
        try (var in = getClass().getResourceAsStream("/fixtures/ai/" + path)) {
            assertNotNull(in, path);
            return validator.readObject(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }
}

