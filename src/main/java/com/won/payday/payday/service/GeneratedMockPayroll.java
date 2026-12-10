package com.won.payday.payday.service;

import com.won.payday.mydata.service.MockSourceReplay;
import com.won.payday.transaction.domain.BankTransaction;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Objects;

/** 관리자 전용 추가 모의 급여의 결정적 원천 식별자. 일반 기관 입금과 분리한다. */
public final class GeneratedMockPayroll {
    public static final String MARKER="ADMIN_GENERATED_MOCK_PAYROLL";
    private static final String PREFIX="admin-mock-payroll-";
    private GeneratedMockPayroll() {}

    // QR/기존 전용 고객은 각자의 기존 승인 자료 경로를 유지한다.
    public static boolean allowedLogin(String login) {
        return login!=null&&login.matches("[A-Z0-9]{1,10}")
                &&!login.matches("J9[A-F0-9]{8}|STU[A-Z0-9]{1,7}|D194[A-Z0-9]{5}[1-6]");
    }

    public static String accountRef(long owner,String login,String persona) {
        if(owner<=0||!allowedLogin(login)||persona==null||!persona.matches("P0[1-5]"))return null;
        String fixed="P01".equals(persona)?"PAYDAY":"PAYDAY"+persona.substring(1);
        return fixed.equals(login)?persona+"-B001":"SG"+owner+"-"+persona+"-B001";
    }

    /** 소유자/계좌/회사/월에 결합. 64자 외부 참조 상한 안에 유지한다. */
    public static String reference(long owner,long account,LocalDate date,String companyToken) {
        return PREFIX+MockSourceReplay.sha256(owner+":"+account+":"+YearMonth.from(date)+":"+companyToken).substring(0,40);
    }

    public static boolean isReference(String ref) {
        return ref!=null&&ref.matches(PREFIX+"[0-9a-f]{40}");
    }

    public static boolean matches(BankTransaction txn,long owner) {
        return txn!=null&&txn.getAccountId()!=null&&txn.getTransDate()!=null
                &&txn.getCounterpartyToken()!=null&&MARKER.equals(txn.getRawTransClass())
                &&isReference(txn.getSourceRowKey())
                &&Objects.equals(txn.getSourceRowKey(),txn.getExternalTxnId())
                &&txn.getSourceRowKey().equals(reference(owner,txn.getAccountId(),txn.getTransDate(),txn.getCounterpartyToken()));
    }
}
