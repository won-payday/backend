package com.won.payday.ai.contract;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.math.BigDecimal;
import java.util.*;

/**
 * 공통 자료의 서버 권위 필드만 비교한다. 자유 설명은 사실/계산 근거가 아니다.
 * 입력은 반드시 wire-fact-pack 스키마로 검증한 뒤 사용한다.
 */
final class V5FactPackComparison {
    private static final Set<String> EXPLANATIONS = Set.of(
            "/forecasts/*/description", "/global_constraints/*/description",
            "/options/*/conditions", "/unknowns/*/reason");
    private static final Map<String,List<String>> ARRAY_KEYS = Map.ofEntries(
            Map.entry("/forecasts",List.of("scenario_id")),
            Map.entry("/forecasts/*/daily_balances",List.of("account_ref","day")),
            Map.entry("/global_constraints",List.of("constraint_id")),
            Map.entry("/obligations",List.of("obligation_ref")),
            Map.entry("/existing_funds",List.of("earmark_ref")),
            Map.entry("/options",List.of("option_id")),
            Map.entry("/options/*/existing_funding",List.of("earmark_ref")),
            Map.entry("/facts/current_asset_score/distribution",List.of("score")),
            Map.entry("/unknowns",List.of("ref")));

    private V5FactPackComparison() {}

    static void requireSameFacts(Map<String,Object> authoritative,Map<String,Object> model) {
        if (!Objects.equals(normalize(authoritative,""),normalize(model,""))) reject("서버 검증 사실 불일치");
    }

    private static Object normalize(Object value,String path) {
        if (value instanceof Number n) return new BigDecimal(n.toString()).stripTrailingZeros();
        if (value instanceof Map<?,?> map) {
            Map<Object,Object> fields = new HashMap<>();
            map.forEach((key,child) -> {
                String next = path + "/" + key;
                if (!EXPLANATIONS.contains(next)) fields.put(key,normalize(child,next));
            });
            return fields;
        }
        if (value instanceof List<?> list) {
            List<String> keys = ARRAY_KEYS.get(path);
            if (keys != null) {
                Map<List<Object>,Object> indexed = new HashMap<>();
                for (Object raw : list) {
                    if (!(raw instanceof Map<?,?>)) reject("공통 자료 행 형식 오류");
                    Map<?,?> row = (Map<?,?>) raw;
                    List<Object> identity = new ArrayList<>();
                    for (String key : keys) {
                        Object part = row.get(key);
                        if (part == null) reject("공통 자료 식별자 누락");
                        identity.add(normalize(part,path + "/*/" + key));
                    }
                    List<Object> index = List.copyOf(identity);
                    if (indexed.containsKey(index)) reject("공통 자료 식별자 중복");
                    indexed.put(index,normalize(raw,path + "/*"));
                }
                return indexed;
            }
            // 근거·계산 참조와 고유 ID가 없는 effects는 순서 없는 다중집합.
            // 횟수를 보존하므로 단순 Set 비교로 중복/누락을 숨길 수 없다.
            Map<Object,Integer> counts = new HashMap<>();
            for (Object raw : list) counts.merge(normalize(raw,path + "/*"),1,Integer::sum);
            return counts;
        }
        return value;
    }
    private static void reject(String message) {
        throw new BusinessException(ErrorCode.INVALID_INPUT,message);
    }
}
