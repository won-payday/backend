package com.won.payday.ai.dto;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class AnalysisFinalizationDtos {
    private AnalysisFinalizationDtos() {}

    public enum Source { CANDIDATE, PREVIEW }

    public record ApplyInput(String salaryId, long revision, long factPackVersion, int expectedPlanVersion,
                             String candidateId, Source source, String previewId) {
        public ApplyInput {
            identifier(salaryId);
            identifier(candidateId);
            if (revision < 1 || revision > Integer.MAX_VALUE || factPackVersion < 1
                    || factPackVersion > Integer.MAX_VALUE || expectedPlanVersion < 0 || source == null)
                throw invalid();
            if (source == Source.PREVIEW) identifier(previewId);
            else if (previewId != null) throw invalid();
        }

        public static ApplyInput fromJson(Map<String,Object> body) {
            if (body == null || !(body.get("source") instanceof String raw)) throw invalid();
            Source source;
            try { source = Source.valueOf(raw); }
            catch (IllegalArgumentException e) { throw invalid(); }
            var keys = new HashSet<>(Set.of("salaryId", "revision", "factPackVersion", "expectedPlanVersion", "candidateId", "source"));
            if (source == Source.PREVIEW) keys.add("previewId");
            if (!body.keySet().equals(keys)) throw invalid();
            return new ApplyInput(identifier(body.get("salaryId")), version(body.get("revision")),
                    version(body.get("factPackVersion")), version(body.get("expectedPlanVersion")),
                    identifier(body.get("candidateId")), source,
                    source == Source.PREVIEW ? identifier(body.get("previewId")) : null);
        }

        private static String identifier(Object value) {
            if (!(value instanceof String text) || text.isBlank() || text.length() > 128) throw invalid();
            return text;
        }

        private static int version(Object value) {
            if (!(value instanceof Integer || value instanceof Long || value instanceof BigInteger)) throw invalid();
            try { return new BigDecimal(value.toString()).intValueExact(); }
            catch (ArithmeticException e) { throw invalid(); }
        }

        @Override public String toString() { return "ApplyInput[redacted]"; }
    }

    public record CancelResult(UUID runId, boolean cancelled) {}
    private static BusinessException invalid() { return new BusinessException(ErrorCode.INVALID_INPUT); }
}
