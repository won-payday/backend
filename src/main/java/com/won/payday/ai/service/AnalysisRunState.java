package com.won.payday.ai.service;

import com.won.payday.ai.dto.AnalysisRunDtos.Issue;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

record AnalysisRunState(Input input, UUID snapshotId, Map<String, Receipt> createReceipts,
                        Map<String, Receipt> startReceipts, Issue issue, boolean setupInvalidated,
                        V5References.Saved aliases, AnalysisWorkflow.Published published, AnalysisWorkflow.Draft meeting,
                        AnalysisQuestionState questions, AnalysisSelectionState selection) {
    @Override public String toString() { return "AnalysisRunState[redacted]"; }

    // 이전 JSON 및 기존 테스트의 생성자 호환. 데이터 버전과 별도 요청 세대는 선택 전에는 동일하다.
    AnalysisRunState(Input input, UUID snapshotId, Map<String, Receipt> createReceipts,
                     Map<String, Receipt> startReceipts, Issue issue, boolean setupInvalidated,
                     V5References.Saved aliases, AnalysisWorkflow.Published published, AnalysisWorkflow.Draft meeting,
                     AnalysisQuestionState questions) {
        this(input, snapshotId, createReceipts, startReceipts, issue, setupInvalidated, aliases, published, meeting,
                questions, AnalysisSelectionState.empty());
    }

    long revision(long dataVersion) { return Math.max(dataVersion, selection.revision()); }

    AnalysisRunState withSelection(AnalysisSelectionState next, Issue nextIssue) {
        return new AnalysisRunState(input, snapshotId, createReceipts, startReceipts, nextIssue, setupInvalidated,
                aliases, published, meeting, questions, next);
    }

    record Input(String salaryId, long unallocatedKrw) {}
    record Receipt(String fingerprint, long revision) {}

    static AnalysisRunState draft(Input input, AnalysisRunState previous) {
        return new AnalysisRunState(input, UUID.randomUUID(),
                previous == null ? new HashMap<>() : new HashMap<>(previous.createReceipts()),
                previous == null ? new HashMap<>() : new HashMap<>(previous.startReceipts()), null, false,
                previous == null ? null : previous.aliases(), null, null, AnalysisQuestionState.empty(),
                previous == null ? AnalysisSelectionState.empty() : previous.selection().cleared());
    }

    AnalysisRunState {
        createReceipts = createReceipts == null ? new HashMap<>() : new HashMap<>(createReceipts);
        startReceipts = startReceipts == null ? new HashMap<>() : new HashMap<>(startReceipts);
        questions = questions == null ? AnalysisQuestionState.empty() : questions;
        selection = selection == null ? AnalysisSelectionState.empty() : selection;
    }

    AnalysisRunState invalidated() {
        return new AnalysisRunState(input, snapshotId, createReceipts, startReceipts, null, true, null, null, null, AnalysisQuestionState.empty(), selection.cleared());
    }

    AnalysisRunState withIssue(Issue nextIssue) {
        return new AnalysisRunState(input, snapshotId, createReceipts, startReceipts, nextIssue, setupInvalidated,
                aliases, published, meeting, questions, selection);
    }

    AnalysisRunState retryFailedCalculations() {
        return new AnalysisRunState(input, snapshotId, createReceipts, startReceipts, null, setupInvalidated,
                aliases, published, meeting == null ? null : meeting.retryFailedCalculations(), questions, selection);
    }

    AnalysisRunState withResult(V5References.Saved saved, AnalysisWorkflow.Published result) {
        return new AnalysisRunState(input, snapshotId, createReceipts, startReceipts, null, setupInvalidated,
                saved, result, meeting, questions, selection);
    }

    AnalysisRunState withQuestions(AnalysisQuestionState next, boolean globalChanged) {
        return new AnalysisRunState(input, snapshotId, createReceipts, startReceipts, null, setupInvalidated,
                aliases, globalChanged ? null : published,
                globalChanged ? null : meeting == null || questions.pending() == null || next.pending() != null
                        ? meeting : meeting.afterAnswer(questions.pending()), next, globalChanged ? selection.cleared() : selection);
    }

    AnalysisRunState withMeeting(V5References.Saved saved, AnalysisWorkflow.Draft draft) {
        return new AnalysisRunState(input, snapshotId, createReceipts, startReceipts, null, setupInvalidated,
                saved, published, draft, questions, selection);
    }
}
