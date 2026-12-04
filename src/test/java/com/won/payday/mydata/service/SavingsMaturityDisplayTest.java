package com.won.payday.mydata.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.won.payday.global.domain.FinanceEnums.ContractStatus;
import com.won.payday.global.domain.FinanceEnums.MaturityHandling;
import com.won.payday.global.domain.WonAmount;
import com.won.payday.mydata.dto.MydataDtos.Maturity;
import java.time.LocalDate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SavingsMaturityDisplayTest {
    private static final LocalDate AS_OF = LocalDate.of(2026, 11, 25);
    private static final LocalDate MATURITY = LocalDate.of(2027, 1, 5);
    private static final LocalDate PAYOUT = LocalDate.of(2027, 1, 6);
    // 테스트 전용 가상 원천. 고객 Seed·독립 금융 계산 기대값이 아니다.
    private static final long AMOUNT = 3_456_789L;

    @Test
    @DisplayName("확인된 자동해지 지급일과 금액은 계약 만기일과 구분한다")
    void confirmedPayout() {
        assertEquals(new Maturity("2027-01-05", AMOUNT, "2027-01-06"),
                SavingsMaturityDisplay.fromFields(ContractStatus.ACTIVE, MATURITY, PAYOUT, AMOUNT,
                        "CONFIRMED", MaturityHandling.AUTO_CLOSE, AS_OF));
    }

    @Test
    @DisplayName("최소 양수 지급액은 확정 지급 정보로 제공한다")
    void acceptsOneWonPayout() {
        assertEquals(new Maturity("2027-01-05", 1L, "2027-01-06"),
                SavingsMaturityDisplay.fromFields(ContractStatus.ACTIVE, MATURITY, PAYOUT, 1L,
                        "CONFIRMED", MaturityHandling.AUTO_CLOSE, AS_OF));
    }

    @Test
    @DisplayName("자동 재예치, 수동 해지, 미확인, 기간·금액 오류는 지급 예정액으로 확정하지 않는다")
    void hidesUnverifiedPayout() {
        var unknown = new Maturity("2027-01-05", null, null);
        for (var handling : new MaturityHandling[]{MaturityHandling.RENEW, MaturityHandling.MANUAL,
                MaturityHandling.UNKNOWN, null}) {
            assertEquals(unknown, SavingsMaturityDisplay.fromFields(ContractStatus.ACTIVE, MATURITY, PAYOUT,
                    AMOUNT, "CONFIRMED", handling, AS_OF));
        }
        for (String status : new String[]{"UNKNOWN", "CONDITIONAL", null}) {
            assertEquals(unknown, SavingsMaturityDisplay.fromFields(ContractStatus.ACTIVE, MATURITY, PAYOUT,
                    AMOUNT, status, MaturityHandling.AUTO_CLOSE, AS_OF));
        }
        assertEquals(unknown, SavingsMaturityDisplay.fromFields(ContractStatus.ACTIVE, MATURITY, null,
                AMOUNT, "CONFIRMED", MaturityHandling.AUTO_CLOSE, AS_OF));
        for (Long amount : new Long[]{null, -1L, 0L, WonAmount.MAX_KRW + 1L}) {
            assertEquals(unknown, SavingsMaturityDisplay.fromFields(ContractStatus.ACTIVE, MATURITY, PAYOUT,
                    amount, "CONFIRMED", MaturityHandling.AUTO_CLOSE, AS_OF));
        }
        assertEquals(unknown, SavingsMaturityDisplay.fromFields(ContractStatus.ACTIVE, MATURITY, AS_OF,
                AMOUNT, "CONFIRMED", MaturityHandling.AUTO_CLOSE, AS_OF));
        assertEquals(unknown, SavingsMaturityDisplay.fromFields(ContractStatus.ACTIVE, MATURITY, PAYOUT,
                AMOUNT, "CONFIRMED", MaturityHandling.AUTO_CLOSE, PAYOUT.plusDays(1)));
        assertNull(SavingsMaturityDisplay.fromFields(ContractStatus.CLOSED, MATURITY, PAYOUT,
                AMOUNT, "CONFIRMED", MaturityHandling.AUTO_CLOSE, AS_OF));
        assertNull(SavingsMaturityDisplay.fromFields(ContractStatus.ACTIVE, null, PAYOUT,
                AMOUNT, "CONFIRMED", MaturityHandling.AUTO_CLOSE, AS_OF));
    }
}
