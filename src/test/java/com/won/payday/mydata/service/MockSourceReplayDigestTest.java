package com.won.payday.mydata.service;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class MockSourceReplayDigestTest {

    @Test
    @DisplayName("은행 거래 digest는 고객 분류 필드와 분류 출처를 제외한다")
    void bankDigestExcludesClassificationFields() {
        for (String key : List.of("category", "classification_status", "classification_source",
                "consumption_included", "cashflow_included", "expense_schedule_id")) {
            assertTrue(MockSourceReplay.BANK_TRANSACTION_DIGEST.contains("-'" + key + "'"), key);
        }
    }

    @Test
    @DisplayName("카드 이용 digest는 고객 분류 필드와 분류 출처를 제외한다")
    void cardDigestExcludesClassificationFields() {
        for (String key : List.of("category", "classification_status", "classification_source", "consumption_included")) {
            assertTrue(MockSourceReplay.CARD_USAGE_DIGEST.contains("-'" + key + "'"), key);
        }
    }
}
