package com.won.payday.ai.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.won.payday.ai.dto.AnalysisRunDtos.Issue;
import com.won.payday.ai.dto.AnalysisRunDtos.RunInput;
import com.won.payday.ai.prompt.V5PromptRegistry;
import com.won.payday.global.domain.FinanceEnums.AnalysisSessionStatus;
import com.won.payday.global.exception.ErrorCode;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class AnalysisRunServiceTest {
    @Test
    @DisplayName("비동기 접수 후 비활성 v5 결과를 저장하고 동일 접수는 다시 실행하지 않는다")
    void recordsDisabledModelOnce() {
        var store = mock(AnalysisRunStore.class);
        var prompts = mock(V5PromptRegistry.class);
        var id = UUID.randomUUID();
        var input = new RunInput(0);
        var lease = new AnalysisRunStore.Lease(1, id, 1, 1, UUID.randomUUID());
        when(store.start(1, id, "key", input))
                .thenReturn(new AnalysisRunStore.Started(null, lease), new AnalysisRunStore.Started(null, null));
        var service = new AnalysisRunService(store, prompts, Runnable::run);
        service.start(1, id, "key", input);
        service.start(1, id, "key", input);
        var issue = ArgumentCaptor.forClass(Issue.class);
        verify(store).stop(eq(lease), issue.capture(), eq(AnalysisSessionStatus.BLOCKED));
        verify(prompts).activationAllowed();
        assertEquals(ErrorCode.AI_DISABLED.getCode(), issue.getValue().code());
    }
}
