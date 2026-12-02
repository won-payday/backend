package com.won.payday.ai.service;

import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.ai.contract.V5WireGuard;
import com.won.payday.global.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class V5InputProjectionTest {
    private final V5JsonSchemaValidator schema = new V5JsonSchemaValidator();
    private final V5InputProjection projection = new V5InputProjection(schema, new V5WireGuard(schema));

    private V5InputProjection.ScopedAnswer answer(String id, String scope, String owner, Object value) {
        var unknown = new LinkedHashMap<String,Object>();
        unknown.put("label", "unknown");
        unknown.put("value", null);
        unknown.put("effect", "unknown");
        var q = Map.<String,Object>of("question_id", id, "context", "context", "question", "question",
                "scope", scope, "evidence_ids", List.of("e1"), "choices", List.of(
                        Map.of("label", "yes", "value", 1, "effect", "yes"),
                        Map.of("label", "no", "value", 0, "effect", "no"), unknown));
        var a = new LinkedHashMap<String,Object>();
        a.put("question_id", id);
        a.put("answer", value);
        return new V5InputProjection.ScopedAnswer("run", 1, owner, q, a);
    }

    @Test void privateAnswersAreVisibleOnlyToTheirOwnerAndNullRemainsNull() {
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

    @Test void rejectsStaleDuplicateAndInvalidAnswers() {
        var a = answer("q", "fact", null, 1);
        assertThrows(IllegalStateException.class, () -> projection.answersFor("common", "run", 2, List.of(a)));
        assertThrows(IllegalStateException.class, () -> projection.answersFor("common", "run", 1, List.of(a, a)));
        assertThrows(BusinessException.class, () -> projection.answersFor("common", "run", 1,
                List.of(answer("bad", "fact", null, 2))));
    }

    @Test void earmarkProjectionDoesNotInventKnownFunds() {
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
