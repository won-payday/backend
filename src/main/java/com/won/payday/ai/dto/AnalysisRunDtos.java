package com.won.payday.ai.dto;

import static com.won.payday.global.domain.WonAmount.MAX_KRW;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import io.swagger.v3.oas.annotations.media.Schema;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.OffsetDateTime;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Set;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class AnalysisRunDtos {
    private AnalysisRunDtos() {}

    public record SessionInput(@NotBlank @Size(max = 128) String salaryId,
                               // 양수 형식 검증과 별개로 서비스에서 하한 미달 전용 오류를 반환한다.
                               @Schema(minimum = "200000", description = "신규·기존 급여 공통 최소 배분 원금 200,000원; 서버 선택 상한 이하")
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

    /** 공통 자료 버전과 선택/수정 요청 세대를 독립 검증한다. */
    public record SelectInput(String candidateId, long revision, long factPackVersion, int planVersion) {
        public static SelectInput fromJson(Map<String,Object> body) {
            if (body == null || !body.keySet().equals(Set.of("candidateId","revision","factPackVersion","planVersion")))
                throw new BusinessException(ErrorCode.INVALID_INPUT);
            return new SelectInput(identifier(body.get("candidateId")), version(body.get("revision"), false),
                    version(body.get("factPackVersion"), false), (int) version(body.get("planVersion"), true));
        }
    }

    public record EditLine(String lineId, long amountKrw, LocalDate executionDate) {}

    public record EditInput(int planVersion, long revision, long factPackVersion, List<EditLine> items) {
        public EditInput {
            items = List.copyOf(items);
        }

        /** JSON 숫자·날짜를 강제로 변환하지 않고 중복/추가 필드를 차단한다. */
        public static EditInput fromJson(Map<String,Object> body) {
            try {
                return parseJson(body);
            } catch (BusinessException invalid) {
                // 공통 ID/정수/버전 파서를 공유하되 API-20 본문 검증은 INVALID_EDIT로 통일한다.
                if (invalid.getErrorCode() == ErrorCode.INVALID_INPUT)
                    throw new BusinessException(ErrorCode.INVALID_EDIT);
                throw invalid;
            }
        }

        private static EditInput parseJson(Map<String,Object> body) {
            if (body == null || !body.keySet().equals(Set.of("planVersion","revision","factPackVersion","items"))
                    || !(body.get("items") instanceof List<?> values) || values.isEmpty())
                throw new BusinessException(ErrorCode.INVALID_EDIT);
            var items = new ArrayList<EditLine>();
            var ids = new HashSet<String>();
            for (Object value : values) {
                if (!(value instanceof Map<?,?> item)
                        || !item.keySet().equals(Set.of("lineId","amountKrw","executionDate")))
                    throw new BusinessException(ErrorCode.INVALID_EDIT);
                String id = identifier(item.get("lineId"));
                if (!ids.add(id)) throw new BusinessException(ErrorCode.INVALID_EDIT);
                long amount = strictInteger(item.get("amountKrw"));
                if (amount < 0 || amount > MAX_KRW) throw new BusinessException(ErrorCode.INVALID_EDIT);
                LocalDate date = null;
                if (item.get("executionDate") != null) {
                    if (!(item.get("executionDate") instanceof String text) || !text.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"))
                        throw new BusinessException(ErrorCode.INVALID_EDIT);
                    try { date = LocalDate.parse(text); }
                    catch (DateTimeParseException e) { throw new BusinessException(ErrorCode.INVALID_EDIT); }
                }
                items.add(new EditLine(id, amount, date));
            }
            items.sort(Comparator.comparing(EditLine::lineId));
            return new EditInput((int) version(body.get("planVersion"), true), version(body.get("revision"), false),
                    version(body.get("factPackVersion"), false), items);
        }

        @Override public String toString() { return "EditInput[redacted]"; }
    }

    private static String identifier(Object raw) {
        if (!(raw instanceof String text) || text.isBlank() || text.length() > 128)
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        return text;
    }

    private static long version(Object raw, boolean zeroAllowed) {
        long value = strictInteger(raw);
        if (value < (zeroAllowed ? 0 : 1) || value > Integer.MAX_VALUE)
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        return value;
    }

    private static long strictInteger(Object raw) {
        if (!(raw instanceof Integer || raw instanceof Long || raw instanceof BigInteger))
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        try { return new BigDecimal(raw.toString()).longValueExact(); }
        catch (ArithmeticException | NumberFormatException e) { throw new BusinessException(ErrorCode.INVALID_INPUT); }
    }

    public record Change(String lineId, long deltaKrw, String description) {}

    public record AiComparisonChange(String lineId,String text) {
        @Override public String toString() { return "AiComparisonChange[redacted]"; }
    }
    public record AiComparisonExplanation(List<AiComparisonChange> changes,List<String> benefits,List<String> tradeoffs) {
        @Override public String toString() { return "AiComparisonExplanation[redacted]"; }
    }

    public record Impact(int planVersion, String previewId, List<Map<String,Object>> original,
                         List<Map<String,Object>> edited, List<Change> changes, boolean executable,
                         List<String> benefits, List<String> tradeoffs, List<Issue> issues,
                         java.math.BigDecimal originalPostDepositScore, java.math.BigDecimal editedPostDepositScore,
                         OffsetDateTime comparisonAsOf, AiComparisonExplanation aiExplanation) {
        // 이전 호출/저장과 OFF/실패 경로는 기존 필드 그대로, AI 설명만 null.
        public Impact(int planVersion,String previewId,List<Map<String,Object>> original,List<Map<String,Object>> edited,
                      List<Change> changes,boolean executable,List<String> benefits,List<String> tradeoffs,List<Issue> issues,
                      java.math.BigDecimal originalPostDepositScore,java.math.BigDecimal editedPostDepositScore,
                      OffsetDateTime comparisonAsOf) {
            this(planVersion,previewId,original,edited,changes,executable,benefits,tradeoffs,issues,
                    originalPostDepositScore,editedPostDepositScore,comparisonAsOf,null);
        }
        @Override public String toString() { return "Impact[redacted]"; }
    }

    public record OpinionInput(@NotBlank @Size(max=128) String candidateId,
                               @NotBlank @io.swagger.v3.oas.annotations.media.Schema(allowableValues={"PUDDING","WIBEE","DOOJI"})
                               String opponentRole,
                               @Positive @Max(Integer.MAX_VALUE) long revision,
                               @Positive @Max(Integer.MAX_VALUE) long factPackVersion, @PositiveOrZero int planVersion) {
        public OpinionInput {
            if (candidateId == null || candidateId.isBlank() || candidateId.length() > 128
                    || revision < 1 || revision > Integer.MAX_VALUE
                    || factPackVersion < 1 || factPackVersion > Integer.MAX_VALUE || planVersion < 0)
                throw new BusinessException(ErrorCode.INVALID_INPUT);
            if (opponentRole == null || !Set.of("PUDDING","WIBEE","DOOJI").contains(opponentRole))
                throw new BusinessException(ErrorCode.INVALID_OPPONENT);
        }

        public static OpinionInput fromJson(Map<String,Object> body) {
            if (body == null || !body.keySet().equals(Set.of("candidateId","opponentRole","revision","factPackVersion","planVersion"))
                    || !(body.get("candidateId") instanceof String candidate)
                    || !(body.get("opponentRole") instanceof String opponent))
                throw new BusinessException(ErrorCode.INVALID_INPUT);
            long plan = integer(body.get("planVersion"));
            if (plan < 0 || plan > Integer.MAX_VALUE) throw new BusinessException(ErrorCode.INVALID_INPUT);
            return new OpinionInput(candidate, opponent, integer(body.get("revision")),
                    integer(body.get("factPackVersion")), (int)plan);
        }

        private static long integer(Object raw) {
            if (!(raw instanceof Integer || raw instanceof Long || raw instanceof BigInteger))
                throw new BusinessException(ErrorCode.INVALID_INPUT);
            try { return new BigDecimal(raw.toString()).longValueExact(); }
            catch (ArithmeticException | NumberFormatException e) { throw new BusinessException(ErrorCode.INVALID_INPUT); }
        }
    }

    public record Opinion(String candidateId, String opponentRole, String status, String challengeMessageId,
                          String replyMessageId, List<Issue> issues) {}

    public record OpinionAccepted(Run response, boolean accepted) {}

    public record Candidates(UUID runId, long revision, long factPackVersion, List<Map<String,Object>> candidates) {}

    public record Run(UUID runId, int planVersion, long revision, UUID snapshotId, Long factPackVersion,
                      String phase, String state, String mode, boolean isCurrent, UUID currentRunId,
                      OffsetDateTime dataAsOf, Question currentQuestion, List<?> speeches, Object impact,
                      List<Issue> issues, OffsetDateTime expiresAt, List<Opinion> opinions) {
        public Run {
            opinions = opinions == null ? List.of() : List.copyOf(opinions);
        }
        public Run(UUID runId, int planVersion, long revision, UUID snapshotId, Long factPackVersion,
                   String phase, String state, String mode, boolean isCurrent, UUID currentRunId,
                   OffsetDateTime dataAsOf, Question currentQuestion, List<?> speeches, Object impact,
                   List<Issue> issues, OffsetDateTime expiresAt) {
            this(runId,planVersion,revision,snapshotId,factPackVersion,phase,state,mode,isCurrent,currentRunId,
                    dataAsOf,currentQuestion,speeches,impact,issues,expiresAt,List.of());
        }
    }
}
