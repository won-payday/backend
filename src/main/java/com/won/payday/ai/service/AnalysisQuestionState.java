package com.won.payday.ai.service;

import static com.won.payday.ai.service.V5ReservationProjection.row;

import com.won.payday.ai.dto.AnalysisRunDtos.AnswerInput;
import com.won.payday.ai.dto.AnalysisRunDtos.AnswerType;
import com.won.payday.ai.dto.AnalysisRunDtos.Question;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** TTL 임시 세션에만 저장하는 서버 검증 질문·구조화 답변. 모델 원문은 보관하지 않는다. */
record AnalysisQuestionState(Pending pending, List<Decision> answers, Map<String,AnalysisRunState.Receipt> receipts) {
    AnalysisQuestionState {
        answers = answers == null ? List.of() : List.copyOf(answers);
        receipts = receipts == null ? Map.of() : Map.copyOf(receipts);
    }
    static AnalysisQuestionState empty() { return new AnalysisQuestionState(null, List.of(), Map.of()); }
    boolean hasHistory() { return pending != null || !answers.isEmpty(); }
    boolean matches(String syncId, OffsetDateTime asOf) {
        return (pending == null || pending.matches(syncId, asOf))
                && answers.stream().allMatch(a -> a.pending().matches(syncId, asOf));
    }
    AnalysisQuestionState withPending(Pending next) {
        if (pending != null) throw new IllegalStateException("이미 대기 중인 질문");
        return new AnalysisQuestionState(next, answers, receipts);
    }
    AnalysisQuestionState answered(Pending question, Long value, AnswerType type, String key,
                                   AnalysisRunState.Receipt receipt, boolean changed) {
        if (!Objects.equals(pending, question)) throw new IllegalStateException("현재 질문 불일치");
        var next = new ArrayList<Decision>();
        // 전체 적용 조건 변경 시 개인 답변은 무효화하되 다른 주제의 기존 공통 답변은 보존한다.
        // 같은 주제의 중복 질문은 발급 단계에서 차단하고 보존한 답변은 새 버전에서 다시 검증한다.
        if (!changed) next.addAll(answers);
        else answers.stream().filter(a->a.pending().global() && !Objects.equals(
                a.pending().wireQuestion().get("context"),question.wireQuestion().get("context"))).forEach(next::add);
        next.add(new Decision(question, value, type));
        var keys = new HashMap<>(receipts);
        keys.put(key, receipt);
        return new AnalysisQuestionState(null, next, keys);
    }

    record Pending(Question question, Map<String,Object> wireQuestion, String asker, String syncId,
                   OffsetDateTime asOf, long revision, Long factPackVersion, List<Long> allowedAmounts) {
        Pending {
            allowedAmounts = List.copyOf(allowedAmounts);
            wireQuestion = Map.copyOf(wireQuestion);
        }
        boolean global() { return "GLOBAL_CONSTRAINT".equals(question.scope()); }
        boolean matches(String sync, OffsetDateTime time) {
            return Objects.equals(syncId, sync) && asOf != null && time != null && asOf.isEqual(time);
        }
        Long resolve(AnswerInput input) {
            if (!global() && input.globalApplicationConfirmed()) throw invalid();
            Long value = switch (input.answerType()) {
                case SKIP -> {
                    if (!question.allowSkip()) throw invalid();
                    yield null;
                }
                case OPTION -> {
                    var option = question.choices().stream().filter(c -> c.optionId().equals(input.optionId()))
                            .findFirst().orElseThrow(AnalysisQuestionState::invalid);
                    if (RoleAllocationQuestion.REPAYMENT_DAY.equals(wireQuestion.get("context"))) {
                        // 날짜 선택은 공개 amountKrw=null이다. 서버가 보관한 동일 순서의 wire 값만 사용한다.
                        var choices = AnalysisCandidateVerifier.rows(wireQuestion.get("choices"));
                        int index = question.choices().indexOf(option);
                        if (option.amountKrw()!=null || choices.size()!=question.choices().size()
                                || index<0 || !Objects.equals(choices.get(index).get("label"),option.label()))
                            throw invalid();
                        yield RoleAllocationQuestion.integer(choices.get(index).get("value"));
                    }
                    if (option.amountKrw()==null) throw invalid();
                    yield option.amountKrw();
                }
                case DIRECT_AMOUNT -> {
                    if (!question.allowDirectAmount()) throw invalid();
                    yield input.amountKrw();
                }
            };
            if (value != null && (!allowedAmounts.contains(value) || global() && !input.globalApplicationConfirmed()))
                throw invalid();
            return value;
        }
        @Override public String toString() { return "PendingQuestion[redacted]"; }
    }

    record Decision(Pending pending, Long amount, AnswerType type) {
        Map<String,Object> wireAnswer() { return row("question_id", pending.question().questionId(), "answer", amount); }
        @Override public String toString() { return "QuestionDecision[redacted]"; }
    }

    static final class Waiting extends RuntimeException {
        private final Pending pending;
        Waiting(Pending pending) { super("고객 답변 대기"); this.pending = pending; }
        Pending pending() { return pending; }
    }

    static BusinessException invalid() { return new BusinessException(ErrorCode.INVALID_ANSWER); }
    @Override public String toString() { return "AnalysisQuestionState[redacted]"; }
}
