package com.won.payday.ai.service;

import com.won.payday.ai.dto.AnalysisRunDtos.EditInput;
import com.won.payday.ai.dto.AnalysisRunDtos.Impact;
import com.won.payday.ai.service.AnalysisRunState.Receipt;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** 고객 선택과 수정 세대는 공통 factPackVersion과 별개인 기한부 JSON 상태다. */
record AnalysisSelectionState(long revision, UUID candidateId, EditInput pending,
                              Impact impact, Map<String,Object> verifiedPreview,
                              Map<String,Receipt> receipts) {
    AnalysisSelectionState {
        receipts = receipts == null ? Map.of() : Map.copyOf(receipts);
    }

    static AnalysisSelectionState empty() {
        return new AnalysisSelectionState(0, null, null, null, null, Map.of());
    }

    AnalysisSelectionState cleared() {
        return new AnalysisSelectionState(revision, null, null, null, null, receipts);
    }

    AnalysisSelectionState select(long version, UUID id) {
        return new AnalysisSelectionState(version, id, null, null, null, receipts);
    }

    AnalysisSelectionState accept(long version, EditInput input, String key, String fingerprint) {
        var next = new LinkedHashMap<>(receipts);
        next.put(key, new Receipt(fingerprint, version));
        return new AnalysisSelectionState(version, candidateId, input, null, null, next);
    }

    AnalysisSelectionState complete(Impact result, Map<String,Object> checked) {
        if (result.executable() ? result.previewId() == null || checked == null
                : result.previewId() != null || checked != null)
            throw new IllegalStateException("수정 미리보기 검증 불일치");
        return new AnalysisSelectionState(revision, candidateId, null, result, checked, receipts);
    }

    AnalysisSelectionState failed() {
        return new AnalysisSelectionState(revision, candidateId, null, null, null, receipts);
    }

    @Override public String toString() { return "AnalysisSelectionState[redacted]"; }
}
