package com.won.payday.ai.service;

import static com.won.payday.global.domain.FinanceEnums.AnalysisSessionStatus.BLOCKED;
import static com.won.payday.global.domain.FinanceEnums.AnalysisSessionStatus.FAILED;

import com.won.payday.ai.dto.AnalysisRunDtos.Issue;
import com.won.payday.ai.dto.AnalysisRunDtos.Run;
import com.won.payday.ai.dto.AnalysisRunDtos.RunInput;
import com.won.payday.ai.prompt.V5PromptRegistry;
import com.won.payday.global.exception.ErrorCode;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Service;

@Service
public class AnalysisRunService {
    private static final Issue DISABLED = new Issue(ErrorCode.AI_DISABLED.getCode(), ErrorCode.AI_DISABLED.getMessage(), false);
    private static final Issue INPUTS_UNVERIFIED = new Issue("ANALYSIS_INPUTS_UNVERIFIED",
            "공통 재무 자료와 후보 검증에 필요한 계산 기준을 확인할 수 없습니다.", false);
    private static final Issue WORK_FAILED = new Issue(ErrorCode.AI_CALL_FAILED.getCode(),
            "분석 작업을 처리할 수 없습니다. 다시 시도해 주세요.", true);

    private final AnalysisRunStore store;
    private final V5PromptRegistry prompts;
    private final TaskExecutor executor;

    public AnalysisRunService(AnalysisRunStore store, V5PromptRegistry prompts,
                              @Qualifier("applicationTaskExecutor") TaskExecutor executor) {
        this.store = store;
        this.prompts = prompts;
        this.executor = executor;
    }

    public Run start(long owner, UUID id, String key, RunInput input) {
        // 작업은 세션 및 토큰 커밋 이후 시작한다.
        var started = store.start(owner, id, key, input);
        if (started.lease() != null) {
            try {
                executor.execute(() -> checkReadiness(started.lease()));
            } catch (TaskRejectedException rejected) {
                store.stop(started.lease(), WORK_FAILED, FAILED);
            }
        }
        return started.response();
    }

    private void checkReadiness(AnalysisRunStore.Lease lease) {
        Issue issue;
        try {
            issue = prompts.activationAllowed() ? INPUTS_UNVERIFIED : DISABLED;
        } catch (IllegalStateException invalidRegistry) {
            store.stop(lease, WORK_FAILED, FAILED);
            return;
        }
        store.stop(lease, issue, BLOCKED);
    }
}
