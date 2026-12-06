package com.won.payday.payday.service;

import com.won.payday.mydata.service.MockSourceReplay;
import java.text.Normalizer;
import java.util.Locale;

/** 회사명 원문은 저장/AI 전송하지 않는다. #54의 입금 식별과 같은 정규화 경계를 사용한다. */
public final class CompanyMatchToken {
    private CompanyMatchToken() {}

    public static String of(String employer,String loginId) {
        String value=Normalizer.normalize(employer.strip(),Normalizer.Form.NFKC);
        // 기존 합성 원천의 자기 고객 회사 식별자는 변경하지 않는다. 실제 기관 토큰이 아니다.
        String persona=loginId;
        if("PAYDAY".equals(loginId)) persona="P01";
        else if(loginId!=null && loginId.matches("PAYDAY0[2-5]")) persona="P"+loginId.substring(6);
        if(persona!=null && persona.matches("P0[1-5]") && value.equals("모의회사 "+persona))
            value="MOCK_EMPLOYER_"+persona;
        // 기존 입력과 활성화된 PAYDAY 계정의 해시 결과는 그대로 유지한다.
        if(loginId!=null && loginId.matches("P0[1-5]") && value.equals("MOCK_EMPLOYER_"+loginId)) return value;
        return "company_v1_"+MockSourceReplay.sha256(value.toLowerCase(Locale.ROOT).replaceAll("\\s+"," "));
    }
}
