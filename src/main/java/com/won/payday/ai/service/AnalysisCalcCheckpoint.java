package com.won.payday.ai.service;

import static com.won.payday.ai.service.AnalysisCandidateVerifier.rows;
import static com.won.payday.ai.service.V5RequestAssembler.object;
import static com.won.payday.ai.service.V5RequestAssembler.require;

import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.ai.service.V5RequestAssembler.Request;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.member.service.SetupReceipts;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/** TTL 세션의 역할·단계별 검산 체크포인트. 모델 요청/응답 및 자유 입력 원문을 저장하지 않는다. */
record AnalysisCalcCheckpoint(String baseHash, List<Map<String,Object>> additional, Set<String> signatures,
                              int remainingCorrections, int steps, boolean blocked) {
    private static final V5JsonSchemaValidator SCHEMA=new V5JsonSchemaValidator();

    AnalysisCalcCheckpoint {
        additional=List.copyOf(additional);
        signatures=Set.copyOf(signatures);
        if (baseHash==null || !baseHash.matches("[a-f0-9]{64}") || steps<0
                || steps>AnalysisWorkflow.MAX_CALC_STEPS || additional.size()!=steps
                || remainingCorrections<0 || remainingCorrections>AnalysisWorkflow.CALC_CORRECTIONS
                || signatures.size()>steps || signatures.stream().anyMatch(v->!v.matches("[a-f0-9]{64}")))
            throw new IllegalStateException("계산 체크포인트 형식 오류");
    }

    static AnalysisCalcCheckpoint capture(Request initial,List<Map<String,Object>> results,Set<String> signatures,
                                           int corrections,int steps,boolean blocked) {
        var baseline=rows(initial.payload().get("calculation_results"));
        require(results.size()==baseline.size()+steps,"추가 계산 개수 불일치");
        var saved=new AnalysisCalcCheckpoint(fingerprint(initial),results.subList(baseline.size(),results.size()),
                signatures,corrections,steps,blocked);
        saved.merge(initial);
        return saved;
    }

    static List<Map<String,Object>> restore(Request initial,AnalysisCalcCheckpoint saved) {
        if(saved==null) return rows(initial.payload().get("calculation_results"));
        var results=saved.merge(initial);
        if(saved.blocked()) throw new BusinessException(ErrorCode.AI_CALL_FAILED,"이 계산 작업의 반복 또는 교정·계산 한도가 소진되었습니다.");
        return results;
    }

    private List<Map<String,Object>> merge(Request initial) {
        // 금융 원천·조건·역할 답변·기존 계산 내용 중 하나라도 달라지면 저장값을 사용하지 않는다.
        if(!baseHash.equals(fingerprint(initial))) throw new BusinessException(ErrorCode.STALE_VERSION);
        var current=new ArrayList<>(rows(initial.payload().get("calculation_results")));
        var requests=new HashSet<Object>();
        var ids=new HashSet<Object>();
        current.forEach(c->{
            require(requests.add(c.get("request_id")) && ids.add(c.get("calculation_id")),"기초 계산 ID 중복");
        });
        var context=object(initial.payload().get("context"));
        for(var calculation:additional) {
            V5Continuation.validateServerSchema(SCHEMA,"internal/calculation-result",calculation);
            V5RequestAssembler.verifyEvidence(calculation,initial.evidenceIds());
            require(Objects.equals(canonical(context,Map.of()),canonical(calculation.get("context"),Map.of())),
                    "저장 계산 문맥 불일치");
            require(requests.add(calculation.get("request_id")) && ids.add(calculation.get("calculation_id")),
                    "저장 계산 ID 중복");
            current.add(calculation);
        }
        return List.copyOf(current);
    }

    /**
     * 같은 조회/버전의 선계산 과정에서도 계산 ID는 다시 발급된다.
     * ID 연결 관계만 순서별 가명으로 치환하고 실제 원천 ID·근거·금액·날짜·조건·답변·배열 순서는 비교한다.
     * 모호한 원천/순서 변경은 안전하게 거절한다. 원본 payload 대신 SHA-256만 저장한다.
     */
    static String fingerprint(Request initial) {
        var aliases=new LinkedHashMap<String,String>();
        for(var result:rows(initial.payload().get("calculation_results"))) {
            for(String key:List.of("calculation_id","request_id")) {
                Object raw=result.get(key);
                if(!(raw instanceof String id) || id.isBlank())
                    throw new IllegalStateException("기초 계산 ID 누락");
                aliases.computeIfAbsent(id,k->"checkpoint-id-"+aliases.size());
            }
        }
        return SetupReceipts.hash(List.of("calc-checkpoint-v1",initial.key(),initial.runId(),initial.dataVersion(),
                initial.evidenceIds().stream().sorted().toList(),canonical(initial.payload(),aliases)));
    }

    private static Object canonical(Object value,Map<String,String> aliases) {
        if(value instanceof Map<?,?> map) {
            var result=new TreeMap<String,Object>();
            map.forEach((k,v)->result.put((String)k,canonical(v,aliases)));
            return result;
        }
        if(value instanceof List<?> list) return list.stream().map(v->canonical(v,aliases)).toList();
        if(value instanceof Number number) return new BigDecimal(number.toString()).stripTrailingZeros();
        if(value instanceof String text) return aliases.getOrDefault(text,text);
        return value;
    }

    @Override public String toString() { return "AnalysisCalcCheckpoint[redacted]"; }
}
