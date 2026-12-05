package com.won.payday.ai.service;

import com.won.payday.ai.dto.AnalysisRunDtos.Issue;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

record AnalysisRunState(Input input, UUID snapshotId, Map<String, Receipt> createReceipts,
                        Map<String, Receipt> startReceipts, Issue issue, boolean setupInvalidated,
                        V5References.Saved aliases, AnalysisWorkflow.Published published, AnalysisWorkflow.Draft meeting,
                        AnalysisQuestionState questions, AnalysisOpinionState opinions) {
    @Override public String toString() { return "AnalysisRunState[redacted]"; }

    AnalysisRunState(Input input, UUID snapshotId, Map<String, Receipt> createReceipts,
                     Map<String, Receipt> startReceipts, Issue issue, boolean setupInvalidated,
                     V5References.Saved aliases, AnalysisWorkflow.Published published, AnalysisWorkflow.Draft meeting,
                     AnalysisQuestionState questions) {
        this(input,snapshotId,createReceipts,startReceipts,issue,setupInvalidated,aliases,published,meeting,
                questions,AnalysisOpinionState.empty());
    }

    record Input(String salaryId, long unallocatedKrw) {}
    record Receipt(String fingerprint, long revision) {}

    static AnalysisRunState draft(Input input, AnalysisRunState previous) {
        return new AnalysisRunState(input, UUID.randomUUID(),
                previous == null ? new HashMap<>() : new HashMap<>(previous.createReceipts()),
                previous == null ? new HashMap<>() : new HashMap<>(previous.startReceipts()), null, false,
                previous == null ? null : previous.aliases(), null, null, AnalysisQuestionState.empty(),
                previous == null ? AnalysisOpinionState.empty() : previous.opinions().reset());
    }

    AnalysisRunState {
        createReceipts = createReceipts == null ? new HashMap<>() : new HashMap<>(createReceipts);
        startReceipts = startReceipts == null ? new HashMap<>() : new HashMap<>(startReceipts);
        questions = questions == null ? AnalysisQuestionState.empty() : questions;
        opinions = opinions == null ? AnalysisOpinionState.empty() : opinions;
    }

    AnalysisRunState invalidated() {
        return new AnalysisRunState(input, snapshotId, createReceipts, startReceipts, null, true, null, null, null, AnalysisQuestionState.empty(), opinions.reset());
    }

    AnalysisRunState withIssue(Issue nextIssue) {
        return new AnalysisRunState(input, snapshotId, createReceipts, startReceipts, nextIssue, setupInvalidated,
                aliases, published, meeting, questions, opinions);
    }

    AnalysisRunState retryFailedCalculations() {
        return new AnalysisRunState(input, snapshotId, createReceipts, startReceipts, null, setupInvalidated,
                aliases, published, meeting == null ? null : meeting.retryFailedCalculations(), questions, opinions);
    }

    AnalysisRunState withResult(V5References.Saved saved, AnalysisWorkflow.Published result) {
        return new AnalysisRunState(input, snapshotId, createReceipts, startReceipts, null, setupInvalidated,
                saved, result, meeting, questions, opinions.reset());
    }

    AnalysisRunState withQuestions(AnalysisQuestionState next, boolean globalChanged) {
        return new AnalysisRunState(input, snapshotId, createReceipts, startReceipts, null, setupInvalidated,
                aliases, globalChanged ? null : published,
                globalChanged ? null : meeting == null || questions.pending() == null || next.pending() != null
                        ? meeting : meeting.afterAnswer(questions.pending()), next, opinions.reset());
    }

    AnalysisRunState withOpinions(AnalysisOpinionState next) {
        return new AnalysisRunState(input,snapshotId,createReceipts,startReceipts,issue,setupInvalidated,
                aliases,published,meeting,questions,next);
    }

    AnalysisRunState withMeeting(V5References.Saved saved, AnalysisWorkflow.Draft draft) {
        return new AnalysisRunState(input, snapshotId, createReceipts, startReceipts, null, setupInvalidated,
                saved, published, draft, questions, opinions);
    }
}
