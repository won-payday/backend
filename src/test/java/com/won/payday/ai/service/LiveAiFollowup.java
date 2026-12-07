package com.won.payday.ai.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 테스트 선택만 담당. 실제 후보/금융 검산·모델 호출은 운영 서비스에 맡긴다. */
final class LiveAiFollowup {
    private LiveAiFollowup() {}

    record EditCase(Map<?,?> card,Map<?,?> cash,Map<?,?> deposit,long delta) {
        List<Map<String,Object>> edits() {
            return List.of(edit(cash,amount(cash)+delta),edit(deposit,amount(deposit)-delta));
        }
    }

    static List<Map<?,?>> rows(Object value) {
        var result=new ArrayList<Map<?,?>>();
        for (Object row:(List<?>)value) result.add((Map<?,?>)row);
        return List.copyOf(result);
    }

    static Optional<EditCase> choose(List<Map<?,?>> cards,String day) {
        for (var card:cards) {
            if (!"VALID".equals(card.get("validationStatus"))) continue;
            var lines=rows(card.get("lines"));
            var cash=lines.stream().filter(x->"EXTRA_CASH_RESERVE".equals(x.get("purpose"))
                    &&x.get("executionDate")==null&&amount(x)>0).findFirst().orElse(null);
            var deposit=lines.stream().filter(x->isDirectDeposit(x,day)&&amount(x)>1).findFirst().orElse(null);
            // 현행 증권 입금 범위는 1원 단위, 기존 배정 이하 감소만 허용. 신규 줄은 만들지 않는다.
            if (cash!=null&&deposit!=null)
                return Optional.of(new EditCase(card,cash,deposit,Math.min(100_000L,amount(deposit)-1)));
        }
        return Optional.empty();
    }

    /** 수정 가능한 조합이 없더라도 실제 원안 중 당일 증권 입금이 있는 안을 우선 검증한다. */
    static Optional<Map<?,?>> chooseOriginal(List<Map<?,?>> cards,String day) {
        var valid=cards.stream().filter(x->"VALID".equals(x.get("validationStatus"))).toList();
        return valid.stream().filter(x->directDeposit(rows(x.get("lines")),day).isPresent()).findFirst()
                .or(()->valid.stream().findFirst());
    }

    static Optional<Map<?,?>> directDeposit(List<Map<?,?>> lines,String day) {
        return lines.stream().filter(x->isDirectDeposit(x,day)).findFirst();
    }

    private static boolean isDirectDeposit(Map<?,?> row,String day) {
        return "SECURITIES_DEPOSIT".equals(row.get("purpose"))&&"NOW".equals(row.get("timing"))
                &&day.equals(row.get("executionDate"))&&row.get("quoteRef")==null&&amount(row)>0;
    }

    static boolean acceptedOpinion(Map<?,?> sources,int attempts) {
        return attempts>=2&&"MODEL_SELECTED".equals(sources.get("challenge_source"))
                &&"MODEL_SELECTED".equals(sources.get("reply_source"));
    }

    static boolean hasCompareFallback(Map<?,?> impact) {
        return ((List<?>)impact.get("tradeoffs")).contains("AI 비교 설명을 생성하지 못해 서버 검산 결과를 표시합니다.");
    }

    private static long amount(Map<?,?> row) { return ((Number)row.get("amountKrw")).longValue(); }

    private static Map<String,Object> edit(Map<?,?> line,long amount) {
        var result=new LinkedHashMap<String,Object>();
        result.put("lineId",line.get("lineId"));
        result.put("amountKrw",amount);
        result.put("executionDate",line.get("executionDate"));
        return result;
    }
}
