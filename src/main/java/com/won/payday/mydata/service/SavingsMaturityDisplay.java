package com.won.payday.mydata.service;

import com.won.payday.account.domain.SavingsContract;
import com.won.payday.global.domain.FinanceEnums.ContractStatus;
import com.won.payday.global.domain.FinanceEnums.MaturityHandling;
import com.won.payday.global.domain.WonAmount;
import com.won.payday.mydata.dto.MydataDtos.Maturity;
import java.time.LocalDate;
import java.time.ZoneId;

/** 조회 전용. 호출자는 소유권·기관 조회 증빙을 확인해야 한다. 배분 재원이나 거래를 생성하지 않는다. */
public final class SavingsMaturityDisplay {
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private SavingsMaturityDisplay() {}

    public static Maturity fromVerifiedContract(SavingsContract contract) {
        LocalDate sourceDate = contract.getBalanceAsOf() == null ? null
                : contract.getBalanceAsOf().atZoneSameInstant(KST).toLocalDate();
        return fromFields(contract.getStatus(), contract.getMaturityDate(), contract.getMaturityPayoutDate(),
                contract.getMaturityPayoutAmount(), contract.getMaturityPayoutStatus(),
                contract.getMaturityHandling(), sourceDate);
    }

    static Maturity fromFields(ContractStatus status, LocalDate maturity, LocalDate payout,
                               Long amount, String payoutStatus, MaturityHandling handling, LocalDate sourceDate) {
        if (status != ContractStatus.ACTIVE || maturity == null) return null;
        // 자동해지로 실제 지급되는 원천만 예정 수입으로 표시할 수 있다.
        // 잔액·계약 만기일에서 지급액/일을 추정하지 않는다.
        boolean confirmed = sourceDate != null && payout != null && !payout.isBefore(maturity)
                && !payout.isBefore(sourceDate) && amount != null && amount >= 0 && amount <= WonAmount.MAX_KRW
                && "CONFIRMED".equals(payoutStatus) && handling == MaturityHandling.AUTO_CLOSE;
        return new Maturity(maturity.toString(), confirmed ? amount : null, confirmed ? payout.toString() : null);
    }
}
