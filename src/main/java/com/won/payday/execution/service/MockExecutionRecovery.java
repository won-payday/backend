package com.won.payday.execution.service;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 미확정 실행을 복구할 뿐 새로운 금융 작업을 만들지 않는다. */
@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="app.admin.reset-maintenance",havingValue="false",matchIfMissing=true)
@RequiredArgsConstructor
class MockExecutionRecovery {
    private final MockExecutionService service;
    @EventListener(ApplicationReadyEvent.class)
    public void startup() { service.recoverExpired(); }
    @Scheduled(fixedDelayString="${payday.execution.recovery-delay:PT30S}",initialDelayString="${payday.execution.recovery-delay:PT30S}")
    void sweep(){service.recoverExpired();}
}
