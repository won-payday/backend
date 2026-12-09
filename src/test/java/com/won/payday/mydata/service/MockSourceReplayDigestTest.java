package com.won.payday.mydata.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.won.payday.global.domain.FinanceEnums.LookupStatus;
import com.won.payday.mydata.domain.FinanceSync;
import com.won.payday.mydata.repository.FinanceSyncRepository;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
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
    @Test
    @DisplayName("자동 분류가 쓰는 테이블은 모든 조회 범위의 digest에서 분류 컬럼을 뺀 식으로만 읽힌다")
    void autoClassificationWritesAreOutsideEverySyncDigest() throws Exception {
        long owner = 7L;
        OffsetDateTime asOf = OffsetDateTime.parse("2026-12-09T06:00:00+09:00");
        var rows = new ArrayList<FinanceSync>();
        long id = 1;
        for (var scope : MockMydataPolicy.Scope.values()) {
            var ctor = FinanceSync.class.getDeclaredConstructor();
            ctor.setAccessible(true);
            var row = ctor.newInstance();
            ReflectionTestUtils.setField(row, "id", id++);
            row.setUserId(owner);
            row.setInstitutionCode(scope.institution.code());
            row.setEndpointCode(scope.endpoint);
            row.setSourceSystem(scope.sourceSystem());
            row.setScopeKey("P01:MOCK_AGGREGATED");
            row.setLookupStatus(LookupStatus.SUCCESS);
            row.setRequestedAt(asOf);
            row.setDataAsOf(asOf);
            row.setRangeStart(LocalDate.parse("2026-06-01"));
            row.setRangeEnd(LocalDate.parse("2026-12-09"));
            row.setResultCount(0);
            row.setAllPagesFetched(true);
            rows.add(row);
        }
        var source = mock(FinanceSyncRepository.class);
        when(source.findAllOwnedByUserId(owner)).thenReturn(rows);
        var sql = new ArrayList<String>();
        JdbcTemplate jdbc = mock(JdbcTemplate.class, invocation -> {
            if (!"queryForObject".equals(invocation.getMethod().getName())) return null;
            sql.add(invocation.getArgument(0));
            return invocation.getArgument(1) == Long.class ? 0L : "digest";
        });

        var proofs = new MockSourceReplay(source, jdbc).snapshot(owner, asOf);

        assertEquals(MockMydataPolicy.Scope.values().length, proofs.size());
        assertTrue(proofs.values().stream().allMatch(MockSourceReplay.Proof::complete), "모든 범위가 digest까지 계산돼야 한다");
        var digests = sql.stream().filter(q -> q.contains("jsonb_agg")).toList();
        assertFalse(digests.isEmpty());
        for (String q : digests) {
            // 자동 분류가 새로 넣는 연결 행은 어떤 조회 증빙에도 들어가지 않는다.
            assertFalse(q.contains("transaction_match"), q);
            if (q.contains("FROM bank_transaction")) assertTrue(q.contains(MockSourceReplay.BANK_TRANSACTION_DIGEST), q);
            if (q.contains("FROM card_usage")) assertTrue(q.contains(MockSourceReplay.CARD_USAGE_DIGEST), q);
        }
        assertTrue(digests.stream().anyMatch(q -> q.contains("FROM bank_transaction")));
        assertTrue(digests.stream().anyMatch(q -> q.contains("FROM card_usage")));
    }
}
