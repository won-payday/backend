package com.won.payday.ai.contract;

import com.won.payday.global.exception.BusinessException;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;
import static org.junit.jupiter.api.Assertions.*;

class V5WireContractTest {
    private final V5JsonSchemaValidator schema = new V5JsonSchemaValidator();
    private final V5WireGuard guard = new V5WireGuard(schema);

    @Test @DisplayName("팀 원문 PLAN은 서버 발급 ID나 점수를 요구하지 않는다")
    void plan() {
        var response = schema.readObject("""
            {"type":"PLAN","payload":{"items":[{"category":"LIVING","amount_krw":1,
            "account_ref":"account-1","execution_day":0,"evidence_ids":["e1"]}],
            "premises":[],"benefit":"형식 예시","tradeoff":"형식 예시","evidence_ids":["e1"]}}
            """);
        guard.validateResponse("prepare", response, null, Set.of("e1"));
        @SuppressWarnings("unchecked") var payload = (Map<String,Object>) response.get("payload");
        payload.put("plan_id","model-id");
        assertThrows(BusinessException.class, () -> guard.validateResponse("prepare",response,null,Set.of("e1")));
    }

    @Test @DisplayName("팀 원문의 질문 선택지와 계산 요청을 허용한다")
    void questionAndCalculation() {
        var q = schema.readObject("""
            {"type":"QUESTION","payload":{"question_id":"q1","context":"형식 예시","question":"선택해 주세요",
            "choices":[{"label":"첫째","value":0,"effect":"0원"},{"label":"둘째","value":1,"effect":"1원"}],
            "scope":"local_preference","evidence_ids":[]}}
            """);
        guard.validateResponse("prepare", q, null, Set.of());
        assertThrows(BusinessException.class, () -> guard.validateResponse("analyze",q,null,Set.of()));
        var calc = schema.readObject("""
            {"type":"CALC","payload":{"operation":"shape-example","inputs":{},"evidence_ids":[]}}
            """);
        guard.validateResponse("analyze",calc,null,Set.of());
    }

    @Test @DisplayName("태클·즉답 60~120자와 3~4줄, 실제 발언 ID를 검증한다")
    void speech() {
        String text = "가".repeat(20) + "\n" + "나".repeat(20) + "\n" + "다".repeat(20);
        var response = new java.util.LinkedHashMap<String,Object>(Map.of(
                "text",text,"responds_to","speech-4","evidence_ids",java.util.List.of("e1")));
        guard.validateResponse("reply",response,"speech-4",Set.of("e1"));
        assertThrows(BusinessException.class, () -> guard.validateResponse("reply",response,"speech-8",Set.of("e1")));
        response.put("text","가".repeat(62));
        assertThrows(BusinessException.class, () -> guard.validateResponse("reply",response,"speech-4",Set.of("e1")));
    }

    @Test @DisplayName("요청 봉투의 등록 키와 세션 버전, 공개 회의 필드 검증")
    void requestBoundary() {
        var request = schema.readObject("""
            {"run_id":"run","data_version":1,"request_id":"req","role":"common","stage":"analyze","payload":{}}
            """);
        guard.validateRequest("common.analyze",request,"run",1);
        assertThrows(BusinessException.class, () -> guard.validateRequest("common.analyze",request,"run",2));
        assertThrows(BusinessException.class, () -> guard.validateRequest("common.compare",request,"run",1));
        request.put("stage","prepare");
        assertThrows(BusinessException.class, () -> guard.validateRequest("common.prepare",request,"run",1));
        var meeting = schema.readObject("""
            {"run_id":"run","data_version":1,"request_id":"req","role":"pudding","stage":"open",
             "payload":{"speaker":"pudding","addressed_to":null,"turn_no":1,"referenced_speech":null,
               "public_cards":[],"public_evidence":[],"public_history":[],"private_answers":[]}}
            """);
        assertThrows(BusinessException.class, () -> guard.validateRequest("pudding.open",meeting,"run",1));
    }

    @Test @DisplayName("FACT_PACK, BLOCKED, COMPARE의 원문 필드를 검증한다")
    void remainingResponses() {
        guard.validateResponse("analyze",schema.readObject("""
            {"type":"FACT_PACK","payload":{"as_of":"shape","facts":[],"forecasts":[],"global_constraints":[],
            "obligations":[],"existing_funds":[],"discretionary_krw":0,"options":[],"unknowns":[],"evidence_ids":[]}}
            """),null,Set.of());
        guard.validateResponse("prepare",schema.readObject("""
            {"type":"BLOCKED","payload":{"reason":"형식 예시","missing_refs":[]}}
            """),null,Set.of());
        guard.validateResponse("compare",schema.readObject("""
            {"changes":[],"benefits":[],"tradeoffs":[],"execution_issues":[],"evidence_ids":[]}
            """),null,Set.of());
    }
}
