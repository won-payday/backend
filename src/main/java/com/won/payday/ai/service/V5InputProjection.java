package com.won.payday.ai.service;

import com.won.payday.ai.contract.V5JsonSchemaValidator;
import com.won.payday.ai.contract.V5WireGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Wire projection helpers, not a financial calculation service.
 * All source rows and question records must originate from the owned session.
 */
@Component
@RequiredArgsConstructor
public class V5InputProjection {
    private static final Set<String> ROLES = Set.of("pudding", "wibee", "dooji");
    private final V5JsonSchemaValidator schema;
    private final V5WireGuard guard;


    /** Server-retained question and its submitted value; owner is never taken from the response. */
    public record ScopedAnswer(String runId, long dataVersion, String owner,
                               Map<String,Object> question, Map<String,Object> answer,
                               Set<Long> verifiedDirectAmounts) {
        public ScopedAnswer {
            verifiedDirectAmounts = verifiedDirectAmounts == null ? Set.of() : Set.copyOf(verifiedDirectAmounts);
        }
        public ScopedAnswer(String runId, long dataVersion, String owner, Map<String,Object> question, Map<String,Object> answer) {
            this(runId, dataVersion, owner, question, answer, Set.of());
        }
        @Override public String toString() { return "ScopedAnswer[redacted]"; }
    }

    public record Answers(List<Map<String,Object>> common, List<Map<String,Object>> privateAnswers) {
        @Override public String toString() { return "Answers[redacted]"; }
    }

    public Answers answersFor(String role, String runId, long dataVersion, List<ScopedAnswer> stored) {
        require("common".equals(role) || ROLES.contains(role), "Invalid role.");
        List<Map<String,Object>> common = new ArrayList<>(), personal = new ArrayList<>();
        Set<Object> seen = new HashSet<>();
        for (ScopedAnswer row : stored) {
            require(Objects.equals(runId, row.runId()) && row.dataVersion() == dataVersion,
                    "Stale or different analysis answer.");
            guard.validateAnswerValue(row.question(), row.answer(), row.verifiedDirectAmounts());
            require(seen.add(row.question().get("question_id")), "Duplicate answered question.");
            String scope = (String) row.question().get("scope");
            if ("local_preference".equals(scope)) {
                require(row.owner() != null && ROLES.contains(row.owner()), "Missing private answer owner.");
                if (role.equals(row.owner())) personal.add(copy(row.answer()));
            } else {
                require(row.owner() == null, "Common answer cannot have a private owner.");
                common.add(copy(row.answer()));
            }
        }
        return new Answers(List.copyOf(common), List.copyOf(personal));
    }

    /**
     * Convert only the earmark evidence key. Do not change certainty, amount,
     * owner, or classify an UNKNOWN source as an available fund.
     * The upstream reservation calculation must already have verified those facts.
     */
    public Map<String,Object> wireEarmark(Map<String,Object> serverEarmark) {
        schema.validate("internal/earmark", serverEarmark);
        var result = new LinkedHashMap<>(copy(serverEarmark));
        result.put("evidence_ids", result.remove("evidence_refs"));
        schema.validate("wire-earmark", result);
        return result;
    }

    /** Attach the same session context to the server-authoritative wire FACT_PACK. */
    public Map<String,Object> prepareFactPack(Map<String,Object> serverFacts, Map<String,Object> context) {
        schema.validate("wire-fact-pack", serverFacts);
        schema.validate("internal/context", context);
        var result = new LinkedHashMap<>(copy(serverFacts));
        result.put("context", copy(context));
        schema.validate("wire-prepare-fact-pack", result);
        return result;
    }

    private Map<String,Object> copy(Map<String,Object> value) {
        return schema.readObject(schema.writeJson(value));
    }
    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
