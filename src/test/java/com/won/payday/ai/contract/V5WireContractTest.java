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

    @Test @DisplayName("개인 선호와 금액 질문은 두 선택지, 모름은 별도 null 답변")
    void latestQuestionBoundary() {
        var q = schema.readObject("""
            {"type":"QUESTION","payload":{"question_id":"q1","context":"형식 예시","question":"선택",
            "choices":[{"label":"첫째","value":0,"effect":"0원"},{"label":"둘째","value":1,"effect":"1원"}],
            "scope":"local_preference","evidence_ids":["e1"]}}
            """);
        guard.validateResponse("prepare",q,null,Set.of("e1"));
        var payload = obj(q.get("payload"));
        var choices = new ArrayList<Object>((List<?>)payload.get("choices"));
        choices.add(Map.of("label","셋째","value",2,"effect","2원"));
        payload.put("choices",choices);
        assertThrows(BusinessException.class, () -> guard.validateResponse("prepare",q,null,Set.of("e1")));
        payload.put("scope","fact");
        assertThrows(BusinessException.class, () -> guard.validateResponse("analyze",q,null,Set.of("e1")));
        choices.remove(2);
        var unknown = new LinkedHashMap<String,Object>();
        unknown.put("label","모름"); unknown.put("value",null); unknown.put("effect","보류");
        choices.add(unknown);
        assertThrows(BusinessException.class, () -> guard.validateResponse("analyze",q,null,Set.of("e1")));
    }

    @Test @DisplayName("계약 만기일은 유지하고 만기 지급 정보는 AI 요청에서 차단")
    void maturityPayoutBoundary() throws Exception {
        var request = schema.readObject("""
            {"run_id":"shape-run","data_version":1,"request_id":"req","role":"common","stage":"analyze","payload":{}}
            """);
        var input = fixture("analyze-input.json");
        input.put("server_fact_pack",null);
        request.put("payload",input);
        var contract = obj(((List<?>)obj(input.get("saving_investment")).get("contracts")).get(0));
        contract.put("maturity_day",30);
        guard.validateRequest("common.analyze",request,"shape-run",1);
        for (var entry : Map.of("maturity_payout_krw",10000,"maturity_available_day",31,
                "maturity_status","CONFIRMED").entrySet()) {
            assertFalse(contract.containsKey(entry.getKey()));
            contract.put(entry.getKey(),entry.getValue());
            assertThrows(BusinessException.class, () -> guard.validateRequest("common.analyze",request,"shape-run",1));
            contract.remove(entry.getKey());
        }
        guard.validateRequest("common.analyze",request,"shape-run",1);
    }

    @Test @DisplayName("반박·재반박 최대 120자 및 실제 발언 ID를 검증한다")
    void speech() {
        String text = "가".repeat(20) + "\n" + "나".repeat(20) + "\n" + "다".repeat(20);
        var response = new java.util.LinkedHashMap<String,Object>(Map.of(
                "text",text,"responds_to","speech-4","evidence_ids",java.util.List.of("e1")));
        guard.validateResponse("reply",response,"speech-4",Set.of("e1"));
        assertThrows(BusinessException.class, () -> guard.validateResponse("reply",response,"speech-8",Set.of("e1")));
        response.put("text","가".repeat(120));
        guard.validateResponse("reply",response,"speech-4",Set.of("e1"));
        response.put("text","가".repeat(121));
        assertThrows(BusinessException.class, () -> guard.validateResponse("reply",response,"speech-4",Set.of("e1")));
        response.put("text","짧은 의견");
        guard.validateResponse("reply",response,"speech-4",Set.of("e1"));
        response.put("responds_to",4);
        assertThrows(BusinessException.class, () -> guard.validateResponse("reply",response,"speech-4",Set.of("e1")));
    }

    @Test @DisplayName("요청 봉투의 등록 키와 세션 버전, 공개 회의 필드 검증")
    void requestBoundary() throws Exception {
        var request = schema.readObject("""
            {"run_id":"shape-run","data_version":1,"request_id":"req","role":"common","stage":"analyze","payload":{}}
            """);
        var input = fixture("analyze-input.json");
        input.put("server_fact_pack",null);
        request.put("payload",input);
        guard.validateRequest("common.analyze",request,"shape-run",1);
        assertThrows(BusinessException.class, () -> guard.validateRequest("common.analyze",request,"shape-run",2));
        assertThrows(BusinessException.class, () -> guard.validateRequest("common.compare",request,"shape-run",1));
        request.put("stage","prepare");
        assertThrows(BusinessException.class, () -> guard.validateRequest("common.prepare",request,"shape-run",1));
        var meeting = schema.readObject("""
            {"run_id":"run","data_version":1,"request_id":"req","role":"pudding","stage":"open",
             "payload":{"speaker":"pudding","addressed_to":null,"turn_no":1,"referenced_speech":null,
               "public_cards":[],"public_evidence":[],"public_history":[]}}
            """);
        var meetingPayload = obj(meeting.get("payload"));
        meetingPayload.put("public_cards",validPublicCards());
        guard.validateRequest("pudding.open",meeting,"run",1);
        meetingPayload.put("private_answers",List.of());
        assertThrows(BusinessException.class, () -> guard.validateRequest("pudding.open",meeting,"run",1));
        meetingPayload.remove("private_answers");
        guard.validateRequest("pudding.open",meeting,"run",1);
    }

    @Test @DisplayName("FACT_PACK, BLOCKED, COMPARE의 원문 필드를 검증한다")
    void remainingResponses() throws Exception {
        guard.validateResponse("analyze",fixture("wire-fact-pack-response.json"),null,Set.of("e1"));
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
        guard.validateCalculation("prepare",calc,Set.of("e1"),targets,Set.of(),30,29,Set.of());
        guard.validateCalculation("analyze",calc,Set.of("e1"),targets,Set.of(),30,29,Set.of());
        assertThrows(BusinessException.class, () -> guard.validateCalculation("compare",calc,Set.of("e1"),targets,Set.of(),30,29,Set.of()));
        assertThrows(BusinessException.class, () -> guard.validateCalculation("prepare",calc,Set.of("e1"),targets,Set.of(),31,29,Set.of()));
        assertThrows(BusinessException.class, () -> guard.validateCalculation("prepare",calc,Set.of("e1"),Map.of("DEBT_EFFECT",Set.of("loan2")),Set.of(),30,29,Set.of()));
        var p = obj(calc.get("payload")); p.put("operation","CANDIDATE_VALIDATION");
        assertThrows(BusinessException.class, () -> guard.validateResponse("prepare",calc,null,Set.of("e1")));
        p.put("operation","DEBT_EFFECT"); obj(p.get("inputs")).put("amount_krw",1.5);
        assertThrows(BusinessException.class, () -> guard.validateResponse("prepare",calc,null,Set.of("e1")));
    }

    @Test @DisplayName("캐릭터가 범위 안의 금액을 결정하고 고정 의무·원금·증분·상호배타를 검사한다")
    void matchPlan() {
        var response = schema.readObject("""
            {"type":"PLAN","payload":{"items":[{"category":"EXTRA_CASH_RESERVE","amount_krw":101,"account_ref":"a1","execution_day":null,"evidence_ids":["e1"]}],
             "premises":[],"benefit":"형식 예시","tradeoff":"형식 예시","evidence_ids":["e1"]}}
            """);
        var option = new V5WireGuard.AllowedOptionRange("option1",null,"EXTRA_CASH_RESERVE","a1",null,null,
                1,500,5,null,Set.of("e1"));
        var matched = guard.matchPlan(response,101,List.of(option),Set.of("e1"));
        assertEquals(101L,matched.get(0).amountKrw());
        assertEquals("option1",matched.get(0).optionId());
        assertThrows(BusinessException.class, () -> guard.matchPlan(response,102,List.of(option),Set.of("e1")));
        assertThrows(BusinessException.class, () -> guard.matchPlan(response,101,List.of(),Set.of("e1")));
        var ambiguous = new V5WireGuard.AllowedOptionRange("option2",null,"EXTRA_CASH_RESERVE","a1",null,null,
                1,500,5,null,Set.of("e1"));
        assertEquals(V5WireGuard.PlanRejected.Reason.AMBIGUOUS,
                assertThrows(V5WireGuard.PlanRejected.class,
                        () -> guard.matchPlan(response,101,List.of(option,ambiguous),Set.of("e1"))).reason());
        var item = obj(((List<?>)obj(response.get("payload")).get("items")).get(0));
        item.put("amount_krw",102);
        assertEquals(V5WireGuard.PlanRejected.Reason.AMOUNT_OR_STEP,
                assertThrows(V5WireGuard.PlanRejected.class,
                        () -> guard.matchPlan(response,102,List.of(option),Set.of("e1"))).reason());
        item.put("amount_krw",501);
        assertThrows(BusinessException.class, () -> guard.matchPlan(response,501,List.of(option),Set.of("e1")));
        item.put("amount_krw",0);
        assertThrows(BusinessException.class, () -> guard.matchPlan(response,1,List.of(option),Set.of("e1")));
        assertThrows(BusinessException.class, () -> new V5WireGuard.AllowedOptionRange(
                "fixed",null,"REQUIRED_PAYMENT","a1",null,"loan1",1,500,1,1L,Set.of("e1")));
        item.put("amount_krw",101);
        item.put("account_ref","a2");
        assertEquals(V5WireGuard.PlanRejected.Reason.ACCOUNT,
                assertThrows(V5WireGuard.PlanRejected.class,
                        () -> guard.matchPlan(response,101,List.of(option),Set.of("e1"))).reason());
        item.put("account_ref","a1");
        item.put("evidence_ids",List.of("e2"));
        assertEquals(V5WireGuard.PlanRejected.Reason.EVIDENCE,
                assertThrows(V5WireGuard.PlanRejected.class,
                        () -> guard.matchPlan(response,101,List.of(option),Set.of("e1","e2"))).reason());
        item.put("evidence_ids",List.of("e1"));
        assertFalse(assertThrows(BusinessException.class,
                () -> guard.matchPlan(response,101,List.of(),Set.of("e1"))) instanceof V5WireGuard.PlanRejected);
        // 두 계좌의 선택지가 같은 alternative_group이면 둘 다 쓰지 못한다.
        item.put("amount_krw",101);
        var second = new LinkedHashMap<String,Object>(item); second.put("account_ref","a2");
        obj(response.get("payload")).put("items",List.of(item,second));
        var firstRange = new V5WireGuard.AllowedOptionRange("o1","g","EXTRA_CASH_RESERVE","a1",null,null,1,500,1,null,Set.of("e1"));
        var secondRange = new V5WireGuard.AllowedOptionRange("o2","g","EXTRA_CASH_RESERVE","a2",null,null,1,500,1,null,Set.of("e1"));
        assertThrows(BusinessException.class, () -> guard.matchPlan(response,202,List.of(firstRange,secondRange),Set.of("e1")));
    }

    @Test @DisplayName("범위 검사 통과와 실제 선택 금액의 서버 재검산은 별개")
    void recalculatedPlan() throws Exception {
        var candidate = fixture("candidate.json");
        candidate.put("total_new_allocation_krw",101);
        var item = obj(((List<?>)candidate.get("items")).get(0));
        item.put("option_id","option1"); item.put("purpose","EXTRA_CASH_RESERVE"); item.put("account_ref","a1");
        item.put("new_allocation_krw",101); item.put("calculation_refs",List.of("calc1"));
        var result = new LinkedHashMap<String,Object>(Map.of("candidate",candidate,"validation_status","VALID",
                "validation_id","validation1","blockers",List.of(),"calculation_refs",List.of("calc1")));
        var match = new V5WireGuard.PlanMatch("option1","EXTRA_CASH_RESERVE","a1",null,null,101,null);
        guard.validateRecalculatedPlan(List.of(match),result,"shape-run",1,"pudding");
        result.put("validation_status","CONDITIONAL");
        assertThrows(BusinessException.class, () -> guard.validateRecalculatedPlan(List.of(match),result,"shape-run",1,"pudding"));
        result.put("validation_status","VALID");
        item.put("new_allocation_krw",100);
        assertThrows(BusinessException.class, () -> guard.validateRecalculatedPlan(List.of(match),result,"shape-run",1,"pudding"));
    }

    @Test @DisplayName("공통 자료 설명·배열 순서 차이는 허용하고 서버 구조화 사실 및 ID는 보존")
    void factIntegrity() throws Exception {
        var response = fixture("wire-fact-pack-response.json");
        var expected = obj(fixture("wire-fact-pack-response.json").get("payload"));
        var payload = obj(response.get("payload"));
        var forecasts = objects(payload.get("forecasts"));
        Collections.reverse(forecasts);
        forecasts.get(0).put("description","다른 한국어 설명");
        objects(payload.get("global_constraints")).get(0).put("description","다른 제약 설명");
        objects(payload.get("options")).get(0).put("conditions",List.of("모델이 작성한 다른 설명"));
        objects(payload.get("unknowns")).get(0).put("reason","다른 미확인 설명");
        var trusted = guard.validateFactPack(response,expected,Set.of("e1"));
        assertEquals(expected,trusted);
        assertNotSame(expected,trusted);
        assertNotEquals(payload,trusted);
        obj(payload.get("facts")).put("allocation_budget_krw",100);
        assertThrows(BusinessException.class, () -> guard.validateFactPack(response,expected,Set.of("e1")));
        payload.put("facts",obj(fixture("wire-fact-pack-response.json").get("payload")).get("facts"));
        obj(objects(payload.get("options")).get(0).get("amount_range")).put("max_krw",501);
        assertThrows(BusinessException.class, () -> guard.validateFactPack(response,expected,Set.of("e1")));
        payload.put("options",obj(fixture("wire-fact-pack-response.json").get("payload")).get("options"));
        forecasts.get(0).put("scenario_id",forecasts.get(1).get("scenario_id"));
        assertThrows(BusinessException.class, () -> guard.validateFactPack(response,expected,Set.of("e1")));
        payload.put("forecasts","not-array");
        assertThrows(BusinessException.class, () -> guard.validateResponse("analyze",response,null,Set.of("e1")));
    }

    @Test @DisplayName("공통 완료 확인은 현재 요청과 검증된 서버 사실에만 결합하며 다른 단계와 임의 필드를 거절")
    void factPackAckRequiresCurrentRequestAndAuthoritativeFacts() throws Exception {
        var facts = obj(fixture("wire-fact-pack-response.json").get("payload"));
        var ack = Map.<String,Object>of("type","FACT_PACK_ACK","payload",Map.of("request_id","req-current"));
        var accepted = guard.validateFactPackAck(ack,"req-current",facts,Set.of("e1"));
        assertEquals(facts,accepted);
        assertNotSame(facts,accepted);
        assertThrows(BusinessException.class,()->guard.validateFactPackAck(ack,"req-stale",facts,Set.of("e1")));
        assertThrows(BusinessException.class,()->guard.validateFactPackAck(ack,"req-current",null,Set.of("e1")));
        assertThrows(BusinessException.class,()->guard.validateFactPackAck(ack,"req-current",facts,Set.of()));
        assertThrows(BusinessException.class,()->guard.validateResponse("prepare",ack,null,Set.of("e1")));
        var extra = Map.<String,Object>of("type","FACT_PACK_ACK","payload",
                Map.of("request_id","req-current","allocation_budget_krw",1));
        assertThrows(BusinessException.class,()->guard.validateFactPackAck(extra,"req-current",facts,Set.of("e1")));
        var forecasts = objects(facts.get("forecasts"));
        forecasts.get(0).put("scenario_id",forecasts.get(1).get("scenario_id"));
        assertThrows(BusinessException.class,()->guard.validateFactPackAck(ack,"req-current",facts,Set.of("e1")));
    }

    @Test @DisplayName("절사·중도해지·위험등급·주문 상태 입력과 분류표 버전")
    void inputPolicies() throws Exception {
        var input = fixture("analyze-input.json"); input.put("server_fact_pack",null);
        var request = new LinkedHashMap<String,Object>(Map.of("run_id","shape-run","data_version",1,"request_id","req",
                "role","common","stage","analyze","payload",input));
        guard.validateRequest("common.analyze",request,"shape-run",1);
        var saving = obj(input.get("saving_investment"));
        var contract = objects(saving.get("contracts")).get(0);
        var interest = obj(contract.get("interest_calculation"));
        assertEquals("FLOOR_KRW_AFTER_SUM",interest.get("rounding_rule"));
        interest.put("rounding_rule","UNKNOWN_RULE");
        assertThrows(BusinessException.class, () -> guard.validateRequest("common.analyze",request,"shape-run",1));
        interest.put("rounding_rule","FLOOR_KRW_AFTER_SUM");
        var holding = objects(saving.get("holdings")).get(0);
        holding.put("classification_policy_version","wrong-policy");
        assertThrows(BusinessException.class, () -> guard.validateRequest("common.analyze",request,"shape-run",1));
        holding.put("classification_policy_version","shape-test");
        saving.remove("securities_orders");
        assertThrows(BusinessException.class, () -> guard.validateRequest("common.analyze",request,"shape-run",1));
    }

    @Test @DisplayName("반박은 요청된 안 첫 발표, 재반박은 같은 조합의 반박만 참조")
    void meetingReference() {
        var request = schema.readObject("""
            {"run_id":"shape-run","data_version":1,"request_id":"req","role":"wibee","stage":"challenge",
             "payload":{"speaker":"wibee","addressed_to":"dooji","turn_no":4,
             "referenced_speech":null,"public_cards":[],"public_evidence":[],"public_history":[]}}
            """);
        var payload = obj(request.get("payload"));
        var roles = List.of("pudding","wibee","dooji");
        List<Map<String,Object>> cards = new ArrayList<>(), history = new ArrayList<>();
        for (int i=0;i<3;i++) {
            String role = roles.get(i);
            var card = schema.readObject("""
                {"plan_ref":"plan","version":1,"role":"pudding","total_new_allocation_krw":1,
                 "items":[{"label":"형식","amount_krw":1,"execution_day":null}],
                 "advantages":[],"downsides":[],"conditions":[],"public_evidence_ids":[]}
                """);
            card.put("plan_ref",role); card.put("role",role); cards.add(card);
            var speech = schema.readObject("""
                {"speech_id":"speech","turn_no":1,"speaker":"pudding","stage":"open",
                 "text":"첫 소개","responds_to":null,"evidence_ids":[]}
                """);
            speech.put("speech_id","speech-"+(i+1)); speech.put("turn_no",i+1); speech.put("speaker",role); history.add(speech);
        }
        payload.put("public_cards",cards); payload.put("public_history",history); payload.put("referenced_speech",history.get(2));
        guard.validateRequest("wibee.challenge",request,"shape-run",1);
        payload.put("referenced_speech",history.get(0));
        assertThrows(BusinessException.class, () -> guard.validateRequest("wibee.challenge",request,"shape-run",1));
        payload.put("referenced_speech",history.get(2)); payload.put("addressed_to","pudding");
        assertThrows(BusinessException.class, () -> guard.validateRequest("wibee.challenge",request,"shape-run",1));
        payload.put("addressed_to","dooji");
        var speech = new LinkedHashMap<String,Object>(Map.of("speech_id","speech-4","turn_no",4,"speaker","wibee",
                "stage","challenge","text","가".repeat(20)+"\n"+"나".repeat(20)+"\n"+"다".repeat(20),"responds_to","speech-3","evidence_ids",List.of()));
        history.add(speech); request.put("role","dooji"); request.put("stage","reply"); payload.put("speaker","dooji");
        payload.put("turn_no",5); payload.put("addressed_to","wibee"); payload.put("referenced_speech",speech);
        guard.validateRequest("dooji.reply",request,"shape-run",1);
        speech.put("responds_to","speech-1");
        assertThrows(BusinessException.class, () -> guard.validateRequest("dooji.reply",request,"shape-run",1));
        speech.put("responds_to","speech-3");
        // 이전 쌍의 재반박이 실패했더라도 다른 요청 조합을 생성할 수 있다.
        request.put("role","pudding"); request.put("stage","challenge");
        payload.put("speaker","pudding"); payload.put("addressed_to","wibee");
        payload.put("referenced_speech",history.get(1));
        guard.validateRequest("pudding.challenge",request,"shape-run",1);
        request.put("role","wibee"); payload.put("speaker","wibee");
        payload.put("addressed_to","dooji"); payload.put("referenced_speech",history.get(2));
        assertThrows(BusinessException.class, () -> guard.validateRequest("wibee.challenge",request,"shape-run",1));
    }

    @SuppressWarnings("unchecked")
    private List<Map<String,Object>> objects(Object value) { return (List<Map<String,Object>>)value; }

    @Test @DisplayName("서버 수정 항목과 실행 불가 사유를 누락하지 않는다")
    void compareIntegrity() {
        var response = schema.readObject("""
            {"changes":[{"item_ref":"item1","explanation":"설명","evidence_ids":["e1"]}],
             "benefits":[],"tradeoffs":[],"execution_issues":[{"issue_ref":"issue1","explanation":"실행 불가","evidence_ids":["e1"]}],"evidence_ids":["e1"]}
            """);
        guard.validateCompare(response,Set.of("e1"),Set.of("item1"),Set.of("issue1"));
        assertThrows(BusinessException.class, () -> guard.validateCompare(response,Set.of("e1"),Set.of("item1"),Set.of("issue2")));
        var nestedChange = objects(response.get("changes")).get(0);
        nestedChange.put("evidence_ids",List.of("e2"));
        // 루트 e1과 다른 항목은 정상; 중첩 근거 하나만 허용 목록을 벗어난다.
        assertThrows(BusinessException.class, () -> guard.validateCompare(response,Set.of("e1"),Set.of("item1"),Set.of("issue1")));
        nestedChange.put("evidence_ids",List.of("e1"));
        guard.validateCompare(response,Set.of("e1"),Set.of("item1"),Set.of("issue1"));
    }

    private List<Map<String,Object>> validPublicCards() {
        List<Map<String,Object>> cards = new ArrayList<>();
        for (String role : List.of("pudding","wibee","dooji")) {
            var card = schema.readObject("""
                {"plan_ref":"plan","version":1,"role":"pudding","total_new_allocation_krw":1,
                 "items":[{"label":"형식","amount_krw":1,"execution_day":null}],
                 "advantages":[],"downsides":[],"conditions":[],"public_evidence_ids":[]}
                """);
            card.put("plan_ref",role+"-plan");
            card.put("role",role);
            cards.add(card);
        }
        return cards;
    }

    @Test @DisplayName("계약금리·수수료율·우대금리의 비율 범위 및 미확인 null")
    void decimalRateBounds() throws Exception {
        var input = fixture("analyze-input.json");
        var debt = schema.readObject("""
            {"loan_ref":"shape-test","product_ref":null,"terms_ref":null,"payment_account_ref":null,"remaining_principal_krw":null,"original_principal_krw":null,"contract_rate":null,"rate_type":null,"rate_from_day":null,"rate_to_day":null,"origination_day":null,"renewal_day":null,"maturity_day":null,"repayment_method":null,"contract_change_type":null,"overdue_principal_krw":null,"overdue_interest_krw":null,"overdue_fee_krw":null,"overdue_in_scheduled":null,"partial_allowed":null,"min_partial_krw":null,"max_partial_krw":null,"fee_rate":null,"fee_exemption_limit_krw":null,"fee_exemption_used_krw":null,"fee_exemption_remaining_krw":null,"next_exemption_day":null,"terms_evidence_refs":[],"scheduled_obligations":[]}
            """);
        var saving = objects(obj(input.get("saving_investment")).get("contracts")).get(0);
        var bonus = schema.readObject("""
            {"benefit_ref":"shape-test","criteria_summary":"shape-test","required_amount_krw":null,"recognized_amount_krw":null,"required_count":null,"recognized_count":null,"recognition_end_day":null,"bonus_rate":null,"conditions":[],"evidence_refs":[]}
            """);
        obj(input.get("debt")).put("contracts",List.of(debt));
        saving.put("benefits",List.of(bonus));
        var wireInput = new LinkedHashMap<>(input);
        wireInput.put("server_fact_pack",null);
        var request = Map.<String,Object>of("run_id","shape-run","data_version",1,"request_id","req",
                "role","common","stage","analyze","payload",wireInput);
        for (var entry : List.of(Map.entry(debt,"contract_rate"),Map.entry(debt,"fee_rate"),
                Map.entry(saving,"contract_rate"),Map.entry(bonus,"bonus_rate"))) {
            for (Object value : Arrays.asList(null,0,0.045,1)) {
                entry.getKey().put(entry.getValue(),value);
                schema.validate("internal/analyze-input",input);
                guard.validateRequest("common.analyze",request,"shape-run",1);
            }
            for (Object value : List.of(-0.01,1.01,4.5)) {
                entry.getKey().put(entry.getValue(),value);
                assertThrows(BusinessException.class, () -> schema.validate("internal/analyze-input",input));
                assertThrows(BusinessException.class, () -> guard.validateRequest("common.analyze",request,"shape-run",1));
            }
            entry.getKey().put(entry.getValue(),0.045);
        }
    }

    @Test @DisplayName("공통 자료의 실행일 36500 및 null 허용, 36501 거절")
    void factExecutionDayBounds() throws Exception {
        var response = fixture("wire-fact-pack-response.json");
        var option = objects(obj(response.get("payload")).get("options")).get(0);
        for (Object day : Arrays.asList(null,0,36500)) {
            option.put("execution_day",day);
            guard.validateResponse("analyze",response,null,Set.of("e1"));
        }
        option.put("execution_day",36501);
        assertThrows(BusinessException.class, () -> guard.validateResponse("analyze",response,null,Set.of("e1")));
    }

    @Test @DisplayName("준비 요청의 공통 자료 버전과 개인 옵션 범위 확인")
    void prepareFactVersionAndRanges() throws Exception {
        var request = fixture("prepare-request.json");
        request.put("stage","prepare");
        var payload = obj(request.get("payload"));
        payload.remove("agent_type");
        payload.put("common_answers",List.of());
        payload.put("private_answers",List.of());
        var factPack = obj(fixture("wire-fact-pack-response.json").get("payload"));
        var factContext = new LinkedHashMap<>(obj(payload.get("context")));
        factPack.put("context",factContext);
        payload.put("fact_pack",factPack);
        guard.validateRequest("pudding.prepare",request,"shape-run",1);
        factContext.put("data_version",2);
        assertThrows(BusinessException.class, () -> guard.validateRequest("pudding.prepare",request,"shape-run",1));
        factContext.put("data_version",1);
        factContext.put("run_id","other-run");
        assertThrows(BusinessException.class, () -> guard.validateRequest("pudding.prepare",request,"shape-run",1));
        factContext.put("run_id","shape-run");
        guard.validateRequest("pudding.prepare",request,"shape-run",1);
        var local = obj(payload.get("local_context"));
        var commonOption = objects(factPack.get("options")).get(0);
        var commonRange = obj(commonOption.get("amount_range"));
        var originalRange = new LinkedHashMap<>(commonRange);
        var localOption = new LinkedHashMap<>(commonOption);
        var localRange = new LinkedHashMap<>(commonRange);
        localOption.put("amount_range",localRange);
        localOption.put("evidence_refs",localOption.remove("evidence_ids"));
        local.put("options",List.of(localOption));
        guard.validateRequest("pudding.prepare",request,"shape-run",1);

        assertNotSame(commonRange,localRange);
        // 기준 금액 100원보다 낮지만 스키마상 유효한 양의 정수:
        // JSON Schema가 아니라 개인 옵션의 교차 필드 검사에서 거절되어야 한다.
        localRange.put("max_krw",99);
        assertEquals(originalRange,obj(commonOption.get("amount_range")));
        assertDoesNotThrow(() -> schema.validate("wire-prepare-request",request));
        assertThrows(BusinessException.class, () -> guard.validateRequest("pudding.prepare",request,"shape-run",1));

        localRange.put("max_krw",originalRange.get("max_krw"));
        assertDoesNotThrow(() -> guard.validateRequest("pudding.prepare",request,"shape-run",1));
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
            "choices":[{"label":"첫째","value":0,"effect":"0원"},{"label":"둘째","value":1,"effect":"1원"}],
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
