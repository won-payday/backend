package com.won.payday.ai.service;

import com.won.payday.ai.dto.FinancialSnapshot.FinanceSyncRow;
import com.won.payday.global.domain.FinanceEnums.LookupStatus;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FinancialLookupStatusTest {
    private static final OffsetDateTime TIME = OffsetDateTime.parse("2026-11-25T12:00:00+09:00");

    @Test
    @DisplayName("성공한 0건 조회, 일부 조회, 실패, 미연결, 조회 기록 없음을 구분한다")
    void distinguishesStatus() {
        var states = FinancialDataQueryService.summarize(List.of(
                sync(1, "LOAN", "BANK-008", "SUCCESS", 0, true, TIME),
                sync(2, "CARD", "CARD-004", "FAILED", null, false, TIME),
                sync(3, "CARD", "WOORICARD", "PARTIAL", 1, false, TIME),
                sync(4, "SECURITIES", "SEC-001", "NOT_CONNECTED", null, false, TIME),
                sync(5, "SAVINGS", "BANK-002", "FAILED", null, false, TIME)));
        assertEquals(LookupStatus.SUCCESS, states.get("LOAN"));
        assertEquals(LookupStatus.PARTIAL, states.get("CARD"));
        assertEquals(LookupStatus.NOT_CONNECTED, states.get("SECURITIES"));
        assertEquals(LookupStatus.FAILED, states.get("BANK"));
        assertEquals(LookupStatus.FAILED, states.get("SAVINGS"));
    }

    @Test
    @DisplayName("같은 원천의 최신 조회를 사용하고 모든 페이지를 받지 못하면 성공으로 확정하지 않는다")
    void usesLatest() {
        var states = FinancialDataQueryService.summarize(List.of(
                sync(1, "LOAN", "BANK-008", "SUCCESS", 0, true, TIME.minusDays(1)),
                sync(2, "LOAN", "BANK-008", "FAILED", null, false, TIME),
                sync(3, "BANK", "BANK-004", "SUCCESS", 3, false, TIME)));
        assertEquals(LookupStatus.FAILED, states.get("LOAN"));
        assertEquals(LookupStatus.PARTIAL, states.get("BANK"));
    }

    private static FinanceSyncRow sync(long id, String scope, String endpoint, String status,
            Integer count, boolean all, OffsetDateTime at) {
        return new FinanceSyncRow(id, "MOCK", scope, "scope", "MOCK_MYDATA", endpoint,
                status, at, at, null, null, count, all);
    }
}

