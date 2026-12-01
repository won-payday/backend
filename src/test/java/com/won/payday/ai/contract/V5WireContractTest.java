package com.won.payday.ai.contract;

import com.won.payday.global.exception.BusinessException;
import java.util.*;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;
import static org.junit.jupiter.api.Assertions.*;

class V5WireContractTest {
    private final V5JsonSchemaValidator schema = new V5JsonSchemaValidator();
    private final V5WireGuard guard = new V5WireGuard(schema);

    @Test @DisplayName("팀 원문 PLAN은 서버 발급 ID나 점수를 요구하지 않는다")
    void plan() {
        var response = schema.readObject("""
            {"type":"PLAN","payload":{"items":[{"category":"LIVING_RESERVE","amount_krw":1,
            "account_ref":"account-1","execution_day":null,"evidence_ids":["e1"]}],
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
            "scope":"local_preference","evidence_ids":["e1"]}}
            """);
        guard.validateResponse("prepare", q, null, Set.of("e1"));
        assertThrows(BusinessException.class, () -> guard.validateResponse("analyze",q,null,Set.of("e1")));
        var calc = schema.readObject("""
            {"type":"CALC","payload":{"operation":"CASHFLOW","inputs":{"scenario_id":null},"evidence_ids":["e1"]}}
            """);
        guard.validateResponse("analyze",calc,null,Set.of("e1"));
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
    void requestBoundary() throws Exception {
        var request = schema.readObject("""
            {"run_id":"shape-run","data_version":1,"request_id":"req","role":"common","stage":"analyze","payload":{}}
            """);
        request.put("payload",fixture("analyze-input.json"));
        guard.validateRequest("common.analyze",request,"shape-run",1);
        assertThrows(BusinessException.class, () -> guard.validateRequest("common.analyze",request,"shape-run",2));
        assertThrows(BusinessException.class, () -> guard.validateRequest("common.compare",request,"shape-run",1));
        request.put("stage","prepare");
        assertThrows(BusinessException.class, () -> guard.validateRequest("common.prepare",request,"shape-run",1));
        var meeting = schema.readObject("""
            {"run_id":"run","data_version":1,"request_id":"req","role":"pudding","stage":"open",
             "payload":{"speaker":"pudding","addressed_to":null,"turn_no":1,"referenced_speech":null,
               "public_cards":[],"public_evidence":[],"public_history":[],"private_answers":[]}}
            """);
        assertThrows(BusinessException.class, () -> guard.validateRequest("pudding.open",meeting,"run",1));
    }

    @Test @DisplayName("FACT_PACK, BLOCKED, COMPARE의 원문 필드를 검증한다")
    void remainingResponses() throws Exception {
        guard.validateResponse("analyze",fixture("wire-fact-pack-response.json"),null,Set.of());
        guard.validateResponse("prepare",schema.readObject("""
            {"type":"BLOCKED","payload":{"reason":"형식 예시","missing_refs":[]}}
            """),null,Set.of());
        guard.validateResponse("compare",schema.readObject("""
            {"changes":[],"benefits":[],"tradeoffs":[],"execution_issues":[],"evidence_ids":[]}
            """),null,Set.of());
    }
    @Test @DisplayName("계산 whitelist와 고객별 대상 및 비교 종료일 검증")
    void calcScope() {
        var calc = schema.readObject("""
            {"type":"CALC","payload":{"operation":"DEBT_EFFECT","inputs":{"target_ref":"loan1","amount_krw":100,"execution_day":1,"comparison_end_day":30},"evidence_ids":["e1"]}}
            """);
        var targets = Map.of("DEBT_EFFECT",Set.of("loan1"));
        guard.validateCalculation(calc,Set.of("e1"),targets,Set.of(),30,29,Set.of());
        assertThrows(BusinessException.class, () -> guard.validateCalculation(calc,Set.of("e1"),targets,Set.of(),31,29,Set.of()));
        assertThrows(BusinessException.class, () -> guard.validateCalculation(calc,Set.of("e1"),Map.of("DEBT_EFFECT",Set.of("loan2")),Set.of(),30,29,Set.of()));
        var p = obj(calc.get("payload")); p.put("operation","CANDIDATE_VALIDATION");
        assertThrows(BusinessException.class, () -> guard.validateResponse("prepare",calc,null,Set.of("e1")));
        p.put("operation","DEBT_EFFECT"); obj(p.get("inputs")).put("amount_krw",1.5);
        assertThrows(BusinessException.class, () -> guard.validateResponse("prepare",calc,null,Set.of("e1")));
    }

    @Test @DisplayName("새 배분 원금 전체와 유일한 서버 옵션만 매칭")
    void matchPlan() {
        var response = schema.readObject("""
            {"type":"PLAN","payload":{"items":[{"category":"LIVING_RESERVE","amount_krw":100,"account_ref":"a1","execution_day":null,"evidence_ids":["e1"]}],
             "premises":[],"benefit":"형식 예시","tradeoff":"형식 예시","evidence_ids":["e1"]}}
            """);
        var option = new V5WireGuard.VerifiedOption("option1","LIVING_RESERVE","a1",100,null,Set.of("e1"));
        assertEquals(List.of("option1"),guard.matchPlan(response,100,List.of(option),Set.of("e1")));
        assertThrows(BusinessException.class, () -> guard.matchPlan(response,101,List.of(option),Set.of("e1")));
        assertThrows(BusinessException.class, () -> guard.matchPlan(response,100,List.of(option,option),Set.of("e1")));
        assertThrows(BusinessException.class, () -> guard.matchPlan(response,100,List.of(),Set.of("e1")));
    }

    @Test @DisplayName("공통 사실의 중첩 타입과 서버 검산값 위조 거절")
    void factIntegrity() throws Exception {
        var response = fixture("wire-fact-pack-response.json");
        var expected = obj(fixture("wire-fact-pack-response.json").get("payload"));
        guard.validateFactPack(response,expected,Set.of());
        var payload = obj(response.get("payload"));
        obj(payload.get("facts")).put("allocation_budget_krw",100);
        assertThrows(BusinessException.class, () -> guard.validateFactPack(response,expected,Set.of()));
        payload.put("forecasts","not-array");
        assertThrows(BusinessException.class, () -> guard.validateResponse("analyze",response,null,Set.of()));
    }

    @Test @DisplayName("서버 수정 항목과 실행 불가 사유를 누락하지 않는다")
    void compareIntegrity() {
        var response = schema.readObject("""
            {"changes":[{"item_ref":"item1","explanation":"설명","evidence_ids":["e1"]}],
             "benefits":[],"tradeoffs":[],"execution_issues":[{"issue_ref":"issue1","explanation":"실행 불가","evidence_ids":["e1"]}],"evidence_ids":["e1"]}
            """);
        guard.validateCompare(response,Set.of("e1"),Set.of("item1"),Set.of("issue1"));
        assertThrows(BusinessException.class, () -> guard.validateCompare(response,Set.of("e1"),Set.of("item1"),Set.of("issue2")));
        assertThrows(BusinessException.class, () -> guard.validateCompare(response,Set.of(),Set.of("item1"),Set.of("issue1")));
    }

    @SuppressWarnings("unchecked")
    private Map<String,Object> obj(Object value) { return (Map<String,Object>) value; }
    private Map<String,Object> fixture(String name) throws Exception {
        try (var in = getClass().getResourceAsStream("/fixtures/ai/personas-v5/shape/" + name)) {
            assertNotNull(in,name);
            return schema.readObject(new String(in.readAllBytes(),StandardCharsets.UTF_8));
        }
    }
    @Test @DisplayName("질문 선택값을 서버 기록과 대조하며 0원과 모름을 구별")
    void answerValue() {
        var q = schema.readObject("""
            {"question_id":"q1","context":"예시","question":"선택",
            "choices":[{"label":"첫째","value":0,"effect":"0원"},{"label":"둘째","value":1,"effect":"1원"},{"label":"모름","value":null,"effect":"보류"}],
            "scope":"local_preference","evidence_ids":["e1"]}
            """);
        var answer = schema.readObject("""
            {"question_id":"q1","answer":null}
            """);
        guard.validateAnswerValue(q,answer);
        answer.put("answer",0);
        guard.validateAnswerValue(q,answer);
        answer.put("answer",2);
        assertThrows(BusinessException.class, () -> guard.validateAnswerValue(q,answer));
    }
}
