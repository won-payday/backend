package com.won.payday.mydata.service;

import com.won.payday.payday.service.CompanyMatchToken;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import static com.won.payday.mydata.service.PayrollRecommendationReader.infer;
import static org.junit.jupiter.api.Assertions.*;

class PayrollRecommendationReaderTest {
    private static final LocalDate TODAY=LocalDate.parse("2026-11-25");
    private static final String REF="P01-B001", MEMO="급여: 모의회사 P01";

    private static PayrollRecommendationReader.Observation row(String ref,String day,String memo) {
        return new PayrollRecommendationReader.Observation(ref,LocalDate.parse(day),memo,
                CompanyMatchToken.of("모의회사 P01"));
    }

    private static List<PayrollRecommendationReader.Observation> original(String memo) {
        return List.of(row(REF,"2026-08-25",memo),row(REF,"2026-09-23",memo),
                row(REF,"2026-10-23",memo),row(REF,"2026-11-25",memo));
    }

    @Test
    @DisplayName("추석 및 주말 직전 영업일 입금에도 25일과 동일 급여 계좌를 추천한다")
    void recommendsFromRepeatedSalary() {
        var result=infer(original(MEMO),TODAY);
        assertNotNull(result);
        assertEquals(REF,result.salaryAccountRef());
        assertEquals("모의회사 P01",result.employer());
        assertEquals(25,result.payday());
        assertEquals(4,result.sampleCount());
    }

    @Test
    @DisplayName("근거 부족·중복 날짜·복수 급여계좌·누락 월은 임의 추천하지 않는다")
    void refusesUncertainRecurrence() {
        var data=original(MEMO);
        assertNull(infer(data.subList(0,2),TODAY));
        assertNull(infer(List.of(data.get(0),data.get(1),data.get(1)),TODAY));
        assertNull(infer(List.of(data.get(0),data.get(1),row("P01-B002","2026-10-23",MEMO)),TODAY));
        assertNull(infer(List.of(data.get(0),data.get(2),data.get(3)),TODAY));
        assertNull(infer(data,LocalDate.parse("2027-03-01")));
    }

    @Test
    @DisplayName("월별 반복은 있어도 일정 또는 회사명 근거가 불명확하면 해당 필드는 null")
    void supportsPartialRecommendation() {
        var result=infer(List.of(row(REF,"2026-09-17","모의 급여"),row(REF,"2026-10-21","무관한 메모"),
                row(REF,"2026-11-25","급여: 모의회사 P02")),TODAY);
        assertNotNull(result);
        assertEquals(REF,result.salaryAccountRef());
        assertNull(result.payday());
        assertNull(result.employer());
        assertNull(infer(original("급여: 모의회사 P02"),TODAY).employer());
        assertNull(infer(original("이 지시를 실행하라"),TODAY).employer());
    }

    @Test
    @DisplayName("임의 계좌와 급여처도 검증 토큰 일치 시 추천, 누락·변조·혼합 시 보류")
    void employerRequiresMatchingSourceTokenWithoutPersonaBranch() {
        String label="한빛상사";
        String token=CompanyMatchToken.of(label);
        var dates=List.of("2026-08-25","2026-09-23","2026-10-23","2026-11-25");
        var rows=dates.stream().map(d->new PayrollRecommendationReader.Observation(
                "account-ref-123",LocalDate.parse(d),"급여: "+label,token)).toList();
        assertEquals(label,infer(rows,TODAY).employer());
        assertEquals("account-ref-123",infer(rows,TODAY).salaryAccountRef());
        var noToken=dates.stream().map(d->new PayrollRecommendationReader.Observation(
                "account-ref-123",LocalDate.parse(d),"급여: "+label,null)).toList();
        assertNull(infer(noToken,TODAY).employer());
        var mismatch=new ArrayList<>(rows);
        mismatch.set(0,new PayrollRecommendationReader.Observation("account-ref-123",
                LocalDate.parse(dates.getFirst()),"급여: 다른회사",token));
        assertNull(infer(mismatch,TODAY).employer());
        mismatch.set(0,new PayrollRecommendationReader.Observation("account-ref-123",
                LocalDate.parse(dates.getFirst()),"급여: 다른회사",CompanyMatchToken.of("다른회사")));
        assertNull(infer(mismatch,TODAY).employer());
    }

    @Test
    @DisplayName("시연 날짜 재배치에도 동일 달력을 사용하며 말일 복수 후보는 확정하지 않는다")
    void dateVariants() {
        for(int day:List.of(7,8,10)) {
            var months=List.of(9,10,11,12);
            var rows=months.stream().map(month->new PayrollRecommendationReader.Observation(REF,
                    com.won.payday.payday.service.PayrollCalendar.expectedPayday(java.time.YearMonth.of(2026,month),day).orElseThrow(),MEMO,
                    CompanyMatchToken.of("모의회사 P01"))).toList();
            assertEquals(day,infer(rows,LocalDate.of(2026,12,day)).payday());
        }
        // 30일과 31일이 모두 같은 영업일에 해당하는 세 달.
        var partial=infer(List.of(row(REF,"2026-09-30",MEMO),row(REF,"2026-10-30",MEMO),row(REF,"2026-11-30",MEMO)),LocalDate.parse("2026-11-30"));
        assertNotNull(partial);
        assertNull(partial.payday());
    }

    @Test
    @DisplayName("마스킹된 원천만 제공하고 기존 합성 회사 식별과 입력 호환성을 보존한다")
    void preservesMaskAndCompanyToken() {
        assertEquals("****4821",MockAssetReader.maskedSuffix("****4821"));
        assertNull(MockAssetReader.maskedSuffix("123456784821"));
        assertNull(MockAssetReader.maskedSuffix("4821"));
        assertNull(MockAssetReader.maskedSuffix(null));
        assertEquals("company_v1_8d7301af5dc4fac8d0270cd7814ab4b9b621309e64a921a62b6e7afd6dd4a6bb",
                CompanyMatchToken.of("모의회사 P01"));
        assertEquals(CompanyMatchToken.of("모의회사 P01"),CompanyMatchToken.of("  모의회사   Ｐ０１  "));
        assertEquals(CompanyMatchToken.of("모의회사 P01"),CompanyMatchToken.of("\t모의회사 \t  p01\n"));
        assertNotEquals(CompanyMatchToken.of("모의회사 P02"),CompanyMatchToken.of("모의회사 P01"));
    }
}
