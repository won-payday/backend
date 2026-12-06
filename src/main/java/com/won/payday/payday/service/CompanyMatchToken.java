package com.won.payday.payday.service;

import com.won.payday.mydata.service.MockSourceReplay;
import java.text.Normalizer;
import java.util.Locale;

/** 회사명 원문은 저장/AI 전송하지 않는다. #54의 입금 식별과 같은 정규화 경계를 사용한다. */
public final class CompanyMatchToken {
    private CompanyMatchToken() {}

    public static String of(String employer) {
        String value=Normalizer.normalize(employer.strip(),Normalizer.Form.NFKC);
        return "company_v1_"+MockSourceReplay.sha256(value.toLowerCase(Locale.ROOT).replaceAll("\\s+"," "));
    }
}
