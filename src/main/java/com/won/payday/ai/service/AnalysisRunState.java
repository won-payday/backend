package com.won.payday.ai.service;

import com.won.payday.ai.dto.AnalysisRunDtos.Issue;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

record AnalysisRunState(Input input, UUID snapshotId, Map<String, Receipt> createReceipts,
                        Map<String, Receipt> startReceipts, Issue issue, boolean setupInvalidated,
                        V5References.Saved aliases, AnalysisWorkflow.Published published, AnalysisWorkflow.Draft meeting) {
    record Input(String salaryId, long unallocatedKrw) {}
    record Receipt(String fingerprint, long revision) {}

    static AnalysisRunState draft(Input input, AnalysisRunState previous) {
        return new AnalysisRunState(input, UUID.randomUUID(),
                previous == null ? new HashMap<>() : new HashMap<>(previous.createReceipts()),
                previous == null ? new HashMap<>() : new HashMap<>(previous.startReceipts()), null, false,
                previous == null ? null : previous.aliases(), null, null);
    }

    AnalysisRunState {
        createReceipts = createReceipts == null ? new HashMap<>() : new HashMap<>(createReceipts);
        startReceipts = startReceipts == null ? new HashMap<>() : new HashMap<>(startReceipts);
    }

    AnalysisRunState invalidated() {
        return new AnalysisRunState(input, snapshotId, createReceipts, startReceipts, null, true, null, null, null);
    }

    AnalysisRunState withIssue(Issue nextIssue) {
        return new AnalysisRunState(input, snapshotId, createReceipts, startReceipts, nextIssue, setupInvalidated,
                aliases, published, meeting);
    }

    AnalysisRunState withResult(V5References.Saved saved, AnalysisWorkflow.Published result) {
        return new AnalysisRunState(input, snapshotId, createReceipts, startReceipts, null, setupInvalidated,
                saved, result, meeting);
    }

    AnalysisRunState withMeeting(V5References.Saved saved, AnalysisWorkflow.Draft draft) {
        return new AnalysisRunState(input, snapshotId, createReceipts, startReceipts, null, setupInvalidated,
                saved, published, draft);
    }
}
