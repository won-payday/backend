package com.won.payday.ai.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.won.payday.ai.dto.AnalysisRunDtos.RunInput;
import com.won.payday.ai.dto.AnalysisRunDtos.Session;
import com.won.payday.ai.dto.AnalysisRunDtos.SessionInput;
import com.won.payday.ai.service.AnalysisRunService;
import com.won.payday.ai.service.AnalysisRunStore;
import com.won.payday.global.security.CustomerPrincipal;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AnalysisRunLinkTest {
    @Test
    @DisplayName("생성·재전송·작업 접수는 같은 상태 조회 링크와 기존 상태 코드를 반환한다")
    void exposesStatusLink() {
        var store = mock(AnalysisRunStore.class);
        var service = mock(AnalysisRunService.class);
        var controller = new AnalysisRunController(store, service);
        var owner = new CustomerPrincipal(1L);
        var id = UUID.randomUUID();
        var request = new SessionInput("salary", 100L);
        var session = new Session(id, "salary", 100L, 0L, 0, 1L, "DRAFT", null, null);
        var link = "</api/v1/runs/" + id + ">; rel=\"status\"";
        when(store.create(1L, "key", request)).thenReturn(new AnalysisRunStore.Created(session, true),
                new AnalysisRunStore.Created(session, false));

        for (int status : new int[] {201, 200}) {
            var response = controller.create(owner, "key", request);
            assertEquals(status, response.getStatusCode().value());
            assertEquals(session, response.getBody().data());
            assertEquals(link, response.getHeaders().getFirst("Link"));
        }

        var started = controller.start(owner, id, "start", new RunInput(0, 1L));
        assertEquals(202, started.getStatusCode().value());
        assertEquals(link, started.getHeaders().getFirst("Link"));
    }
}
