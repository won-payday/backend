package com.won.payday.account.service;

/** 청구 총액과 미납액의 포함 관계에 대한 공통 산식. AI·홈·캘린더에서 동일하게 사용한다. */
public final class CardBillBalance {
    private CardBillBalance() {}

    public static Long remaining(String status, Long confirmed, Long estimated, Long paid, Long unpaid,
                                 Boolean unpaidInConfirmed) {
        if ("UNKNOWN".equals(status)) return null;
        if ("ESTIMATED".equals(status)) {
            // 예상 청구액에 별도 미납액을 중복 합산하지 않는다.
            return java.util.Objects.equals(paid, 0L) && java.util.Objects.equals(unpaid, 0L) ? estimated : null;
        }
        if (confirmed == null || paid == null || unpaid == null
                || confirmed < 0 || paid < 0 || unpaid < 0 || paid > confirmed) return null;
        long remaining = confirmed - paid;
        if (unpaid == 0L) return remaining;
        if (Boolean.TRUE.equals(unpaidInConfirmed)) return remaining == unpaid ? remaining : null;
        if (Boolean.FALSE.equals(unpaidInConfirmed)) return Math.addExact(remaining, unpaid);
        return null;
    }
}
