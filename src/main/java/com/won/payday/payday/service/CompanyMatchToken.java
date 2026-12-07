package com.won.payday.payday.service;

import com.won.payday.mydata.service.MockSourceReplay;
import java.text.Normalizer;
import java.util.Locale;

/** 매칭에는 토큰만 사용한다. 표시용 회사명은 AI 전송하지 않는다. #54의 입금 식별과 같은 정규화 경계를 사용한다. */
public final class CompanyMatchToken {
    private CompanyMatchToken() {}

    public static String of(String employer) {
        String value=Normalizer.normalize(employer.strip(),Normalizer.Form.NFKC);
        return "company_v1_"+MockSourceReplay.sha256(value.toLowerCase(Locale.ROOT).replaceAll("\\s+"," "));
    }
}
