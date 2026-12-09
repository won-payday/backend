package com.won.payday.ai.service;

import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.ai.contract.V5WireGuard;
import com.won.payday.global.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class V5InputProjectionTest {
    private final V5JsonSchemaValidator schema = new V5JsonSchemaValidator();
    private final V5InputProjection projection = new V5InputProjection(schema, new V5WireGuard(schema));

    private V5InputProjection.ScopedAnswer answer(String id, String scope, String owner, Object value) {
        var q = Map.<String,Object>of("question_id", id, "context", "context", "question", "question",
                "scope", scope, "evidence_ids", List.of("e1"), "choices", List.of(
                        Map.of("label", "yes", "value", 1, "effect", "yes"),
                        Map.of("label", "no", "value", 0, "effect", "no")));
        var a = new LinkedHashMap<String,Object>();
        a.put("question_id", id);
        a.put("answer", value);
        return new V5InputProjection.ScopedAnswer("run", 1, owner, q, a);
    }

    @Test
    @DisplayName("개인 답변은 해당 역할에만 전달하고 미확인 값은 null로 유지한다")
    void privateAnswersAreVisibleOnlyToTheirOwnerAndNullRemainsNull() {
        var answers = List.of(answer("global", "fact", null, null),
                answer("local", "local_preference", "pudding", 1));
        var pudding = projection.answersFor("pudding", "run", 1, answers);
        var wibee = projection.answersFor("wibee", "run", 1, answers);
        var common = projection.answersFor("common", "run", 1, answers);
        assertEquals(1, pudding.privateAnswers().size());
        assertTrue(wibee.privateAnswers().isEmpty());
        assertTrue(common.privateAnswers().isEmpty());
        assertTrue(common.common().getFirst().containsKey("answer"));
        assertNull(common.common().getFirst().get("answer"));
    }

    @Test
    @DisplayName("이전 버전·중복·잘못된 답변을 거절한다")
    void rejectsStaleDuplicateAndInvalidAnswers() {
        var a = answer("q", "fact", null, 1);
        assertThrows(IllegalStateException.class, () -> projection.answersFor("common", "run", 2, List.of(a)));
        assertThrows(IllegalStateException.class, () -> projection.answersFor("common", "run", 1, List.of(a, a)));
        assertThrows(BusinessException.class, () -> projection.answersFor("common", "run", 1,
                List.of(answer("bad", "fact", null, 2))));
    }

    @Test
    @DisplayName("개인 선택은 다른 역할·다른 세션에 노출되지 않고 공통 답변으로 위조할 수 없다")
    void privateAnswerScopeCannotBeForged() {
        var privateAnswer = answer("private-synthetic-marker", "local_preference", "dooji", 1);
        var publicAnswer = answer("public", "fact", null, 0);
        var answers = List.of(privateAnswer, publicAnswer);
        for (String role : List.of("common", "pudding", "wibee")) {
            var projected = projection.answersFor(role, "run", 1, answers);
            assertTrue(projected.privateAnswers().isEmpty());
            assertEquals(1, projected.common().size());
            assertFalse(schema.writeJson(Map.of("common",projected.common(),
                    "private",projected.privateAnswers())).contains("private-synthetic-marker"));
        }
        assertEquals(1, projection.answersFor("dooji", "run", 1, answers).privateAnswers().size());
        assertThrows(IllegalStateException.class, () -> projection.answersFor("dooji", "another-run", 1, answers));
        assertThrows(IllegalStateException.class, () -> projection.answersFor("dooji", "run", 2, answers));
        assertThrows(IllegalStateException.class, () -> projection.answersFor("common", "run", 1,
                List.of(answer("forged", "fact", "dooji", 1))));
        assertThrows(IllegalStateException.class, () -> projection.answersFor("common", "run", 1,
                List.of(answer("forged", "local_preference", null, 1))));
    }

    @Test
    @DisplayName("미확인 확보금을 임의로 확정하지 않는다")
    void earmarkProjectionDoesNotInventKnownFunds() {
        var row = schema.readObject("""
                {"earmark_ref":"reserve-1","account_ref":"account-1","obligation_ref":null,
                 "purpose":"SAVING","remaining_krw":null,"certainty":"unknown","evidence_refs":["ev-1"]}
                """);
        var wire = projection.wireEarmark(row);
        assertEquals(List.of("ev-1"), wire.get("evidence_ids"));
        assertFalse(wire.containsKey("evidence_refs"));
        assertEquals("unknown", wire.get("certainty"));
        assertNull(wire.get("remaining_krw"));
        assertTrue(row.containsKey("evidence_refs"));
    }
}
