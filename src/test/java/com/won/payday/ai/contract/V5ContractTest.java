package com.won.payday.ai.contract;

import com.won.payday.global.exception.BusinessException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class V5ContractTest {
    private final V5JsonSchemaValidator schema = new V5JsonSchemaValidator();
    private final V5ContractGuard guard = new V5ContractGuard(schema);

    @Test @DisplayName("전역·개인 제약과 전망이 비어 있지 않은 정상 객체 및 음수 잔액을 허용한다")
    void populatedFixtures() throws Exception {
        for (String name : List.of("fact-pack", "calculation-result", "prepare-request", "analyze-input", "candidate")) {
            schema.validate("internal/" + name, fixture("shape/" + name + ".json"));
        }
        guard.validatePrepare(fixture("shape/prepare-request.json"), "shape-run", 1, "pudding");
    }

    @Test @DisplayName("다른 역할의 조건, 오래된 분석 버전, 필수 설명 누락을 거절한다")
    void prepareOwnershipAndVersion() throws Exception {
        var request = fixture("shape/prepare-request.json");
        assertThrows(BusinessException.class, () -> guard.validatePrepare(request, "shape-run", 2, "pudding"));
        var local = obj(obj(request.get("payload")).get("local_context"));
        var constraint = obj(((List<?>) local.get("constraints")).get(0));
        constraint.put("owner_agent", "wibee");
        assertThrows(BusinessException.class, () -> guard.validatePrepare(request, "shape-run", 1, "pudding"));
        constraint.put("owner_agent", "pudding");
        constraint.remove("description");
        assertThrows(BusinessException.class, () -> schema.validate("internal/prepare-request", request));
    }

    @Test @DisplayName("내부 PREPARE도 개인 옵션의 역전 범위 및 금액 단위를 거절한다")
    void internalOptionRanges() throws Exception {
        var request = fixture("shape/prepare-request.json");
        var local = obj(obj(request.get("payload")).get("local_context"));
        var wireFact = obj(fixture("shape/wire-fact-pack-response.json").get("payload"));
        var option = new LinkedHashMap<>(obj(((List<?>)wireFact.get("options")).get(0)));
        option.put("evidence_refs",option.remove("evidence_ids"));
        local.put("options",List.of(option));
        guard.validatePrepare(request,"shape-run",1,"pudding");
        var range = obj(option.get("amount_range"));
        range.put("max_krw",1);
        range.put("min_krw",2);
        assertThrows(BusinessException.class, () -> guard.validatePrepare(request,"shape-run",1,"pudding"));
        range.put("min_krw",1);
        range.put("max_krw",500);
        range.put("step_krw",2);
        // 기준 금액 100원은 1 + n*2와 일치하지 않는다.
        assertThrows(BusinessException.class, () -> guard.validatePrepare(request,"shape-run",1,"pudding"));
        range.put("step_krw",1);
        guard.validatePrepare(request,"shape-run",1,"pudding");
    }

    @Test @DisplayName("직접 입력 0원은 허용하고 모름을 0원으로 처리하지 않는다")
    void answerCombinations() {
        var answer = schema.readObject("""
            {"question_id":"q1","scope":"LOCAL_PREFERENCE","owner_agent":"pudding",
             "answer_type":"DIRECT_AMOUNT","option_id":null,"amount_krw":0,
             "global_application_confirmed":false,"scenario_id":null}
            """);
        schema.validate("internal/answer", answer);
        answer.put("amount_krw", null);
        assertThrows(BusinessException.class, () -> schema.validate("internal/answer", answer));
        answer.put("answer_type", "SKIP");
        schema.validate("internal/answer", answer);
        answer.put("amount_krw", 0);
        assertThrows(BusinessException.class, () -> schema.validate("internal/answer", answer));
        answer.put("answer_type", "OPTION");
        assertThrows(BusinessException.class, () -> schema.validate("internal/answer", answer));
    }

    @Test @DisplayName("동일 선택지 ID 및 저장된 선택지와 다른 금액을 거절한다")
    void questionAndAnswer() {
        var question = schema.readObject("""
            {"question_id":"q1","context":"형식 예시","question":"선택",
             "choices":[{"option_id":"a","label":"첫째","amount_krw":0},
                        {"option_id":"a","label":"둘째","amount_krw":1}],
             "scope":"LOCAL_PREFERENCE","allow_direct_amount":true,"allow_skip":true,"evidence_ids":[]}
            """);
        assertThrows(BusinessException.class, () -> guard.validateQuestion(question));
        obj(((List<?>) question.get("choices")).get(1)).put("option_id", "b");
        guard.validateQuestion(question);
        var answer = schema.readObject("""
            {"question_id":"q1","scope":"LOCAL_PREFERENCE","owner_agent":"pudding","answer_type":"OPTION",
             "option_id":"a","amount_krw":0,"global_application_confirmed":false,"scenario_id":null}
            """);
        guard.validateAnswer(question, answer, "pudding");
        answer.put("amount_krw", 1);
        assertThrows(BusinessException.class, () -> guard.validateAnswer(question, answer, "pudding"));
    }

    @Test @DisplayName("세 역할 모두 VALID인 경우에만 회의 진입 검사를 통과한다")
    void meetingGate() throws Exception {
        List<Map<String, Object>> candidates = new ArrayList<>();
        for (String role : List.of("pudding", "wibee", "dooji")) {
            var plan = fixture("shape/candidate.json");
            plan.put("agent_type", role);
            plan.put("plan_id", role + "-plan");
            candidates.add(new LinkedHashMap<>(Map.of("candidate", plan, "validation_status", "VALID",
                    "validation_id", role + "-validation", "blockers", List.of(), "calculation_refs", List.of())));
        }
        guard.validateMeetingGate(candidates, "shape-run", 1);
        candidates.get(1).put("validation_status", "INVALID");
        assertThrows(BusinessException.class, () -> guard.validateMeetingGate(candidates, "shape-run", 1));
        candidates.get(1).put("validation_status", "VALID");
        obj(candidates.get(1).get("candidate")).put("agent_type", "pudding");
        assertThrows(BusinessException.class, () -> guard.validateMeetingGate(candidates, "shape-run", 1));
    }

    @Test @DisplayName("6개 좌석 순열에서 9턴 순서와 참조를 검사한다")
    void meetingSequences() {
        for (String a : List.of("pudding", "wibee", "dooji")) {
            for (String b : List.of("pudding", "wibee", "dooji")) {
                if (a.equals(b)) continue;
                String c = List.of("pudding", "wibee", "dooji").stream()
                        .filter(x -> !x.equals(a) && !x.equals(b)).findFirst().orElseThrow();
                List<String> seats = List.of(a,b,c);
                var state = meeting(seats);
                guard.validateMeetingState(state);
                var turns = (List<?>) state.get("turns");
                obj(turns.get(4)).put("responds_to", 8);
                assertThrows(BusinessException.class, () -> guard.validateMeetingState(state));
            }
        }
        var state = meeting(List.of("pudding","wibee","dooji"));
        state.put("seat_order", List.of("pudding","pudding","dooji"));
        assertThrows(BusinessException.class, () -> guard.validateMeetingState(state));
        state.put("seat_order", List.of("pudding","wibee","dooji"));
        state.put("turns", List.of());
        assertThrows(BusinessException.class, () -> guard.validateMeetingState(state));
    }

    @Test @DisplayName("발언 예시 9개와 오류 4개 및 중복 JSON 키를 검증한다")
    void speechAndInvalidResponses() throws Exception {
        for (int n = 1; n <= 9; n++) {
            String stage = n <= 3 ? "open" : n % 2 == 0 ? "challenge" : "reply";
            schema.validate("internal/" + stage + "-response", fixture("turn-" + n + "-" + stage + ".json"));
        }
        for (var e : Map.of("challenge-wrong-reference-range", "challenge", "open-reference", "open",
                "plan-change", "reply", "reply-too-long", "reply").entrySet()) {
            var invalid = fixture("invalid/" + e.getKey() + ".json");
            assertThrows(BusinessException.class, () -> schema.validate("internal/" + e.getValue() + "-response", invalid));
        }
        assertThrows(BusinessException.class, () -> schema.readObject("{\"x\":1,\"x\":2}"));
    }

    @Test @DisplayName("변경 계약의 잠긴 운영 등록표 및 잘못된 등록표를 차단한다")
    void activationGuard() {
        assertThrows(BusinessException.class, guard::requireActivation);
        var lockedSchema = mock(V5JsonSchemaValidator.class);
        var lockedGuard = new V5ContractGuard(lockedSchema);
        when(lockedSchema.readObject(anyString())).thenReturn(Map.of("activation_allowed", true));
        assertDoesNotThrow(lockedGuard::requireActivation);
        when(lockedSchema.readObject(anyString())).thenReturn(Map.of("activation_allowed", false));
        assertThrows(BusinessException.class, lockedGuard::requireActivation);
        when(lockedSchema.readObject(anyString())).thenReturn(Map.of());
        assertThrows(BusinessException.class, lockedGuard::requireActivation);
        when(lockedSchema.readObject(anyString())).thenReturn(Map.of("activation_allowed", "true"));
        assertThrows(BusinessException.class, lockedGuard::requireActivation);
    }

    private Map<String,Object> meeting(List<String> seats) {
        var state = schema.readObject("""
            {"meeting_id":"shape-meeting","run_id":"shape-run","data_version":1,
             "seat_order":[],"cards":[],"turns":[],"state":"COMPLETE"}
            """);
        state.put("seat_order", seats);
        List<Map<String,Object>> cards = new ArrayList<>(), turns = new ArrayList<>();
        for (String role : seats) {
            var card = schema.readObject("""
                {"plan_ref":"shape-plan","version":1,"role":"pudding","total_new_allocation_krw":1,
                 "items":[{"label":"형식","amount_krw":1,"execution_day":null}],
                 "advantages":[],"downsides":[],"conditions":[],"public_evidence_ids":[]}
                """);
            card.put("role", role); card.put("plan_ref", role + "-plan"); cards.add(card);
        }
        for (int n=1; n<=9; n++) {
            var turn = schema.readObject("""
                {"turn_no":1,"speaker":"pudding","stage":"OPEN","text":"형식 예시","responds_to":null,"evidence_ids":[]}
                """);
            turn.put("turn_no", n);
            if (n <= 3) turn.put("speaker", seats.get(n-1));
            else {
                int challenger = Math.floorMod(seats.indexOf("wibee") - (n-4)/2,3);
                int target = (challenger+1)%3;
                boolean challenge = n%2==0;
                turn.put("speaker", seats.get(challenge?challenger:target));
                turn.put("stage", challenge?"CHALLENGE":"REPLY");
                turn.put("text", "가".repeat(20) + "\n" + "나".repeat(20) + "\n" + "다".repeat(20));
                turn.put("responds_to", challenge?target+1:n-1);
            }
            turns.add(turn);
        }
        state.put("cards",cards); state.put("turns",turns); return state;
    }
    @SuppressWarnings("unchecked")
    private static Map<String,Object> obj(Object value) { return (Map<String,Object>) value; }
    private Map<String,Object> fixture(String name) throws Exception {
        try (var in = getClass().getResourceAsStream("/fixtures/ai/personas-v5/" + name)) {
            assertNotNull(in, name);
            return schema.readObject(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }
}
