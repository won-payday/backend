package com.won.payday.ai.dto;

import static com.won.payday.global.domain.WonAmount.MAX_KRW;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.Set;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class AnalysisRunDtos {
    private AnalysisRunDtos() {}

    public record SessionInput(@NotBlank @Size(max = 128) String salaryId,
                               @NotNull @Positive @Max(MAX_KRW) Long principalKrw) {}

    public record RunInput(@NotNull @PositiveOrZero Integer planVersion, @Positive @Max(Integer.MAX_VALUE) Long revision) {}

    public record Session(UUID runId, String salaryId, long principalKrw, long unallocatedKrw, int planVersion,
                          long revision, String status, UUID selectedCandidateId, OffsetDateTime expiresAt) {}

    public record Issue(String code, String message, boolean retryable,
                        @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                        Long shortfallKrw) {
        public Issue(String code, String message, boolean retryable) {
            this(code, message, retryable, null);
        }
    }

    public record QuestionOption(String optionId, String label, Long amountKrw) {}
    public record Question(String questionId, String askedBy, String scope, String text, List<String> affects,
                           List<QuestionOption> choices, boolean allowDirectAmount, boolean allowSkip,
                           boolean requiresGlobalConfirmation) {
        public Question {
            affects = List.copyOf(affects);
            choices = List.copyOf(choices);
        }
        @Override public String toString() { return "Question[redacted]"; }
    }

    public enum AnswerType { OPTION, DIRECT_AMOUNT, SKIP }

    public record AnswerInput(long revision, Long factPackVersion, AnswerType answerType, String optionId,
                              Long amountKrw, boolean globalApplicationConfirmed) {
        public AnswerInput {
            if (revision < 1 || revision > Integer.MAX_VALUE || factPackVersion != null
                    && (factPackVersion < 1 || factPackVersion > Integer.MAX_VALUE) || answerType == null)
                throw invalidAnswer();
            boolean valid = switch (answerType) {
                case OPTION -> optionId != null && !optionId.isBlank() && optionId.length() <= 128 && amountKrw == null;
                case DIRECT_AMOUNT -> optionId == null && amountKrw != null && amountKrw >= 0 && amountKrw <= MAX_KRW;
                case SKIP -> optionId == null && amountKrw == null;
            };
            if (!valid) throw invalidAnswer();
        }

        /** 조건부 키의 생략과 명시적 null을 구분하고 JSON 문자열/소수를 정수로 강제 변환하지 않는다. */
        public static AnswerInput fromJson(Map<String,Object> body) {
            if (body == null || !(body.get("answerType") instanceof String raw)
                    || !(body.get("globalApplicationConfirmed") instanceof Boolean confirmed))
                throw invalidAnswer();
            AnswerType type;
            try { type = AnswerType.valueOf(raw); }
            catch (IllegalArgumentException e) { throw invalidAnswer(); }
            Set<String> expected = new HashSet<>(Set.of("revision","factPackVersion","answerType","globalApplicationConfirmed"));
            if (type == AnswerType.OPTION) expected.add("optionId");
            if (type == AnswerType.DIRECT_AMOUNT) expected.add("amountKrw");
            if (!body.keySet().equals(expected)) throw invalidAnswer();
            if (type == AnswerType.OPTION && !(body.get("optionId") instanceof String)) throw invalidAnswer();
            return new AnswerInput(integer(body.get("revision")), body.get("factPackVersion") == null
                    ? null : integer(body.get("factPackVersion")), type, (String)body.get("optionId"),
                    type == AnswerType.DIRECT_AMOUNT ? integer(body.get("amountKrw")) : null, confirmed);
        }

        private static long integer(Object raw) {
            // JSON 부동소수점 토큰은 정수처럼 보이거나 정밀도가 손실되어도 거절한다.
            if (!(raw instanceof Integer || raw instanceof Long || raw instanceof BigInteger))
                throw invalidAnswer();
            try { return new BigDecimal(raw.toString()).longValueExact(); }
            catch (ArithmeticException | NumberFormatException e) { throw invalidAnswer(); }
        }
        private static BusinessException invalidAnswer() { return new BusinessException(ErrorCode.INVALID_ANSWER); }
        @Override public String toString() { return "AnswerInput[redacted]"; }
    }

    public record Candidates(UUID runId, long revision, long factPackVersion, List<Map<String,Object>> candidates) {}

    public record Run(UUID runId, int planVersion, long revision, UUID snapshotId, Long factPackVersion,
                      String phase, String state, String mode, boolean isCurrent, UUID currentRunId,
                      OffsetDateTime dataAsOf, Question currentQuestion, List<?> speeches, Object impact,
                      List<Issue> issues, OffsetDateTime expiresAt) {}
}
