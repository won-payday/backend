package com.won.payday.payday.service;

import com.won.payday.account.domain.BankAccount;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/** 발표 12/10의 승인 QR 급여 원천만 사용한다. 요청값이나 프론트 모드로 권한을 판단하지 않는다. */
final class FixedQrPayroll {
    private static final LocalDate EVENT = LocalDate.of(2026,12,10);
    private FixedQrPayroll() {}
    private static class Sources {
        private static final PendingPayrollSource APPROVED = new PendingPayrollSource();
    }

    static boolean qrLogin(String loginId) {
        return loginId!=null && (loginId.matches("STU[A-Z0-9]{1,7}") || loginId.matches("J9[A-F0-9]{8}"));
    }

    static PendingPayrollSource.Pending find(long owner,String loginId,List<BankAccount> accounts) {
        if(!qrLogin(loginId)) return null;
        String prefix="SG"+owner+"-";
        // 기존 고정 심사위원 매핑과 일반 고객 자료에는 적용하지 않는다.
        boolean namespaced=accounts.stream().anyMatch(a->Objects.equals(a.getUserId(),owner)
                && a.getSourceAccountKey()!=null && a.getSourceAccountKey().startsWith(prefix));
        if(!namespaced && loginId.startsWith("J9")) return null;
        var matching=Sources.APPROVED.forAdminOwner(EVENT,owner,loginId).stream()
                .filter(p->accounts.stream().anyMatch(a->Objects.equals(a.getUserId(),owner)
                        && "0010001".equals(a.getInstitutionCode())
                        && p.accountRef().equals(a.getSourceAccountKey()))).toList();
        if(matching.size()!=1) throw new BusinessException(ErrorCode.SYNC_CONFLICT);
        return matching.getFirst();
    }
}
